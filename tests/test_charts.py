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
        self.now = 1000
        self.songs = [dict(mid='original-01', title='歌名（原唱版）', singer=[dict(name='原唱歌手')])]
        self.fetcher = Mock(return_value=dict(songs=self.songs, update_time='2026-11-29'))
        self.factory = Mock(side_effect=lambda song: dict(identifier=song['mid'], song_name=song['title'],
                                                        stream_url='/api/stream/' + song['mid']))
        self.store = charts.ChartStore(self.factory, fetcher=self.fetcher, clock=lambda: self.now, ttl=600)
        app = Flask(__name__)
        app.register_blueprint(charts.create_charts_blueprint(self.factory, self.store))
        self.client = app.test_client()

    def test_catalog_uses_only_known_qq_charts(self):
        result = self.client.get('/api/charts').get_json()['charts']
        self.assertEqual([item['top_id'] for item in result], [26, 62, 27, 4])
        self.assertTrue(all(item['source'] == 'QQMusicClient' for item in result))
        self.assertEqual(self.client.get('/api/charts/arbitrary-url').status_code, 404)
        self.fetcher.assert_not_called()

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
        self.factory.assert_called_once()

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


if __name__ == '__main__':
    unittest.main()
