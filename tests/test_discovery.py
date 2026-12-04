"""平台歌单随机池：公开来源、完整曲目、缓存和失败行为。"""
import importlib
import sys
import types
import unittest
import urllib.parse
import json
from pathlib import Path
from unittest.mock import Mock
from flask import Flask


# 不加载整套音源内核，用包路径隔离这组接口测试。
PACKAGE = 'discovery_test_web'
package = types.ModuleType(PACKAGE)
package.__path__ = [str(Path(__file__).resolve().parents[1] / 'musicdl/web')]
sys.modules[PACKAGE] = package
discovery = importlib.import_module(PACKAGE + '.discovery')


class DiscoveryTests(unittest.TestCase):
    def setUp(self):
        self.now = 1000
        self.calls = []
        self.fail = False

        def reader(url, referer):
            self.calls.append(url)
            self.assertEqual(urllib.parse.urlparse(url).netloc, 'music.163.com')
            if self.fail:
                raise OSError('断网')
            if 'personalized/' in url:
                return dict(code=200, result=[dict(id=42, name='公开歌单', picUrl='http://cover.test/a.jpg'),
                                               dict(id=42, name='重复'), dict(id='invalid', name='无效')])
            if 'v6/playlist/' in url:
                return dict(code=200, playlist=dict(tracks=[dict(id=2, name='第二首')],
                            trackIds=[dict(id=1), dict(id=2), dict(id=3)], trackCount=3))
            query = urllib.parse.parse_qs(urllib.parse.urlparse(url).query)
            self.assertEqual([i['id'] for i in json.loads(query['c'][0])], [1, 3])
            return dict(code=200, songs=[dict(id=3, name='第三首'), dict(id=1, name='第一首')])

        self.factory = Mock(side_effect=lambda song, source: dict(song_name=song['name'], identifier=str(song['id']), source=source))
        self.store = discovery.DiscoveryStore(self.factory, reader=reader, clock=lambda: self.now)
        app = Flask(__name__)
        app.register_blueprint(discovery.create_discovery_blueprint(self.factory, self.store))
        self.client = app.test_client()

    def test_catalog_is_public_deduplicated_and_cached(self):
        response = self.client.get('/api/discover/playlists')
        data = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.headers['Cache-Control'], 'no-store')
        self.assertEqual(len(data['playlists']), 1)
        self.assertEqual(data['playlists'][0]['source_label'], '网易云音乐')
        self.assertTrue(data['playlists'][0]['cover_url'].startswith('https://'))
        self.assertFalse(data['stale'])
        self.client.get('/api/discover/playlists')
        self.assertEqual(len(self.calls), 1)

    def test_detail_fills_missing_songs_and_keeps_playlist_order(self):
        response = self.client.get('/api/discover/playlists/42')
        data = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertEqual([t['identifier'] for t in data['tracks']], ['1', '2', '3'])
        self.assertEqual(data['count'], 3)
        self.assertEqual(data['total'], 3)
        self.assertTrue(all(t['source'] == 'NeteaseMusicClient' for t in data['tracks']))
        self.assertEqual(self.client.get('/api/discover/playlists/42').get_json(), data)
        self.assertEqual(self.factory.call_count, 3)

    def test_only_ids_in_public_catalog_can_be_loaded(self):
        self.assertEqual(self.client.get('/api/discover/playlists/9999').status_code, 404)
        self.assertEqual(self.client.get('/api/discover/playlists/arbitrary-url').status_code, 404)
        self.assertEqual(len(self.calls), 1)
        self.factory.assert_not_called()

    def test_temporary_outage_uses_labelled_cache_but_not_expired_cache(self):
        self.store.catalog()
        self.now += 901
        self.fail = True
        self.assertTrue(self.client.get('/api/discover/playlists').get_json()['stale'])
        self.now += 86400
        self.assertEqual(self.client.get('/api/discover/playlists').status_code, 502)

    def test_upstream_failure_is_retryable(self):
        self.store.catalog()
        self.fail = True
        response = self.client.get('/api/discover/playlists/42')
        self.assertEqual(response.status_code, 502)
        self.assertIn('重试', response.get_json()['error'])
        self.assertFalse(self.store.details)


if __name__ == '__main__':
    unittest.main()
