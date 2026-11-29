"""公开音乐榜单：读取各平台排名元数据，播放复用本站音频接口。"""
import datetime
import json
import os
import threading
import time
import urllib.parse
import urllib.request
from flask import Blueprint, jsonify

PLATFORMS = (
    dict(id='qq', label='QQ音乐', source='QQMusicClient'),
    dict(id='netease', label='网易云音乐', source='NeteaseMusicClient'),
    dict(id='kugou', label='酷狗音乐', source='KugouMusicClient'),
)
CHARTS = (
    dict(id='qq-hot', platform='qq', title='热歌榜', subtitle='大家正在听', top_id=26, tone='mint'),
    dict(id='qq-rising', platform='qq', title='飙升榜', subtitle='发现上升的旋律', top_id=62, tone='teal'),
    dict(id='qq-new', platform='qq', title='新歌榜', subtitle='新鲜好歌先听', top_id=27, tone='sage'),
    dict(id='qq-popular', platform='qq', title='流行指数榜', subtitle='追踪流行风向', top_id=4, tone='forest'),
    dict(id='netease-hot', platform='netease', title='热歌榜', subtitle='大家正在听', top_id=3778678, tone='mint'),
    dict(id='netease-rising', platform='netease', title='飙升榜', subtitle='发现上升的旋律', top_id=19723756, tone='teal'),
    dict(id='netease-new', platform='netease', title='新歌榜', subtitle='新鲜好歌先听', top_id=3779629, tone='sage'),
    dict(id='netease-original', platform='netease', title='原创榜', subtitle='听见原创的声音', top_id=2884035, tone='forest'),
    dict(id='kugou-hot', platform='kugou', title='TOP500', subtitle='酷狗热门好歌', top_id=8888, tone='mint'),
    dict(id='kugou-rising', platform='kugou', title='飙升榜', subtitle='发现上升的旋律', top_id=6666, tone='teal'),
    dict(id='kugou-new', platform='kugou', title='新歌榜', subtitle='新鲜好歌先听', top_id=74534, tone='sage'),
    dict(id='kugou-mainland', platform='kugou', title='内地榜', subtitle='发现华语好音乐', top_id=31308, tone='forest'),
)


def enabled_platforms():
    # 酷狗会向部分境外服务器返回提示页，默认仅启用已验证可用的两个平台。
    enabled = os.environ.get('SOUNDFLOW_CHART_PLATFORMS', 'qq,netease').split(',')
    result = [p for p in PLATFORMS if p['id'] in {x.strip() for x in enabled}]
    return result or [PLATFORMS[0]]


def catalog():
    platforms = {item['id']: item for item in enabled_platforms()}
    result = []
    for chart in CHARTS:
        if chart['platform'] not in platforms:
            continue
        platform = platforms[chart['platform']]
        top_id = chart['top_id']
        url = {
            'qq': f'https://y.qq.com/n/ryqq/toplist/{top_id}',
            'netease': f'https://music.163.com/#/discover/toplist?id={top_id}',
            'kugou': f'https://m.kugou.com/rank/info/?rankid={top_id}',
        }[chart['platform']]
        result.append(dict(chart, source=platform['source'], source_label=platform['label'], source_url=url))
    return result


def read_json(url, referer):
    req = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0', 'Referer': referer})
    with urllib.request.urlopen(req, timeout=12) as response:
        return json.load(response)


def fetch_qq_chart(top_id):
    payload = {
        'comm': {'ct': 24, 'cv': 0},
        'req_1': {'module': 'musicToplist.ToplistInfoServer', 'method': 'GetDetail',
                  'param': {'topid': top_id, 'num': 100, 'offset': 0}},
    }
    url = 'https://u.y.qq.com/cgi-bin/musicu.fcg?' + urllib.parse.urlencode({'data': json.dumps(payload)})
    result = read_json(url, 'https://y.qq.com/')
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


def fetch_netease_chart(top_id):
    result = read_json(f'https://music.163.com/api/playlist/detail?id={top_id}', 'https://music.163.com/')
    playlist = result.get('result') or result.get('playlist') or {}
    if result.get('code') != 200:
        raise ValueError('网易云音乐榜单暂时不可用')
    songs = [song for song in (playlist.get('tracks') or [])
             if isinstance(song, dict) and song.get('id') and song.get('name')]
    if not songs:
        raise ValueError('网易云音乐榜单暂未返回曲目')
    timestamp = playlist.get('trackUpdateTime') or playlist.get('updateTime')
    updated = datetime.datetime.fromtimestamp(timestamp / 1000, datetime.timezone.utc).astimezone(
        datetime.timezone(datetime.timedelta(hours=8))).strftime('%Y-%m-%d') if timestamp else ''
    return dict(songs=songs[:100], update_time=updated)


