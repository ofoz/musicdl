"""隔离加载账号模块，验证会话归属、并发授权与快照提交边界。"""
import importlib.util
import json
import tempfile
import threading
import time
import unittest
from unittest.mock import patch
from pathlib import Path

from flask import Flask

spec = importlib.util.spec_from_file_location('soundflow_accounts', Path(__file__).resolve().parents[1] / 'musicdl/web/accounts.py')
accounts = importlib.util.module_from_spec(spec)
spec.loader.exec_module(accounts)


class FakeGateway:
    def __init__(self):
        self.calls = []
        self.handler = None

    def call(self, owner, platform, op, **args):
        self.calls.append((owner, platform, op, args))
        if self.handler:
            result = self.handler(owner, platform, op, args)
            if result is not None:
                return result
        if op == 'poll':
            return {'status': 'connected', 'profile': {'id': owner, 'name': '测试账号'}}
        if op == 'playlists':
            return [{'id': i, 'name': '同名歌单', 'kind': kind, 'count': 2} for i, kind in [('1', 'owned'), ('2', 'collected'), ('3', 'liked')]]
        if op == 'tracks':
            return {'total': 2, 'tracks': [{'identifier': 'a', 'source': 'QQMusicClient', 'song_name': '甲', 'cookie': 'NEVER_EXPORT'}, {'identifier': 'b', 'song_name': '乙'}], 'next': None}
        return {}


class AccountTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.gateway = FakeGateway()
        self.service = accounts.AccountService(self.temp.name, self.gateway)
        self.app = Flask(__name__)
        self.app.register_blueprint(accounts.create_accounts_blueprint(service=self.service))
        self.client = self.app.test_client()
        response = self.client.post('/api/accounts/session', json={}, headers={'X-SoundFlow-Client': 'web'})
        self.headers = {'X-SoundFlow-Client': 'web', 'X-SoundFlow-CSRF': response.json['csrf']}
        self.owner = self.service.store.owner(self.client.get_cookie(accounts.COOKIE, path='/api/accounts').value)

    def tearDown(self):
        self.wait_done()
        self.temp.cleanup()

    def post(self, route, data=None, client=None, headers=None):
        return (client or self.client).post('/api/accounts/' + route, json=data or {}, headers=headers or self.headers)

    def connect(self, platform='qq'):
        self.assertEqual(self.post(platform + '/poll', {'id': 'qr'}).status_code, 200)
        self.assertEqual(self.post(platform + '/playlists').status_code, 200)

    def wait_done(self):
        deadline = time.monotonic() + 3
        while self.service.active and time.monotonic() < deadline:
            time.sleep(0.005)
        self.assertFalse(self.service.active, '后台任务未在测试期限内结束')
        return self.service.last_job(self.owner)

    def sync(self, ids, platform='qq'):
        response = self.post(platform + '/sync', {'ids': ids})
        self.assertEqual(response.status_code, 202, response.json)
        return self.wait_done()

    def test_session_csrf_origin_and_platform_validation(self):
        stranger = self.app.test_client()
        self.assertEqual(stranger.get('/api/accounts/state').status_code, 401)
        self.assertEqual(self.client.post('/api/accounts/qq/start', json={}).status_code, 403)
        self.assertEqual(self.post('qq/start', headers={**self.headers, 'Origin': 'https://evil.test'}).status_code, 403)
        self.assertEqual(self.post('qq/start', headers={**self.headers, 'Sec-Fetch-Site': 'cross-site'}).status_code, 403)
        self.assertEqual(self.post('unknown/start').status_code, 404)
        self.assertEqual(self.client.get('/api/accounts/state').headers['Cache-Control'], 'no-store')

    def test_session_cookie_supports_lan_http_and_keeps_https_secure(self):
        cases = [
            ('http://172.20.10.6:5050', False),
            ('http://192.168.1.2:5050', False),
            ('http://10.0.0.2:5050', False),
            ('http://169.254.1.2:5050', False),
            ('http://[fd12::1]:5050', False),
            ('http://127.0.0.1:5050', False),
            ('http://localhost:5050', False),
            ('http://[::1]:5050', False),
            ('https://172.20.10.6:5050', True),
            ('https://localhost:5050', True),
            ('https://music.dbas.fun', True),
            ('http://music.dbas.fun', True),
            ('http://8.8.8.8', True),
        ]
        with patch.dict(accounts.os.environ, {'SOUNDFLOW_PUBLIC_ORIGIN': '', 'SOUNDFLOW_ACCOUNT_INSECURE_COOKIE': ''}):
            for index, (base_url, secure) in enumerate(cases):
                with self.subTest(base_url=base_url):
                    client = self.app.test_client()
                    response = client.post('/api/accounts/session', base_url=base_url, json={}, headers={'X-SoundFlow-Client': 'web'}, environ_overrides={'REMOTE_ADDR': f'192.0.2.{index + 1}'})
                    self.assertEqual(response.status_code, 200)
                    hostname = accounts.urlsplit(base_url).hostname
                    cookie = client.get_cookie(accounts.COOKIE, domain=hostname, path='/api/accounts')
                    self.assertEqual(cookie.secure, secure)
                    self.assertTrue(cookie.http_only)
                    self.assertEqual(cookie.same_site, 'Strict')
                    if not secure or base_url.startswith('https:'):
                        self.assertEqual(client.get('/api/accounts/state', base_url=base_url).status_code, 200)
        with patch.dict(accounts.os.environ, {'SOUNDFLOW_PUBLIC_ORIGIN': 'https://music.dbas.fun', 'SOUNDFLOW_ACCOUNT_INSECURE_COOKIE': '1'}):
            with self.app.test_request_context(base_url='http://172.20.10.6:5050'):
                self.assertTrue(accounts.secure_session_cookie())

    def test_expired_session_can_reopen_without_exporting_previous_device_data(self):
        self.connect()
        with self.service.store.connect() as db:
            db.execute('UPDATE sessions SET expires=0 WHERE owner=?', (self.owner,))
        self.assertEqual(self.client.get('/api/accounts/state').status_code, 401)
        session = self.client.post('/api/accounts/session', json={}, headers={'X-SoundFlow-Client': 'web'})
        self.assertEqual(session.status_code, 200)
        self.assertNotEqual(session.json['csrf'], self.headers['X-SoundFlow-CSRF'])
        self.assertEqual(self.client.get('/api/accounts/state').status_code, 200)
        self.assertTrue(all(not p.get('profile') for p in self.client.get('/api/accounts/state').json['platforms']))
        self.assertEqual(self.post('qq/start').status_code, 403)

    def test_android_native_client_has_isolated_csrf_protected_session(self):
        native = self.app.test_client()
        session = native.post('/api/accounts/session', json={}, headers={'X-SoundFlow-Client': 'android'})
        self.assertEqual(session.status_code, 200)
        self.assertTrue(session.json['csrf'])
        cookie = native.get_cookie(accounts.COOKIE, path='/api/accounts')
        self.assertIsNotNone(cookie)
        self.assertTrue(cookie.http_only)
        headers = {'X-SoundFlow-Client': 'android', 'X-SoundFlow-CSRF': session.json['csrf']}
        self.assertEqual(native.get('/api/accounts/state').status_code, 200)
        self.assertEqual(native.post('/api/accounts/qq/start', json={'channel': 'qqmusic'}, headers=headers).status_code, 200)
        self.assertEqual(native.post('/api/accounts/qq/logout', json={}, headers=headers).status_code, 200)
        self.assertEqual(native.post('/api/accounts/qq/start', json={}, headers={**headers, 'Origin': 'https://evil.test'}).status_code, 403)
        self.assertEqual(native.post('/api/accounts/qq/start', json={}, headers={**headers, 'Sec-Fetch-Site': 'cross-site'}).status_code, 403)

    def test_ios_native_client_has_isolated_csrf_protected_session(self):
        native = self.app.test_client()
        session = native.post('/api/accounts/session', json={}, headers={'X-SoundFlow-Client': 'ios'})
        self.assertEqual(session.status_code, 200)
        self.assertTrue(session.json['csrf'])
        headers = {'X-SoundFlow-Client': 'ios', 'X-SoundFlow-CSRF': session.json['csrf']}
        self.assertEqual(native.get('/api/accounts/state').status_code, 200)
        self.assertEqual(native.post('/api/accounts/qq/start', json={'channel': 'qqmusic'}, headers=headers).status_code, 200)
        self.assertEqual(native.post('/api/accounts/qq/logout', json={}, headers=headers).status_code, 200)

    def test_two_clients_cannot_read_or_cancel_other_device_job(self):
        self.connect()
        self.sync(['1'])
        other = self.app.test_client()
        session = self.post('session', client=other)
        other_headers = {'X-SoundFlow-Client': 'web', 'X-SoundFlow-CSRF': session.json['csrf']}
        self.assertNotEqual(other_headers['X-SoundFlow-CSRF'], self.headers['X-SoundFlow-CSRF'])
        self.assertEqual(other.get('/api/accounts/job/result').json['playlists'], [])
        self.assertEqual(self.post('qq/sync', {'ids': ['1']}, client=other, headers=other_headers).status_code, 401)
        self.assertEqual(self.post('qq/start', client=other).status_code, 403)

    def test_restart_preserves_owner_connections_and_encrypted_snapshots(self):
        self.connect()
        job = self.sync(['1'])
        key = job['keys'][0]
        snapshot = self.service.store.get(self.owner, 'snapshot:' + key)
        restarted = accounts.AccountStore(self.temp.name)
        self.assertEqual(restarted.get(self.owner, 'snapshot:' + key), snapshot)
        raw = (Path(self.temp.name) / 'accounts.sqlite3').read_bytes()
        self.assertNotIn('测试账号'.encode(), raw)
        self.assertNotIn('同名歌单'.encode(), raw)
        self.assertNotIn(b'NEVER_EXPORT', json.dumps(snapshot).encode())

    def test_pagination_preserves_order_and_unavailable_metadata(self):
        self.connect()
        def pages(owner, platform, op, args):
            if op == 'tracks':
                offset = args['offset']
                return {'total': 3, 'tracks': [{'identifier': str(i), 'song_name': '无法播放仍保留'} for i in range(offset, min(offset + 2, 3))], 'next': 2 if offset == 0 else None}
        self.gateway.handler = pages
        job = self.sync(['1'])
        snapshot = self.service.store.get(self.owner, 'snapshot:' + job['keys'][0])
        self.assertEqual([t['identifier'] for t in snapshot['tracks']], ['0', '1', '2'])
        self.assertEqual(job['status'], 'completed')

    def test_same_names_and_refresh_use_source_key_then_replace_entire_snapshot(self):
        self.connect()
        first = self.sync(['1', '2'])
        self.assertEqual(len(set(first['keys'])), 2)
        key = first['keys'][0]
        self.gateway.handler = lambda o, p, op, a: {'total': 0, 'tracks': [], 'next': None} if op == 'tracks' else None
        second = self.sync(['1'])
        self.assertEqual(second['keys'][0], key)
        self.assertEqual(self.service.store.get(self.owner, 'snapshot:' + key)['tracks'], [])

    def test_new_platform_source_mapping_and_session_isolation(self):
        self.assertEqual(len(self.client.get('/api/accounts/state').json['platforms']), 4)
        keys = []
        for platform, source in [('kugou', 'KugouMusicClient'), ('qishui', 'SodaMusicClient')]:
            self.connect(platform)
            job = self.sync(['1'], platform=platform)
            self.assertEqual(job['status'], 'completed')
            snapshot = self.service.store.get(self.owner, 'snapshot:' + job['keys'][0])
            self.assertEqual(snapshot['source'], source)
            self.assertEqual(snapshot['platform'], platform)
            keys.extend(job['keys'])
        self.assertEqual(len(set(keys)), 2)

    def test_cursor_total_can_be_unknown_until_explicit_final_page(self):
        self.connect('qishui')
        def cursor_pages(owner, platform, op, args):
            if op == 'tracks':
                offset = args['offset']
                return {'total': None if offset == 0 else 3,
                        'tracks': [{'identifier': str(i), 'source': 'SodaMusicClient'} for i in range(offset, min(offset + 2, 3))],
                        'next': 2 if offset == 0 else None}
        self.gateway.handler = cursor_pages
        job = self.sync(['1'], platform='qishui')
        self.assertEqual(job['status'], 'completed')
        key = job['keys'][0]
        old = self.service.store.get(self.owner, 'snapshot:' + key)
        self.assertEqual(len(old['tracks']), 3)
        for bad_total in [None, True, -1, 100001]:
            self.gateway.handler = lambda o, p, op, a: {'total': bad_total, 'tracks': [], 'next': None} if op == 'tracks' else None
            failed = self.sync(['1'], platform='qishui')
            self.assertEqual(failed['status'], 'partial')
            self.assertEqual(self.service.store.get(self.owner, 'snapshot:' + key), old)

    def test_qishui_terminal_page_saves_available_tracks_when_catalog_count_is_higher(self):
        self.connect('qishui')
        def pages(owner, platform, op, args):
            if op != 'tracks':
                return None
            offset = args['offset']
            size = 100 if offset == 0 else 10
            return {'total': None if offset == 0 else 110, 'platform_total': None if offset == 0 else 130,
                    'tracks': [{'identifier': str(i), 'source': 'SodaMusicClient'} for i in range(offset, offset + size)],
                    'next': 100 if offset == 0 else None}
        self.gateway.handler = pages
        job = self.sync(['1'], platform='qishui')
        self.assertEqual(job['status'], 'completed')
        self.assertEqual(len(job['keys']), 1)
        self.assertEqual(job['warnings'], [{'id': '1', 'name': '同名歌单',
                                             'message': '平台标记 130 首，接口可读取 110 首；已同步接口返回的曲目'}])
        snapshot = self.service.store.get(self.owner, 'snapshot:' + job['keys'][0])
        self.assertEqual(len(snapshot['tracks']), 110)

    def test_failed_page_and_repeated_page_preserve_previous_snapshot(self):
        self.connect()
        first = self.sync(['1'])
        key = first['keys'][0]
        old = self.service.store.get(self.owner, 'snapshot:' + key)
        for mode in ['network', 'repeated', 'truncated', 'changed']:
            def pages(owner, platform, op, args):
                if op != 'tracks':
                    return None
                if args['offset'] and mode == 'network':
                    raise accounts.AccountError('模拟网络中断', 502)
                return {'total': 3 if not args['offset'] or mode != 'changed' else 4, 'tracks': [{'identifier': 'x'}], 'next': None if mode == 'truncated' else args['offset'] + 1}
            self.gateway.handler = pages
            job = self.sync(['1'])
            self.assertEqual(job['status'], 'partial', mode)
            self.assertEqual(job['keys'], [])
            self.assertEqual(self.service.store.get(self.owner, 'snapshot:' + key), old)

    def test_partial_failure_commits_only_complete_playlists(self):
        self.connect()
        def fail_one(owner, platform, op, args):
            if op == 'tracks' and args['id'] == '2':
                raise accounts.AccountError('歌单不可见', 502)
        self.gateway.handler = fail_one
        job = self.sync(['1', '2', '3'])
        self.assertEqual(job['status'], 'partial')
        self.assertEqual(len(job['keys']), 2)
        self.assertEqual(job['errors'][0]['id'], '2')

    def test_netease_and_kugou_incomplete_responses_preserve_snapshot(self):
        for platform in ['netease', 'kugou']:
            self.gateway.handler = None
            self.connect(platform)
            first = self.sync(['1'], platform=platform)
            key = first['keys'][0]
            old = self.service.store.get(self.owner, 'snapshot:' + key)
            for mode in ['invalid_count', 'truncated', 'adapter_error']:
                def fail(owner, current_platform, op, args):
                    if op != 'tracks':
                        return None
                    if mode == 'adapter_error':
                        raise accounts.AccountError('平台返回的数据不完整，本次未覆盖旧歌单，请稍后重试', 502)
                    return {'total': {'track_cnt': 0} if mode == 'invalid_count' else 2,
                            'tracks': [], 'next': None}
                self.gateway.handler = fail
                job = self.sync(['1'], platform=platform)
                self.assertEqual(job['status'], 'partial', (platform, mode))
                self.assertEqual(job['keys'], [])
                self.assertEqual(self.service.store.get(self.owner, 'snapshot:' + key), old)

    def test_cancel_and_account_change_fence_delayed_page(self):
        self.connect()
        for change_account in [False, True]:
            entered, release = threading.Event(), threading.Event()
            def delayed(owner, platform, op, args):
                if op == 'tracks':
                    entered.set(); release.wait(2)
            self.gateway.handler = delayed
            self.assertEqual(self.post('qq/sync', {'ids': ['1']}).status_code, 202)
            self.assertTrue(entered.wait(1))
            if change_account:
                self.post('qq/logout')
            else:
                self.post('job/cancel')
            release.set()
            job = self.wait_done()
            self.assertEqual(job['status'], 'cancelled')
            self.assertEqual(job['keys'], [])
            self.gateway.handler = None
            self.connect()

    def test_late_qr_poll_cannot_replace_newer_login(self):
        entered, release = threading.Event(), threading.Event()
        def delayed(owner, platform, op, args):
            if op == 'poll':
                entered.set(); release.wait(2)
        self.gateway.handler = delayed
        errors = []
        def poll():
            try:
                self.service.operation(self.owner, 'qq', 'poll', id='old')
            except accounts.AccountError as error:
                errors.append(error.status)
        thread = threading.Thread(target=poll)
        thread.start(); self.assertTrue(entered.wait(1))
        self.service.operation(self.owner, 'qq', 'start')
        release.set(); thread.join(2)
        self.assertEqual(errors, [409])
        self.assertIsNone(self.service.connection(self.owner, 'qq')['profile'])

    def test_old_cancel_does_not_change_current_revision(self):
        self.service.store.put(self.owner, 'connection:qq', {'revision': 7, 'profile': None, 'catalog': [], 'pending_id': 'new'})
        before = len(self.gateway.calls)
        self.service.operation(self.owner, 'qq', 'cancel', id='old')
        self.assertEqual(self.service.connection(self.owner, 'qq')['revision'], 7)
        self.assertEqual(len(self.gateway.calls), before)

    def test_unknown_catalog_ids_and_duplicate_running_jobs_rejected(self):
        self.connect()
        self.assertEqual(self.post('qq/sync', {'ids': ['not-mine']}).status_code, 400)
        self.assertEqual(self.post('qq/sync', {'ids': '1'}).status_code, 400)
        self.service.active[self.owner] = {'platform': 'qq', '_cancel': threading.Event()}
        try:
            self.assertEqual(self.post('qq/sync', {'ids': ['1']}).status_code, 409)
        finally:
            self.service.active.clear()

    def test_interrupted_job_is_explicit_after_restart(self):
        self.service.store.put(self.owner, 'last-job', {'id': 'old', 'status': 'running', 'keys': []})
        self.assertEqual(self.service.last_job(self.owner)['status'], 'interrupted')


if __name__ == '__main__':
    unittest.main()
