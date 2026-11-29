"""同步接口回归：独立加载生产模块，避免初始化不相关的音源依赖。"""
import importlib.util
import unittest
from pathlib import Path
from unittest.mock import patch
from flask import Flask

spec = importlib.util.spec_from_file_location('playlist_sync', Path(__file__).resolve().parents[1] / 'musicdl/web/sync.py')
sync = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sync)


class SyncCodeTests(unittest.TestCase):
    def setUp(self):
        self.now = 1000
        self.sessions = sync.SyncSessions(clock=lambda: self.now)
        app = Flask(__name__)
        app.register_blueprint(sync.create_sync_blueprint(lambda req: dict(
            base_url='https://music.dbas.fun', env_type='server', badge_text='云端同步'
        ), self.sessions))
        self.client = app.test_client()
        self.payload = {'playlists': [{'name': '周末歌单', 'tracks': [{'song_name': '晴天'}]}], 'preferences': {}}

    def create(self):
        response = self.client.post('/api/sync/create', json=self.payload)
        self.assertEqual(response.status_code, 200)
        return response.get_json()

    def test_six_digit_code_and_old_link_retrieve_same_payload(self):
        data = self.create()
        self.assertRegex(data['sync_code'], r'^[0-9]{6}$')
        self.assertRegex(data['token'], r'^[a-f0-9]{12}$')
        self.assertEqual(data['expires_in'], 900)
        self.assertTrue(data['sync_url'].endswith('#sync=' + data['token']))
        for token in [data['sync_code'], data['token']]:
            response = self.client.get('/api/sync/get/' + token)
            self.assertEqual(response.status_code, 200)
            self.assertEqual(response.get_json()['data'], self.payload)
            self.assertEqual(response.headers['Cache-Control'], 'no-store')

    def test_leading_zeros_preserved(self):
        with patch.object(sync.secrets, 'randbelow', return_value=7):
            data = self.create()
        self.assertEqual(data['sync_code'], '000007')
        self.assertEqual(self.client.get('/api/sync/get/000007').status_code, 200)

    def test_collision_retries_without_replacing_existing_payload(self):
        with patch.object(sync.secrets, 'randbelow', side_effect=[123456, 123456, 654321]):
            first = self.sessions.create({'playlists': [1]})
            second = self.sessions.create({'playlists': [2]})
        self.assertEqual(first[0], '123456')
        self.assertEqual(second[0], '654321')
        self.assertEqual(self.sessions.get(first[0]), {'playlists': [1]})

    def test_expiry_applies_to_both_aliases(self):
        data = self.create()
        self.now += 900
        for key in ['sync_code', 'token']:
            response = self.client.get('/api/sync/get/' + data[key])
            self.assertEqual(response.status_code, 404)
            self.assertFalse(response.get_json()['success'])

    def test_malformed_code_and_payload_are_rejected(self):
        for value in [[], '', None, {}]:
            self.assertEqual(self.client.post('/api/sync/create', json=value).status_code, 400)
        for value in ['12345', '1234567', 'abcdef', 'no-sync-code']:
            self.assertEqual(self.client.get('/api/sync/get/' + value).status_code, 400)

    def test_lookup_limit_and_recovery(self):
        with patch.object(sync.secrets, 'randbelow', return_value=123456):
            self.create()
        for _ in range(30):
            self.assertEqual(self.client.get('/api/sync/get/123456').status_code, 200)
        response = self.client.get('/api/sync/get/123456')
        self.assertEqual(response.status_code, 429)
        self.assertEqual(response.headers['Retry-After'], '60')
        self.now += 60
        self.assertEqual(self.client.get('/api/sync/get/123456').status_code, 200)


if __name__ == '__main__':
    unittest.main()
