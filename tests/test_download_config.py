"""下载运行配置回归：同一服务内切换文件，页面和接口立即同步。"""
import importlib.util
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch


SERVER_PATH = Path(__file__).resolve().parents[1] / 'musicdl/web/server.py'


class DownloadConfigTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix='soundflow-download-test-')
        self.addCleanup(self.directory.cleanup)
        self.config_path = Path(self.directory.name) / 'runtime.json'

    def write_config(self, value):
        self.config_path.write_text(json.dumps({'allow_download': value}), encoding='utf-8')

    def load_server(self, value=False):
        # 独立加载实际服务模块，所有可写路径都指向临时目录。
        self.write_config(value)
        name = 'musicdl.web._download_config_test'
        spec = importlib.util.spec_from_file_location(name, SERVER_PATH)
        server = importlib.util.module_from_spec(spec)
        with patch.dict(os.environ, {
            'MUSICDL_DOWNLOAD_DIR': self.directory.name,
            'SOUNDFLOW_ACCOUNT_STATE': self.directory.name + '/accounts',
            'MUSICDL_RUNTIME_CONFIG': str(self.config_path),
            # 旧环境变量即使开启，也不能覆盖配置文件。
            'MUSICDL_ALLOW_DOWNLOAD': '1',
        }), patch.dict(sys.modules, {name: server}):
            spec.loader.exec_module(server)
        return server, server.app.test_client()

    def test_file_controls_pages_and_api_without_restarting(self):
        server, client = self.load_server()
        for value, enabled in [(False, False), (True, True), (False, False),
                               ('true', False), (1, False), (None, False)]:
            with self.subTest(value=value):
                self.write_config(value)
                self.assertIs(server.RUNTIME_CONFIG.downloads_enabled(), enabled)
                config = client.get('/api/config')
                self.assertEqual(config.get_json(), {'allow_download': enabled})
                self.assertEqual(config.headers['Cache-Control'], 'no-store')
                for path in ['/', '/static/index.html']:
                    response = client.get(path)
                    self.assertEqual(response.status_code, 200)
                    self.assertIn(f'data-download-enabled="{str(enabled).lower()}"',
                                  response.get_data(as_text=True))
                    self.assertEqual(response.headers['Cache-Control'], 'no-store')
                    # 旧首页缓存标识不能使重启后的开关继续沿用旧值。
                    conditional = client.get(path, headers={
                        'If-None-Match': '"old-page"',
                        'If-Modified-Since': 'Wed, 01 Jan 2031 00:00:00 GMT',
                    })
                    self.assertEqual(conditional.status_code, 200)

    def test_disabled_rejects_download_before_resolving_or_fetching_audio(self):
        server, client = self.load_server(False)
        with patch.object(server.REGISTRY, 'get', return_value={'song_info': Mock()}), \
                patch.object(server, 'resolve_instant_stream') as resolve, \
                patch.object(server.requests, 'get') as upstream:
            for query in ['download=1', 'embed_lyric=1', 'format=mp3', 'format=.FLAC']:
                response = client.get('/api/stream/test?' + query)
                self.assertEqual(response.status_code, 403)
                self.assertEqual(response.get_json()['code'], 'download_disabled')
            resolve.assert_not_called()
            upstream.assert_not_called()
        response = client.post('/api/download/local', json={'token': 'test'})
        self.assertEqual(response.status_code, 403)
        self.assertEqual(response.get_json()['code'], 'download_disabled')

    def test_disabled_keeps_original_playback_redirect(self):
        server, client = self.load_server(False)
        song = SimpleNamespace(ext='mp3')
        url = 'https://audio.example.test/test.mp3'
        with patch.object(server.REGISTRY, 'get', return_value={'song_info': song}), \
                patch.object(server, 'resolve_instant_stream', return_value=url), \
                patch.object(server.requests, 'get') as upstream:
            for value in [False, True, False]:
                self.write_config(value)
                response = client.get('/api/stream/test')
                self.assertEqual(response.status_code, 302)
                self.assertEqual(response.headers['Location'], url)
            upstream.assert_not_called()

    def test_enabled_serves_download_and_retains_local_endpoint_validation(self):
        server, client = self.load_server(True)
        song = SimpleNamespace(ext='mp3', song_name='测试歌曲', singers='测试歌手')
        audio = b'test-audio-data'
        upstream = Mock(status_code=200, headers={'Content-Length': str(len(audio))})
        upstream.iter_content.return_value = iter([audio])
        with patch.object(server.REGISTRY, 'get', return_value={'song_info': song}), \
                patch.object(server, 'resolve_instant_stream',
                             return_value='https://audio.example.test/test.mp3'), \
                patch.object(server.requests, 'get', return_value=upstream):
            response = client.get('/api/stream/test?download=1&format=original')
            self.assertEqual(response.status_code, 200)
            self.assertTrue(response.headers['Content-Disposition'].startswith('attachment;'))
            self.assertEqual(response.data, audio)
            self.write_config(False)
            self.assertEqual(client.get('/api/stream/test?download=1').status_code, 403)
            self.assertEqual(client.post('/api/download/local', json={'token': 'test'}).status_code, 403)
        self.write_config(True)
        response = client.post('/api/download/local', json={'token': 'missing'})
        self.assertEqual(response.status_code, 404)
        self.assertNotIn('code', response.get_json())

    def test_static_javascript_is_not_rendered_as_a_template(self):
        _, client = self.load_server(True)
        response = client.get('/static/app.js')
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.data, (SERVER_PATH.parent / 'static/app.js').read_bytes())

    def test_mounted_homepage_template_can_update_without_restart(self):
        server, client = self.load_server(True)
        server.app.template_folder = self.directory.name
        template = Path(self.directory.name) / 'index.html'
        template.write_text('<title>旧标题</title>', encoding='utf-8')
        self.assertIn('旧标题', client.get('/').get_data(as_text=True))
        modified = template.stat().st_mtime + 2
        template.write_text('<title>新标题</title>', encoding='utf-8')
        os.utime(template, (modified, modified))
        self.assertIn('新标题', client.get('/').get_data(as_text=True))

    def test_missing_invalid_and_unreadable_config_closes_then_recovers(self):
        server, client = self.load_server(True)
        self.config_path.unlink()
        self.assertEqual(client.get('/api/config').get_json(), {'allow_download': False})
        for text in ['{', '[]', 'true', 'null', '{"allow_download":"false"}']:
            self.config_path.write_text(text, encoding='utf-8')
            self.assertEqual(client.get('/api/config').get_json(), {'allow_download': False})
        self.write_config(True)
        with patch.object(Path, 'open', side_effect=PermissionError):
            self.assertFalse(server.RUNTIME_CONFIG.downloads_enabled())
        self.assertEqual(client.get('/api/config').get_json(), {'allow_download': True})

    def test_atomic_replacement_and_utf8_bom_take_effect_immediately(self):
        _, client = self.load_server(True)
        self.assertEqual(client.get('/api/config').get_json(), {'allow_download': True})
        replacement = self.config_path.with_suffix('.next')
        replacement.write_text(json.dumps({'allow_download': False}), encoding='utf-8-sig')
        modified = self.config_path.stat().st_mtime
        os.utime(replacement, (modified, modified))
        os.replace(replacement, self.config_path)
        self.assertEqual(client.get('/api/config').get_json(), {'allow_download': False})
        self.write_config(True)
        self.assertEqual(client.get('/api/config').get_json(), {'allow_download': True})

    def test_public_config_only_exposes_download_flag_and_cannot_be_written(self):
        _, client = self.load_server(True)
        self.config_path.write_text(json.dumps({'allow_download': True, 'private_setting': 'private'}), encoding='utf-8')
        self.assertEqual(client.get('/api/config').get_json(), {'allow_download': True})
        self.assertEqual(client.post('/api/config', json={'allow_download': False}).status_code, 405)
        self.assertEqual(client.get('/api/config').get_json(), {'allow_download': True})


if __name__ == '__main__':
    unittest.main()
