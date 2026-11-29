"""公开榜单接口回归：请求合并、过期缓存和可播放曲目契约。"""
import importlib.util
import io
import json
import unittest
from pathlib import Path
from unittest.mock import Mock, patch
from flask import Flask

spec = importlib.util.spec_from_file_location('music_charts', Path(__file__).resolve().parents[1] / 'musicdl/web/charts.py')
charts = importlib.util.module_from_spec(spec)
spec.loader.exec_module(charts)


class ChartsTests(unittest.TestCase):
    def setUp(self):
        environment = patch.dict(charts.os.environ, {}, clear=True)
        environment.start()
        self.addCleanup(environment.stop)
        self.now = 1000
        self.songs = [dict(mid='original-01', title='歌名（原唱版）', singer=[dict(name='原唱歌手')])]
        self.fetcher = Mock(return_value=dict(songs=self.songs, update_time='2026-11-29'))
        self.factory = Mock(side_effect=lambda song, source: dict(source=source, identifier=song['mid'], song_name=song['title'],
                                                        stream_url='/api/stream/' + song['mid']))
        self.store = charts.ChartStore(self.factory, fetchers={p['source']: self.fetcher for p in charts.PLATFORMS}, clock=lambda: self.now, ttl=600)
        app = Flask(__name__)
        app.register_blueprint(charts.create_charts_blueprint(self.factory, self.store))
        self.client = app.test_client()

    def test_catalog_uses_known_platforms_and_keeps_qq_first(self):
        result = self.client.get('/api/charts').get_json()['charts']
        self.assertEqual([item['top_id'] for item in result[:4]], [26, 62, 27, 4])
        self.assertEqual([p['id'] for p in self.client.get('/api/charts').get_json()['platforms']], ['qq', 'netease'])
        self.assertEqual(len(result), 8)
        for platform in charts.enabled_platforms():
            group = [c for c in result if c['platform'] == platform['id']]
            self.assertEqual(len(group), 4)
            self.assertTrue(all(c['source'] == platform['source'] for c in group))
        self.assertEqual(self.client.get('/api/charts/arbitrary-url').status_code, 404)
        self.fetcher.assert_not_called()

    def test_optional_platforms_are_explicit_and_invalid_config_falls_back(self):
        self.assertEqual(self.client.get('/api/charts/kugou-hot').status_code, 404)
        with patch.dict(charts.os.environ, SOUNDFLOW_CHART_PLATFORMS='qq,netease,kugou'):
            self.assertEqual(len(self.client.get('/api/charts').get_json()['charts']), 12)
        with patch.dict(charts.os.environ, SOUNDFLOW_CHART_PLATFORMS='invalid'):
            self.assertEqual([p['id'] for p in charts.enabled_platforms()], ['qq'])

    def test_track_versions_and_streams_preserved_and_cached(self):
        first = self.client.get('/api/charts/qq-hot')
        second = self.client.get('/api/charts/qq-hot')
        self.assertEqual(first.status_code, 200)
        self.assertEqual(first.get_json(), second.get_json())
        track = first.get_json()['tracks'][0]
        self.assertEqual(track['identifier'], 'original-01')
        self.assertEqual(track['song_name'], '歌名（原唱版）')
        self.assertTrue(track['stream_url'].startswith('/api/stream/'))
        self.assertEqual(first.headers['Cache-Control'], 'no-store')
        self.fetcher.assert_called_once_with(26)
        self.factory.assert_called_once_with(self.songs[0], 'QQMusicClient')

    def test_expired_data_refreshes_and_old_cache_is_labelled_on_outage(self):
        initial = self.store.get('qq-hot')
        self.now += 601
        self.fetcher.side_effect = OSError('上游暂不可用')
        cached = self.store.get('qq-hot')
        self.assertTrue(cached['stale'])
        self.assertEqual(cached['fetched_at'], initial['fetched_at'])
        self.fetcher.side_effect = None
        self.now += 1
        refreshed = self.store.get('qq-hot')
        self.assertFalse(refreshed['stale'])
        self.assertEqual(refreshed['fetched_at'], self.now)
        self.now += 86401
        self.fetcher.side_effect = OSError('上游暂不可用')
        self.assertEqual(self.client.get('/api/charts/qq-hot').status_code, 502)

    def test_no_cache_outage_and_empty_list_never_claim_success(self):
        self.fetcher.side_effect = OSError('网络不可用')
        self.assertEqual(self.client.get('/api/charts/qq-hot').status_code, 502)
        self.fetcher.side_effect = None
        self.fetcher.return_value = dict(songs=[], update_time='')
        self.assertEqual(self.client.get('/api/charts/qq-hot').status_code, 502)
        self.assertFalse(self.store.entries)

    def test_official_response_preserves_rank_order_and_rejects_errors(self):
        payload = dict(code=0, req_1=dict(code=0, data=dict(songInfoList=self.songs,
                                                         data=dict(updateTime='2026-11-29'))))
        with patch.object(charts.urllib.request, 'urlopen', return_value=io.BytesIO(json.dumps(payload).encode())) as request:
            result = charts.fetch_qq_chart(26)
        self.assertEqual(result['songs'], self.songs)
        self.assertEqual(result['update_time'], '2026-11-29')
        self.assertIn('u.y.qq.com', request.call_args.args[0].full_url)
        with patch.object(charts.urllib.request, 'urlopen', return_value=io.BytesIO(b'{"code":-1}')):
            with self.assertRaises(ValueError):
                charts.fetch_qq_chart(26)

    def test_platform_switch_keeps_caches_and_track_sources_separate(self):
        qq = self.store.get('qq-hot')
        netease = self.store.get('netease-hot')
        with patch.dict(charts.os.environ, SOUNDFLOW_CHART_PLATFORMS='qq,netease,kugou'):
            kugou = self.store.get('kugou-hot')
        self.assertEqual([x['tracks'][0]['source'] for x in [qq, netease, kugou]],
                         ['QQMusicClient', 'NeteaseMusicClient', 'KugouMusicClient'])
        self.assertEqual(self.store.get('qq-hot'), qq)
        self.assertEqual(self.fetcher.call_count, 3)
        self.assertEqual(set(self.store.entries), {'qq-hot', 'netease-hot', 'kugou-hot'})

    def test_netease_metadata_retains_id_artists_version_and_duration(self):
        song = dict(id=123, name='测试（现场版）', artists=[dict(name='原唱'), dict(name='嘉宾')],
                    album=dict(name='现场专辑', picUrl='http://p1.music.126.net/cover.jpg'), duration=185123)
        with patch.object(charts, 'read_json', return_value=dict(code=200, result=dict(tracks=[song], trackUpdateTime=1795881600000))):
            result = charts.fetch_netease_chart(3778678)
        self.assertEqual(result['songs'], [song])
        track = charts.track_metadata(song, 'NeteaseMusicClient')
        self.assertEqual(track['identifier'], '123')
        self.assertEqual(track['song_name'], '测试（现场版）')
        self.assertEqual(track['singers'], '原唱 / 嘉宾')
        self.assertEqual(track['duration'], '03:05')
        self.assertTrue(track['cover_url'].startswith('https://'))
        with patch.object(charts, 'read_json', return_value=dict(code=403)):
            with self.assertRaises(ValueError): charts.fetch_netease_chart(3778678)

    def test_kugou_metadata_retains_hash_and_own_rank_order(self):
        songs = [dict(hash='HASH1', songname='歌曲（原版）', authors=[dict(author_name='歌手')],
                      duration=201, album_sizable_cover='http://imge.kugou.com/{size}/cover.jpg'),
                 dict(hash='HASH2', songname='第二首', filename='另一歌手 - 第二首')]
        with patch.object(charts, 'read_json', return_value=dict(songs=dict(list=songs), info=dict(rank_id_publish_date='2026-11-29 08:30:01'))):
            result = charts.fetch_kugou_chart(8888)
        self.assertEqual([s['hash'] for s in result['songs']], ['HASH1', 'HASH2'])
        self.assertEqual(result['update_time'], '2026-11-29')
        track = charts.track_metadata(songs[0], 'KugouMusicClient')
        self.assertEqual(track['identifier'], 'HASH1')
        self.assertEqual(track['singers'], '歌手')
        self.assertEqual(track['duration'], '03:21')
        self.assertEqual(track['cover_url'], 'https://imge.kugou.com/300/cover.jpg')
        self.assertEqual(charts.track_metadata(songs[1], 'KugouMusicClient')['singers'], '另一歌手')
        with patch.object(charts, 'read_json', return_value={'__Tpl': 'outsidetpl.html'}):
            with self.assertRaisesRegex(ValueError, '服务器地区'): charts.fetch_kugou_chart(8888)
        with patch.object(charts, 'read_json', return_value=dict(songs=dict(list=[]))):
            with self.assertRaises(ValueError): charts.fetch_kugou_chart(8888)


if __name__ == '__main__':
    unittest.main()
