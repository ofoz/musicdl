"""QQ 音乐公开榜单：只读取排名元数据，播放复用本站音频接口。"""
import json
import threading
import time
import urllib.parse
import urllib.request
from flask import Blueprint, jsonify

CHARTS = (
    dict(id='qq-hot', title='热歌榜', subtitle='大家正在听', top_id=26, color='#be4565'),
    dict(id='qq-rising', title='飙升榜', subtitle='发现上升的旋律', top_id=62, color='#b75e26'),
    dict(id='qq-new', title='新歌榜', subtitle='新鲜好歌先听', top_id=27, color='#177e70'),
    dict(id='qq-popular', title='流行指数榜', subtitle='追踪流行风向', top_id=4, color='#5965b2'),
)


def catalog():
    return [dict(item, source='QQMusicClient', source_label='QQ音乐',
                 source_url=f'https://y.qq.com/n/ryqq/toplist/{item["top_id"]}') for item in CHARTS]


def fetch_qq_chart(top_id):
    payload = {
        'comm': {'ct': 24, 'cv': 0},
        'req_1': {'module': 'musicToplist.ToplistInfoServer', 'method': 'GetDetail',
                  'param': {'topid': top_id, 'num': 100, 'offset': 0}},
    }
    url = 'https://u.y.qq.com/cgi-bin/musicu.fcg?' + urllib.parse.urlencode({'data': json.dumps(payload)})
    req = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0', 'Referer': 'https://y.qq.com/'})
    with urllib.request.urlopen(req, timeout=8) as response:
        result = json.load(response)
    detail = result.get('req_1') or {}
    if result.get('code') != 0 or detail.get('code') != 0:
        raise ValueError('QQ音乐榜单暂时不可用')
    data = detail.get('data') or {}
    songs = [song for song in (data.get('songInfoList') or [])
             if isinstance(song, dict) and song.get('mid') and song.get('title')]
    if not songs:
        raise ValueError('QQ音乐榜单暂未返回曲目')
    info = data.get('data') or {}
    return dict(songs=songs[:100], update_time=str(info.get('updateTime') or info.get('period') or ''))


class ChartStore:
    def __init__(self, track_factory, fetcher=fetch_qq_chart, clock=time.time, ttl=600):
        self.track_factory = track_factory
        self.fetcher = fetcher
        self.clock = clock
        self.ttl = ttl
        self.entries = {}
        self.locks = {chart['id']: threading.Lock() for chart in CHARTS}

    def get(self, chart_id):
        chart = next((item for item in catalog() if item['id'] == chart_id), None)
        if chart is None:
            raise KeyError(chart_id)
        # 每张榜单独立加锁；并发首次访问只请求一次上游，不重复注册曲目。
        with self.locks[chart_id]:
            previous = self.entries.get(chart_id)
            now = self.clock()
            if previous and now - previous['fetched_at'] < self.ttl:
                return dict(previous, stale=False)
            try:
                result = self.fetcher(chart['top_id'])
                tracks = [self.track_factory(song) for song in result['songs']]
                if not tracks:
                    raise ValueError('榜单暂未返回曲目')
                entry = dict(chart, tracks=tracks, count=len(tracks),
                             update_time=result['update_time'], fetched_at=self.clock())
                self.entries[chart_id] = entry
                return dict(entry, stale=False)
            except (OSError, ValueError):
                # 暂时断网时展示最近一天的真实缓存，并明确标注，绝不伪造排名。
                if previous and now - previous['fetched_at'] < 86400:
                    return dict(previous, stale=True)
                raise


def create_charts_blueprint(track_factory, store=None):
    bp = Blueprint('charts', __name__)
    store = store or ChartStore(track_factory)

    @bp.after_request
    def no_cache(response):
        response.headers['Cache-Control'] = 'no-store'
        return response

    @bp.get('/api/charts')
    def list_charts():
        return jsonify(charts=catalog())

    @bp.get('/api/charts/<chart_id>')
    def chart_detail(chart_id):
        try:
            return jsonify(store.get(chart_id))
        except KeyError:
            return jsonify(error='未找到该榜单'), 404
        except (OSError, ValueError):
            return jsonify(error='榜单暂时无法加载，请稍后重试'), 502

    return bp
