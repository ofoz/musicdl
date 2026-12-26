"""离线验证曲目持久化、搜索资源回收和账号空闲保护。"""
import json
import sqlite3
import tempfile
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from unittest.mock import Mock, patch

from musicdl.web import server
from musicdl.web.accounts import AccountGateway
from musicdl.web.track_registry import SongInfo, TrackRegistry


SOURCE = 'QQMusicClient'


class CacheTests(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.registry = TrackRegistry(self.folder, capacity=2)
        self.addCleanup(self.registry.close)
        replace = patch.object(server, 'REGISTRY', self.registry)
        replace.start()
        self.addCleanup(replace.stop)
        self.client = server.app.test_client()

    def test_old_token_survives_eviction_and_restart(self):
        tracks = [dict(song_name=f'测试{i}', identifier=str(i), source=SOURCE) for i in range(8)]
        with patch.object(server.MANAGER, 'get_client', side_effect=AssertionError('不应加载音源')):
            response = self.client.post('/api/playlist/activate', json={'tracks': tracks})
        tokens = [t['token'] for t in response.get_json()['tracks']]
        self.assertEqual(len(tokens), 8)
        url = 'https://example.invalid/test.mp3'
        with patch.object(server, 'resolve_qq_fast_url', return_value=url):
            self.assertEqual(self.client.get('/api/stream/' + tokens[0]).location, url)
        with patch.object(server, 'resolve_fast_lrc', return_value='测试文本'):
            self.client.get('/api/lyric/' + tokens[0])
        for token in tokens:
            self.assertEqual(self.client.get('/api/track/info/' + token).status_code, 200)
        self.assertEqual(list(self.registry._tracks), tokens[-2:])
        self.registry.close()
        with patch.object(server, 'resolve_qq_fast_url', side_effect=AssertionError('应使用已缓存直链')):
            self.assertEqual(self.client.get('/api/stream/' + tokens[0]).location, url)
        song = self.registry.get(tokens[0])['song_info']
        self.assertEqual((song.identifier, song.lyric), ('0', '测试文本'))

    def test_raw_responses_and_binary_data_are_not_persisted(self):
        song = SongInfo(song_name='测试', identifier='001', downloaded_contents=b'x' * 1024**2,
                        download_url='https://example.invalid/stream', download_url_status={'ok': True},
                        default_download_headers={'X-Test': 'temporary-header'},
                        raw_data={'search': {'file': {'size_flac': 42}}, 'download': {'body': 'raw-body'}})
        token = self.registry.add(song, SOURCE)
        cached = self.registry.get(token)['song_info']
        self.assertIsNone(cached.downloaded_contents)
        self.assertTrue(cached.with_valid_download_url)
        self.assertTrue(server.detect_real_quality(cached, SOURCE)['lossless'])
        self.assertEqual(cached.default_download_headers, song.default_download_headers)
        self.registry.close()
        with sqlite3.connect(self.registry.path) as db:
            payload = db.execute('SELECT song FROM tracks').fetchone()[0]
        db.close()
        self.assertLess(len(payload), 1024)
        self.assertNotIn('temporary-header', payload)
        self.assertNotIn('raw-body', payload)

    def test_legacy_import_only_once_and_inactive_rows_expire(self):
        legacy = self.folder / '.track_registry.json'
        legacy.write_text(json.dumps({'old': {'source': SOURCE, 'song_info': {'song_name': '旧歌单'}}}))
        with patch('musicdl.web.track_registry.time.time', return_value=10000):
            self.assertEqual(self.registry.get('old')['song_info'].song_name, '旧歌单')
            active = self.registry.add(SongInfo(song_name='最近播放'), SOURCE)
        with patch('musicdl.web.track_registry.time.time', return_value=10000 + 29 * 86400):
            self.assertIsNotNone(self.registry.get(active))
        with patch('musicdl.web.track_registry.time.time', return_value=10000 + 31 * 86400):
            self.registry.close()
            self.assertIsNone(self.registry.get('old'))
            self.assertIsNotNone(self.registry.get(active))
            self.registry.close()
            self.assertIsNone(self.registry.get('old'))
        self.assertTrue(legacy.exists())

    def test_concurrent_registration_and_reads(self):
        def register(i):
            token = self.registry.add(SongInfo(identifier=str(i)), SOURCE)
            return self.registry.get(token)['song_info'].identifier
        with ThreadPoolExecutor(max_workers=8) as pool:
            self.assertEqual(list(pool.map(register, range(100))), list(map(str, range(100))))
        self.assertLessEqual(len(self.registry._tracks), 2)

    def test_disconnect_stops_following_pages_and_releases_worker(self):
        ready = threading.Event()
        release = threading.Event()
        slots = threading.BoundedSemaphore(1)
        client = Mock()
        client._constructsearchurls.return_value = ['first', 'second']

        def search(song_infos, **kwargs):
            song_infos.append(SongInfo(song_name='模拟', downloaded_contents=b'x' * 1024))
            ready.set()
            release.wait(3)

        client._search.side_effect = search
        with patch.object(server.MANAGER, 'get_client', return_value=client), patch.object(server, '_SEARCH_SLOTS', slots):
            stream = server.search_stream('测试', [SOURCE, SOURCE])
            try:
                self.assertIn('source_start', next(stream))
                self.assertIn('event: result', next(stream))
                self.assertTrue(ready.is_set())
                self.assertIn('source_error', ''.join(server.search_stream('第二次', [SOURCE])))
            finally:
                stream.close()
                release.set()
            self.assertTrue(slots.acquire(timeout=3))
            self.assertEqual(client._search.call_count, 1)

    def test_timeout_does_not_free_a_running_worker_early(self):
        started = threading.Event()
        release = threading.Event()
        slots = threading.BoundedSemaphore(1)
        client = Mock()
        client._constructsearchurls.return_value = ['first']

        def wait(**kwargs):
            started.set()
            release.wait(3)

        client._search.side_effect = wait
        with patch.object(server.MANAGER, 'get_client', return_value=client), \
                patch.object(server, '_SEARCH_SLOTS', slots), patch.object(server, 'PER_SOURCE_TIMEOUT', 0.2):
            try:
                events = ''.join(server.search_stream('测试', [SOURCE]))
                self.assertTrue(started.is_set())
                self.assertIn('"timed_out": true', events)
                self.assertFalse(slots.acquire(blocking=False))
            finally:
                release.set()
            self.assertTrue(slots.acquire(timeout=3))

    def test_gateway_protects_sync_and_pending_requests(self):
        busy = Mock(return_value=True)
        gateway = AccountGateway(self.folder, busy=busy)
        process = gateway.process = Mock()
        process.poll.return_value = None
        with patch.object(gateway, '_schedule_idle'):
            gateway._check_idle(process)
            busy.return_value = False
            gateway.pending['example'] = object()
            gateway._check_idle(process)
            process.stdin.close.assert_not_called()
            gateway.pending.clear()
            gateway._check_idle(process)
            process.stdin.close.assert_called_once()
            self.assertIsNone(gateway.process)