def fetch_kugou_chart(top_id):
    result = read_json(f'https://m.kugou.com/rank/info/?rankid={top_id}&page=1&pagesize=100&json=true',
                       'https://m.kugou.com/')
    if result.get('__Tpl') == 'outsidetpl.html':
        raise ValueError('酷狗音乐暂不向当前服务器地区提供榜单')
    songs = [song for song in ((result.get('songs') or {}).get('list') or [])
             if isinstance(song, dict) and song.get('hash') and song.get('songname')]
    if not songs:
        raise ValueError('酷狗音乐榜单暂未返回曲目')
    return dict(songs=songs[:100], update_time=str((result.get('info') or {}).get('rank_id_publish_date') or '')[:10])


def track_metadata(track, source):
    """保留平台曲目标识、歌手和版本，供轻量注册及后续音频解析使用。"""
    if source == 'QQMusicClient':
        album = track.get('album') or {}
        album_mid = album.get('mid')
        seconds = int(track.get('interval') or 0)
        title = track.get('title') or track.get('name') or ''
        singers = ' / '.join(s['name'] for s in track.get('singer', []) if s.get('name'))
        identifier = str(track['mid'])
        album_name = album.get('title') or album.get('name') or ''
        cover = f'https://y.gtimg.cn/music/photo_new/T002R300x300M000{album_mid}.jpg' if album_mid else ''
    elif source == 'NeteaseMusicClient':
        album = track.get('album') or track.get('al') or {}
        seconds = int(track.get('duration') or track.get('dt') or 0) // 1000
        title = track['name']
        singers = ' / '.join(s['name'] for s in (track.get('artists') or track.get('ar') or []) if s.get('name'))
        identifier = str(track['id'])
        album_name = album.get('name') or ''
        cover = album.get('picUrl') or ''
    elif source == 'KugouMusicClient':
        seconds = int(track.get('duration') or 0)
        title = track['songname']
        singers = ' / '.join(s['author_name'] for s in track.get('authors', []) if s.get('author_name'))
        singers = singers or track.get('singername') or track.get('h5_author_name') or track.get('filename', '').partition(' - ')[0]
        identifier = str(track['hash'])
        album_name = track.get('album_name') or ''
        cover = (track.get('album_sizable_cover') or (track.get('trans_param') or {}).get('union_cover') or '').replace('{size}', '300')
    else:
        raise ValueError('不支持的榜单平台')
    return dict(source=source, song_name=title, singers=singers, album=album_name, identifier=identifier,
                duration=f'{seconds // 60:02d}:{seconds % 60:02d}', duration_s=seconds,
                cover_url=cover.replace('http://', 'https://', 1))


class ChartStore:
    def __init__(self, track_factory, fetchers=None, clock=time.time, ttl=600):
        self.track_factory = track_factory
        self.fetchers = fetchers if fetchers is not None else {
            'QQMusicClient': fetch_qq_chart, 'NeteaseMusicClient': fetch_netease_chart,
            'KugouMusicClient': fetch_kugou_chart,
        }
        self.clock = clock
        self.ttl = ttl
        self.entries = {}
        self.locks = {chart['id']: threading.Lock() for chart in CHARTS}

    def get(self, chart_id):
        chart = next((item for item in catalog() if item['id'] == chart_id), None)
        if chart is None:
            raise KeyError(chart_id)
        # 每张榜单独立加锁与缓存，平台切换不会混入另一平台的曲目。
        with self.locks[chart_id]:
            previous = self.entries.get(chart_id)
            now = self.clock()
            if previous and now - previous['fetched_at'] < self.ttl:
                return dict(previous, stale=False)
            try:
                result = self.fetchers[chart['source']](chart['top_id'])
                tracks = [self.track_factory(song, chart['source']) for song in result['songs']]
                if not tracks:
                    raise ValueError('榜单暂未返回曲目')
                entry = dict(chart, tracks=tracks, count=len(tracks),
                             update_time=result['update_time'], fetched_at=self.clock())
                self.entries[chart_id] = entry
                return dict(entry, stale=False)
            except (OSError, ValueError):
                # 短暂断网时展示最近一天的真实缓存，并明确标注。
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
        return jsonify(charts=catalog(), platforms=enabled_platforms())

    @bp.get('/api/charts/<chart_id>')
    def chart_detail(chart_id):
        try:
            return jsonify(store.get(chart_id))
        except KeyError:
            return jsonify(error='未找到该榜单'), 404
        except (OSError, ValueError):
            return jsonify(error='榜单暂时无法加载，请稍后重试'), 502

    return bp
