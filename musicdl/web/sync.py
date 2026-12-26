"""短期跨设备同步：六位数字码供手动输入，长令牌保留旧链接兼容。"""
import json
import re
import secrets
import threading
import time
import uuid
import zlib
from flask import Blueprint, jsonify, request


class SyncSessions:
    def __init__(self, ttl=900, clock=None):
        self.ttl = ttl
        self.clock = clock or time.time
        self._entries = {}
        self._requests = {}
        self._cleanup_timer = None
        self._lock = threading.Lock()

    def _clean(self, now):
        for key in [key for key, value in self._entries.items() if value['expires_at'] <= now]:
            self._entries.pop(key, None)
        for key in [key for key, value in self._requests.items() if value[0] + 60 <= now]:
            self._requests.pop(key, None)

    def _expire(self):
        with self._lock:
            self._cleanup_timer = None
            self._clean(self.clock())
            self._schedule_cleanup()

    def _schedule_cleanup(self):
        if self._entries and self._cleanup_timer is None:
            delay = min(item['expires_at'] for item in self._entries.values()) - self.clock()
            self._cleanup_timer = threading.Timer(max(1, delay), self._expire)
            self._cleanup_timer.daemon = True
            self._cleanup_timer.start()

    def create(self, data):
        payload = zlib.compress(json.dumps(data, ensure_ascii=False, separators=(',', ':')).encode(), level=1)
        with self._lock:
            now = self.clock()
            self._clean(now)
            # 六位码作为字符串保存，保留前导零；碰撞时重试，绝不覆盖仍有效的歌单。
            for _ in range(128):
                code = f'{secrets.randbelow(1000000):06d}'
                if code not in self._entries:
                    break
            else:
                raise RuntimeError('同步服务繁忙，请稍后重试')
            token = uuid.uuid4().hex[:12]
            while token in self._entries:
                token = uuid.uuid4().hex[:12]
            entry = {'data': payload, 'expires_at': now + self.ttl}
            self._entries[code] = self._entries[token] = entry
            self._schedule_cleanup()
            return code, token

    def get(self, token):
        with self._lock:
            self._clean(self.clock())
            entry = self._entries.get(token)
        return json.loads(zlib.decompress(entry['data'])) if entry else None

    def allow_lookup(self, client):
        with self._lock:
            now = self.clock()
            self._clean(now)
            start, count = self._requests.get(client, (now, 0))
            self._requests[client] = (start, count + 1)
            return count < 30


def create_sync_blueprint(resolve_endpoint, sessions=None):
    sessions = sessions or SyncSessions()
    blueprint = Blueprint('playlist_sync', __name__)

    @blueprint.after_request
    def no_cache(response):
        response.headers['Cache-Control'] = 'no-store'
        return response

    @blueprint.post('/api/sync/create')
    def create():
        data = request.get_json(silent=True)
        if not isinstance(data, dict) or not data:
            return jsonify(success=False, error='无效的配置数据'), 400
        try:
            code, token = sessions.create(data)
        except RuntimeError as error:
            return jsonify(success=False, error=str(error)), 503
        endpoint = resolve_endpoint(request)
        return jsonify(
            success=True, sync_code=code, token=token, expires_in=sessions.ttl,
            sync_url=f"{endpoint['base_url'].rstrip('/')}/#sync={token}",
            base_url=endpoint['base_url'], env_type=endpoint['env_type'],
            badge_text=endpoint['badge_text'],
            sub_text='在另一台设备输入六位同步码即可导入歌单，有效期 15 分钟'
        )

    @blueprint.get('/api/sync/get/<token>')
    def get(token):
        # 使用服务器看到的来源地址；不信任可任意伪造的 X-Forwarded-For。
        if not sessions.allow_lookup(request.remote_addr or 'unknown'):
            response = jsonify(success=False, error='查询过于频繁，请一分钟后重试')
            response.headers['Retry-After'] = '60'
            return response, 429
        if not re.fullmatch(r'(?:[0-9]{6}|[a-fA-F0-9]{12})', token):
            return jsonify(success=False, error='请输入六位数字同步码'), 400
        data = sessions.get(token)
        if data is None:
            return jsonify(success=False, error='同步码已过期或不存在，请在网页重新生成'), 404
        return jsonify(success=True, data=data)

    return blueprint
