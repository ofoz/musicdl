"""Web 曲目索引。内存只留近期访问的歌曲，旧链接从 SQLite 恢复。"""
import json
import logging
import sqlite3
import threading
import time
import uuid
from collections import OrderedDict
from pathlib import Path

from musicdl.modules.utils import SongInfo


# 仅保留播放解析、歌词和音质判断要用的字段，排除二进制、凭据和原始响应。
_FIELDS = ('identifier', 'song_name', 'singers', 'album', 'duration', 'duration_s', 'file_size',
           'file_size_bytes', 'bitrate', 'ext', 'lyric', 'cover_url', 'protocol')
_SEARCH = ('mid', 'songmid', 'songid', 'MUSICRID', 'musicrid', 'sizeflac', 'size320',
           'hasLossless', 'haslossless', 'sqhash', 'SQFileHash', 'hqhash', 'HQFileHash')


def _encode(song, timestamp):
    data = {k: getattr(song, k) for k in _FIELDS if getattr(song, k) is not None}
    if isinstance(song.download_url, str) and song.download_url:
        data['download_url'] = song.download_url
        data['_direct_url_ts'] = getattr(song, '_direct_url_ts', None) or timestamp
        if isinstance(song.download_url_status, dict) and song.download_url_status.get('ok'):
            data['download_url_status'] = {'ok': True}
    search = song.raw_data.get('search') if isinstance(song.raw_data, dict) else None
    if isinstance(search, dict):
        raw = {k: search[k] for k in _SEARCH if k in search}
        raw.update({k: True for k in ('sq', 'hr', 'h', 'l', 'm') if search.get(k)})
        file = search.get('file')
        if isinstance(file, dict):
            raw['file'] = {k: file[k] for k in ('size_flac', 'size_320mp3', 'size_192aac', 'size_320aac') if k in file}
        if raw:
            data['raw_data'] = {'search': raw}
    return json.dumps(data, ensure_ascii=False, separators=(',', ':'), default=str)


class TrackRegistry:
    def __init__(self, directory, capacity=2000, retention=30 * 86400):
        self.capacity = max(1, capacity)
        self.retention = retention
        self._lock = threading.RLock()
        self._tracks = OrderedDict()
        self._db = None
        self.set_directory(directory)

    def set_directory(self, directory):
        path = Path(directory).resolve() / '.track_registry.sqlite3'
        with self._lock:
            if path == getattr(self, 'path', None):
                return
            self.close()
            self.path = path

    def close(self):
        with self._lock:
            if self._db is not None:
                self._db.close()
                self._db = None
            self._tracks.clear()

    def _connect(self):
        # 首次使用时才打开数据库，确保 --work-dir 已生效。所有数据库操作都在同一把锁下。
        if self._db is None:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            self.path.touch(mode=0o600, exist_ok=True)
            db = sqlite3.connect(self.path, check_same_thread=False)
            try:
                db.execute('PRAGMA journal_mode=WAL')
                db.execute('PRAGMA synchronous=NORMAL')
                db.execute('CREATE TABLE IF NOT EXISTS tracks(token TEXT PRIMARY KEY, source TEXT, song TEXT, touched INTEGER)')
                db.execute('CREATE INDEX IF NOT EXISTS tracks_age ON tracks(touched)')
                if db.execute('PRAGMA user_version').fetchone()[0] == 0:
                    with db:
                        self._import_json(db)
                        db.execute('PRAGMA user_version=1')
            except Exception:
                db.close()
                raise
            self._db = db
            self._next_cleanup = 0
        now = int(time.time())
        if now >= self._next_cleanup:
            with self._db:
                self._db.execute('DELETE FROM tracks WHERE touched < ?', (now - self.retention,))
            self._next_cleanup = now + 3600
        return self._db

    def _import_json(self, db):
        legacy = self.path.with_suffix('.json')
        if not legacy.is_file():
            return
        try:
            with legacy.open(encoding='utf-8') as stream:
                entries = json.load(stream)
        except (ValueError, OSError):
            logging.warning('无法读取旧曲目缓存，原文件已保留')
            return
        if not isinstance(entries, dict):
            return
        now = int(time.time())
        for token, item in entries.items():
            if not isinstance(item, dict) or not isinstance(item.get('song_info'), dict):
                continue
            song = SongInfo.fromdict(item['song_info'])
            db.execute('INSERT OR IGNORE INTO tracks VALUES(?,?,?,?)',
                       (token, item.get('source') or song.source or '', _encode(song, item.get('created_at') or now), now))

    def _remember(self, token, source, payload, touched):
        data = json.loads(payload)
        timestamp = data.pop('_direct_url_ts', 0)
        song = SongInfo(source=source, **data)
        song._direct_url_ts = timestamp
        self._tracks[token] = dict(song_info=song, source=source, touched=touched)
        if len(self._tracks) > self.capacity:
            self._tracks.popitem(last=False)
        return song

    def add(self, song_info, source):
        return self.add_batch([(song_info, source)])[0]

    def add_batch(self, items):
        # 歌单整批提交。浏览列表不代表会播放整张歌单，首次访问时再构造内存对象。
        now = int(time.time())
        rows, contexts = [], []
        for song, source in items:
            row = (uuid.uuid4().hex[:16], source, _encode(song, now), now)
            rows.append(row)
            # 少数音源的本地下载需要临时上下文，仅随内存条目保留，不写入数据库。
            if song.default_download_headers or song.default_download_cookies or (song.raw_data or {}).get('play_auth'):
                contexts.append((row, song))
        if rows:
            with self._lock:
                with self._connect() as db:
                    db.executemany('INSERT INTO tracks VALUES(?,?,?,?)', rows)
                for row, original in contexts:
                    cached = self._remember(*row)
                    cached.default_download_headers = original.default_download_headers
                    cached.default_download_cookies = original.default_download_cookies
                    if (original.raw_data or {}).get('play_auth'):
                        cached.raw_data['play_auth'] = original.raw_data['play_auth']
        return [row[0] for row in rows]

    def get(self, token):
        if not isinstance(token, str) or not token:
            return None
        with self._lock:
            db = self._connect()
            now = int(time.time())
            entry = self._tracks.get(token)
            if entry is None:
                row = db.execute('SELECT source,song,touched FROM tracks WHERE token=?', (token,)).fetchone()
                if not row:
                    return None
                self._remember(token, *row)
                entry = self._tracks[token]
            if entry['touched'] < now - self.retention:
                self._tracks.pop(token)
                return None
            self._tracks.move_to_end(token)
            if now - entry['touched'] >= 3600:
                with db:
                    db.execute('UPDATE tracks SET touched=? WHERE token=?', (now, token))
                entry['touched'] = now
            return entry

    def update(self, token, **changes):
        # 取封面、歌词和直链可能同时进行，期间即便发生淘汰也只合并本次变更。
        if not changes.keys() <= {'cover_url', 'lyric', 'download_url', 'ext', '_direct_url_ts'}:
            raise ValueError('无效的曲目更新字段')
        with self._lock, self._connect() as db:
            row = db.execute('SELECT song FROM tracks WHERE token=?', (token,)).fetchone()
            if not row:
                return
            payload = json.loads(row[0])
            payload.update(changes)
            db.execute('UPDATE tracks SET song=? WHERE token=?',
                       (json.dumps(payload, ensure_ascii=False, separators=(',', ':')), token))
            if token in self._tracks:
                song = self._tracks[token]['song_info']
                for field, value in changes.items():
                    setattr(song, field, value)
