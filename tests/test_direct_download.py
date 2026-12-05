"""只返回直链的下载准备接口：开关、元数据歌单与零音频中转。"""
import importlib.util
import ast
import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock
from flask import Flask


def load_file(name):
    path = Path(__file__).resolve().parents[1] / 'musicdl/web' / (name + '.py')
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class DirectDownloadTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.path = Path(self.directory.name) / 'runtime.json'
        self.config = load_file('runtime_config').RuntimeConfig(self.path)
        self.registry = Mock()
        self.registry.get.return_value = None
        self.resolve = Mock(return_value='https://audio.example.test/song.flac')
        self.factory = Mock(side_effect=lambda **kw: SimpleNamespace(**kw))
        app = Flask(__name__)
        app.register_blueprint(load_file('direct_download').create_direct_download_blueprint(
            self.config, self.registry, self.factory, self.resolve, str))
        self.client = app.test_client()
        self.track = dict(song_name='测试曲目', singers='测试歌手', source='QQMusicClient', identifier='song-mid')
        self.write(True)

    def write(self, value):
        self.path.write_text(json.dumps({'allow_download': value}), encoding='utf-8')

    def test_runtime_switch_is_checked_before_any_resolution(self):
        for value in [False, 'true', 1, None]:
            self.write(value)
            response = self.client.post('/api/download/prepare', json=self.track)
            self.assertEqual(response.status_code, 403)
            self.assertEqual(response.json['code'], 'download_disabled')
        self.resolve.assert_not_called()
        self.factory.assert_not_called()
        self.write(True)
        self.assertEqual(self.client.post('/api/download/prepare', json=self.track).status_code, 200)

    def test_metadata_playlist_and_stale_token_return_only_original_cdn_ticket(self):
        for token in ['', 'old-token']:
            response = self.client.post('/api/download/prepare', json={**self.track, 'token': token, 'ext': 'mp3'})
            self.assertEqual(response.status_code, 200)
            self.assertEqual(response.json['ext'], 'flac')
            self.assertEqual(response.json['url'], 'https://audio.example.test/song.flac')
            self.assertEqual(set(response.json), {'url', 'headers', 'ext'})
            self.assertEqual(response.headers['Cache-Control'], 'no-store')
            song, entry = self.resolve.call_args.args
            self.assertEqual(song.identifier, 'song-mid')
            self.assertEqual(entry['source'], 'QQMusicClient')
        # 依赖只有解析元数据的回调，没有任何音频请求、转码或本地下载回调。
        self.assertNotIn('download=1', response.get_data(as_text=True))

    def test_existing_search_or_chart_preserves_cached_source_and_hides_credentials(self):
        song = SimpleNamespace(ext='flac')
        entry = dict(song_info=song, source='QQMusicClient', headers={'Cookie': 'private'}, cookies={'key': 'private'})
        self.registry.get.return_value = entry
        self.resolve.return_value = 'https://dl.stream.qqmusic.qq.com/song.mp3?vkey=temporary'
        result = self.client.post('/api/download/prepare', json={'token': 'current'})
        self.assertEqual(result.status_code, 200)
        self.assertEqual(result.json['ext'], 'mp3')
        self.assertEqual(result.json['headers']['Referer'], 'https://y.qq.com/')
        self.assertNotIn('private', result.get_data(as_text=True))
        self.resolve.assert_called_once_with(song, entry)
        self.factory.assert_not_called()

    def test_switch_off_during_resolution_does_not_issue_ticket(self):
        self.resolve.side_effect = lambda *_: (self.write(False) or 'https://audio.example.test/song.mp3')
        result = self.client.post('/api/download/prepare', json=self.track)
        self.assertEqual(result.status_code, 403)
        self.assertNotIn('url', result.json)

    def test_relay_local_insecure_invalid_and_unavailable_urls_are_rejected(self):
        for url in ['', 'file:///audio.mp3', 'http://cdn.test/a.mp3', '/api/stream/token',
                    'https://music.dbas.fun/a.mp3', 'https://localhost/a.mp3',
                    'https://127.0.0.1/a.mp3', 'https://10.0.0.1/a.mp3',
                    'https://cdn.test/api/stream/token', 'https://user:pass@cdn.test/a.mp3']:
            with self.subTest(url=url):
                self.resolve.return_value = url
                self.assertEqual(self.client.post('/api/download/prepare', json=self.track).status_code, 503)

    def test_invalid_metadata_is_rejected_without_resolving(self):
        for data in [None, [], {}, {'source': 'QQMusicClient'}]:
            self.assertEqual(self.client.post('/api/download/prepare', json=data).status_code, 400)
        self.resolve.assert_not_called()

    def test_old_metadata_without_source_uses_same_default_as_playlist_activation(self):
        result = self.client.post('/api/download/prepare', json={'song_name': '测试'})
        self.assertEqual(result.status_code, 200)
        self.assertEqual(self.resolve.call_args.args[1]['source'], 'QQMusicClient')

    def test_failed_download_can_refresh_url_without_mutating_current_playback(self):
        song = SimpleNamespace(download_url='https://cdn.test/expired.mp3')
        self.registry.get.return_value = dict(song_info=song, source='QQMusicClient')
        result = self.client.post('/api/download/prepare', json={'token': 'current', 'refresh': True})
        self.assertEqual(result.status_code, 200)
        prepared = self.resolve.call_args.args[0]
        self.assertIsNot(prepared, song)
        self.assertEqual(prepared.download_url, '')
        self.assertTrue(self.resolve.call_args.args[1]['refresh_direct_url'])
        self.assertEqual(song.download_url, 'https://cdn.test/expired.mp3')

    def test_qq_retry_bypasses_expired_platform_cache(self):
        # 单独执行生产解析函数，避免导入完整服务器时启动无关平台及后台任务。
        path = Path(__file__).resolve().parents[1] / 'musicdl/web/server.py'
        tree = ast.parse(path.read_text(encoding='utf-8'))
        function = next(node for node in tree.body if isinstance(node, ast.FunctionDef) and node.name == 'resolve_qq_fast_url')
        cache = Mock(return_value='https://cdn.test/expired.mp3')
        provider = Mock(return_value='https://cdn.test/fresh.mp3')
        remember = Mock()
        namespace = dict(_qq_cached_url=cache, _qq_url_from_xunhuisi=provider,
                         _qq_url_from_official=Mock(), _qq_store_url=remember)
        exec(compile(ast.Module(body=[function], type_ignores=[]), str(path), 'exec'), namespace)
        resolve = namespace['resolve_qq_fast_url']
        self.assertEqual(resolve('mid'), 'https://cdn.test/expired.mp3')
        provider.assert_not_called()
        cache.reset_mock()
        self.assertEqual(resolve('mid', refresh=True), 'https://cdn.test/fresh.mp3')
        cache.assert_not_called()
        provider.assert_called_once_with('mid')
        remember.assert_called_once_with('mid', 'https://cdn.test/fresh.mp3')


if __name__ == '__main__':
    unittest.main()
