"""随机听歌的平台歌单池，只读取公开精选，不接触用户账号和本地歌单。"""
import json
import threading
import time
import urllib.parse

from flask import Blueprint, jsonify

from .charts import read_json


class DiscoveryStore:
    def __init__(self, track_factory, reader=read_json, clock=time.time):
        self.track_factory = track_factory
        self.reader = reader
        self.clock = clock
        self.catalog_cache = None
        self.details = {}
        self.catalog_lock = threading.Lock()
        self.detail_lock = threading.Lock()

    def read(self, path):
        return self.reader('https://music.163.com/api/' + path, 'https://music.163.com/')

    def catalog(self):
        with self.catalog_lock:
            previous = self.catalog_cache
            if previous and self.clock() - previous['fetched_at'] < 900:
                return dict(previous, stale=False)
            try:
                result = self.read('personalized/playlist?limit=30')
                if result.get('code') != 200:
                    raise ValueError('平台暂不可用')
                playlists = []
                seen = set()
                for item in result.get('result') or []:
                    identifier = str(item.get('id') or '')
                    if not identifier.isdigit() or identifier in seen or not item.get('name'):
                        continue
                    seen.add(identifier)
                    playlists.append(dict(id=identifier, name=item['name'],
                                          cover_url=str(item.get('picUrl') or '').replace('http://', 'https://', 1),
                                          source_label='网易云音乐', track_count=item.get('trackCount') or 0))
                if not playlists:
                    raise ValueError('平台暂无公开歌单')
                self.catalog_cache = dict(playlists=playlists, fetched_at=self.clock())
                return dict(self.catalog_cache, stale=False)
            except (OSError, ValueError):
                if previous and self.clock() - previous['fetched_at'] < 86400:
                    return dict(previous, stale=True)
                raise

    def detail(self, identifier):
        # 仅允许精选池中的 ID，不接受任意 URL 或用户账号信息。
        playlist = next((p for p in self.catalog()['playlists'] if p['id'] == identifier), None)
        if playlist is None:
            raise KeyError(identifier)
        with self.detail_lock:
            now = self.clock()
            self.details = {key: item for key, item in self.details.items() if now - item['fetched_at'] < 600}
            if identifier in self.details:
                return self.details[identifier]
            result = self.read('v6/playlist/detail?' + urllib.parse.urlencode({'id': identifier}))
            info = result.get('playlist') or {}
            if result.get('code') != 200:
                raise ValueError('歌单暂不可用')
            songs = {str(t['id']): t for t in info.get('tracks') or [] if t.get('id') and t.get('name')}
            identifiers = list(dict.fromkeys(str(t['id']) for t in info.get('trackIds') or [] if t.get('id')))
            identifiers = identifiers or list(songs)
            # 平台详情常只返回前十首，按原顺序分批补齐，避免只播放十首的截断歌单。
            wanted = identifiers[:1000]
            missing = [i for i in wanted if i not in songs]
            for offset in range(0, len(missing), 200):
                query = urllib.parse.urlencode({'c': json.dumps([{'id': int(i)} for i in missing[offset:offset + 200]])})
                extra = self.read('v3/song/detail?' + query)
                if extra.get('code') != 200:
                    raise ValueError('歌单曲目加载失败')
                songs.update({str(t['id']): t for t in extra.get('songs') or [] if t.get('id') and t.get('name')})
            tracks = [self.track_factory(songs[i], 'NeteaseMusicClient') for i in wanted if i in songs]
            if not tracks:
                raise ValueError('歌单暂无可用曲目')
            entry = dict(playlist, tracks=tracks, count=len(tracks), total=info.get('trackCount') or len(identifiers),
                         fetched_at=self.clock())
            # 单张歌单最多 1000 首，限制轮换歌单占用的常驻空间。
            if len(self.details) >= 5:
                self.details.pop(next(iter(self.details)))
            self.details[identifier] = entry
            return entry


def create_discovery_blueprint(track_factory, store=None):
    bp = Blueprint('discovery', __name__)
    store = store or DiscoveryStore(track_factory)

    @bp.after_request
    def no_cache(response):
        response.headers['Cache-Control'] = 'no-store'
        return response

    @bp.get('/api/discover/playlists')
    def catalog():
        try:
            return jsonify(store.catalog())
        except (OSError, ValueError):
            return jsonify(error='网络歌单暂时无法加载，请稍后重试'), 502

    @bp.get('/api/discover/playlists/<identifier>')
    def detail(identifier):
        try:
            return jsonify(store.detail(identifier))
        except KeyError:
            return jsonify(error='这张歌单已不在精选池中，请重新抽取'), 404
        except (OSError, ValueError):
            return jsonify(error='这张歌单暂时无法加载，请重试或重新抽取'), 502

    return bp
