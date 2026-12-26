"""按设备隔离的平台账号与只读歌单同步，不访问全局音源客户端。"""
import atexit
import hashlib
import hmac
import ipaddress
import json
import os
import secrets
import shutil
import sqlite3
import subprocess
import threading
import time
import uuid
from collections import defaultdict, deque
from contextlib import contextmanager
from concurrent.futures import Future, TimeoutError
from pathlib import Path
from urllib.parse import urlsplit

from cryptography.fernet import Fernet
from flask import Blueprint, jsonify, request

PLATFORMS = {'netease': '网易云音乐', 'qq': 'QQ 音乐', 'qishui': '汽水音乐', 'kugou': '酷狗音乐'}
SOURCES = {'netease': 'NeteaseMusicClient', 'qq': 'QQMusicClient', 'kugou': 'KugouMusicClient', 'qishui': 'SodaMusicClient'}
COOKIE = 'sf_account_session'
SESSION_SECONDS = 180 * 86400


def secure_session_cookie():
    """局域网 HTTP 支持设备会话；HTTPS 与公网地址继续使用 Secure。"""
    if request.is_secure or os.environ.get('SOUNDFLOW_PUBLIC_ORIGIN', '').startswith('https://'):
        return True
    if os.environ.get('SOUNDFLOW_ACCOUNT_INSECURE_COOKIE') == '1':
        return False
    hostname = urlsplit(request.host_url).hostname
    if hostname == 'localhost':
        return False
    try:
        address = ipaddress.ip_address(hostname)
    except ValueError:
        return True
    local_networks = ('10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16', '169.254.0.0/16', 'fc00::/7', 'fe80::/10')
    return not (address.is_loopback or any(address in ipaddress.ip_network(network) for network in local_networks))


class AccountError(Exception):
    def __init__(self, message, status=400):
        super().__init__(message)
        self.status = status


class AccountStore:
    def __init__(self, directory):
        self.directory = Path(directory)
        self.directory.mkdir(parents=True, exist_ok=True, mode=0o700)
        self.directory.chmod(0o700)
        key_path = self.directory / 'app.key'
        try:
            fd = os.open(key_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        except FileExistsError:
            pass
        else:
            with os.fdopen(fd, 'wb') as stream:
                stream.write(Fernet.generate_key())
        self.key = key_path.read_bytes()
        self.cipher = Fernet(self.key)
        self.db = self.directory / 'accounts.sqlite3'
        with self.connect() as db:
            db.executescript('''
                CREATE TABLE IF NOT EXISTS sessions (token TEXT PRIMARY KEY, owner TEXT UNIQUE, expires REAL);
                CREATE TABLE IF NOT EXISTS data (owner TEXT, key TEXT, value BLOB, PRIMARY KEY(owner,key));
            ''')
        self.db.chmod(0o600)

    @contextmanager
    def connect(self):
        db = sqlite3.connect(self.db, timeout=20)
        try:
            with db:
                yield db
        finally:
            db.close()

    def create_session(self):
        token, owner = secrets.token_urlsafe(32), uuid.uuid4().hex
        with self.connect() as db:
            db.execute('INSERT INTO sessions VALUES(?,?,?)', (hashlib.sha256(token.encode()).hexdigest(), owner, time.time() + SESSION_SECONDS))
        return token, owner

    def owner(self, token):
        with self.connect() as db:
            row = db.execute('SELECT owner,expires FROM sessions WHERE token=?', (hashlib.sha256(token.encode()).hexdigest(),)).fetchone()
        return row[0] if row and row[1] > time.time() else None

    def csrf(self, owner):
        return hmac.new(self.key, owner.encode(), hashlib.sha256).hexdigest()

    def get(self, owner, key, default=None):
        with self.connect() as db:
            row = db.execute('SELECT value FROM data WHERE owner=? AND key=?', (owner, key)).fetchone()
        return json.loads(self.cipher.decrypt(row[0])) if row else default

    def put(self, owner, key, value):
        encrypted = self.cipher.encrypt(json.dumps(value, ensure_ascii=False).encode())
        with self.connect() as db:
            db.execute('INSERT OR REPLACE INTO data VALUES(?,?,?)', (owner, key, encrypted))


class AccountGateway:
    """一个 Flask 进程管理一个 Node 子进程，通过私有管道通信。"""
    def __init__(self, directory, busy=lambda: False, idle_seconds=600):
        self.directory = str(directory)
        self.busy = busy
        self.idle_seconds = idle_seconds
        self.keep_until = 0
        self.process = None
        self.lock = threading.RLock()
        self.pending = {}
        atexit.register(self.close)

    def _start(self):
        if self.process and self.process.poll() is None:
            return
        root = Path(__file__).with_name('account_gateway')
        node = os.environ.get('SOUNDFLOW_NODE') or shutil.which('node')
        if not node or not (root / 'node_modules').exists():
            raise AccountError('账号服务尚未安装，请按 docs/account-sync.md 配置 Node 24 并执行 npm ci', 503)
        if subprocess.check_output([node, '--version'], timeout=5, text=True).split('.')[0] != 'v24':
            raise AccountError('账号服务需要 Node 24，请设置 SOUNDFLOW_NODE', 503)
        env = dict(os.environ, SOUNDFLOW_ACCOUNT_STATE=self.directory, LOG_LEVEL='silent')
        process = subprocess.Popen([node, str(root / 'main.cjs')], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, encoding='utf-8', env=env, bufsize=1)
        self.process = process
        self.keep_until = time.monotonic() + self.idle_seconds
        self._schedule_idle(process, self.idle_seconds)
        threading.Thread(target=self._read, args=(process,), daemon=True).start()

    def _schedule_idle(self, process, seconds):
        timer = threading.Timer(seconds, self._check_idle, args=(process,))
        timer.daemon = True
        timer.start()

    def _check_idle(self, process):
        with self.lock:
            if self.process is not process or process.poll() is not None:
                return
            remaining = self.keep_until - time.monotonic()
            if remaining > 0 or self.pending or self.busy():
                self._schedule_idle(process, remaining if remaining > 0 else self.idle_seconds)
                return
            # 关闭管道让 main.cjs 主动退出，兼容 nodejs-wheel 的 Python 启动器。
            self.process = None
            process.stdin.close()

    def _read(self, process):
        try:
            for line in process.stdout:
                data = json.loads(line)
                with self.lock:
                    future = self.pending.pop((process.pid, data['id']), None)
                    if process is self.process:
                        result = data.get('result')
                        expires = result.get('expires_at', 0) if isinstance(result, dict) else 0
                        # 扫码会话的过期时间来自协议服务，单位为毫秒。
                        delay = max(self.idle_seconds, expires / 1000 - time.time())
                        self.keep_until = max(self.keep_until, time.monotonic() + delay)
                        del result
                if future and not future.done():
                    if 'error' in data:
                        future.set_exception(AccountError(data['error'], data.get('status', 502)))
                    else:
                        future.set_result(data.get('result', {}))
                # 等待下一条消息期间不持有整页歌单和结果对象。
                del data, line, future
        except (ValueError, OSError):
            pass
        finally:
            with self.lock:
                if self.process is process:
                    self.process = None
                for key in list(self.pending):
                    if key[0] == process.pid:
                        future = self.pending.pop(key)
                        if not future.done():
                            future.set_exception(AccountError('账号协议进程已停止，请重试', 503))

            if not process.stdin.closed:
                try:
                    process.stdin.close()
                except OSError:
                    pass
            process.stdout.close()
            process.wait()

    def call(self, owner, platform, op, **args):
        future, identifier = Future(), uuid.uuid4().hex
        with self.lock:
            self._start()
            process = self.process
            key = (process.pid, identifier)
            self.pending[key] = future
            try:
                process.stdin.write(json.dumps(dict(id=identifier, scope=owner, platform=platform, op=op, args=args)) + '\n')
                process.stdin.flush()
            except (OSError, ValueError):
                self.pending.pop(key, None)
                raise AccountError('账号协议进程不可用，请重试', 503)
        try:
            return future.result(timeout=120)
        except TimeoutError:
            # 超时后结束进程，防止迟到的授权继续保存凭据；下次调用从加密状态恢复。
            with self.lock:
                if process.poll() is None:
                    process.kill()
            raise AccountError('平台请求超时，任务已停止，请稍后重试', 504)

    def close(self):
        with self.lock:
            if self.process and self.process.poll() is None:
                self.process.terminate()


class AccountService:
    def __init__(self, directory, gateway=None):
        self.store = AccountStore(directory)
        self.lock = threading.RLock()
        self.active = {}
        self.gateway = gateway or AccountGateway(directory, busy=lambda: bool(self.active))
        self.rates = defaultdict(deque)

    def limit(self, key, count, seconds=60):
        with self.lock:
            now = time.monotonic()
            queue = self.rates[key]
            while queue and queue[0] <= now - seconds:
                queue.popleft()
            if len(queue) >= count:
                raise AccountError('操作过于频繁，请稍后重试', 429)
            queue.append(now)
            if len(self.rates) > 10000:
                self.rates = defaultdict(deque, {k: v for k, v in self.rates.items() if v and v[-1] > now - 60})

    def connection(self, owner, platform):
        return self.store.get(owner, 'connection:' + platform, {'revision': 0, 'profile': None, 'catalog': []})

    def invalidate(self, owner, platform):
        with self.lock:
            connection = self.connection(owner, platform)
            connection['revision'] += 1
            self.store.put(owner, 'connection:' + platform, connection)
            job = self.active.get(owner)
            if job and job['platform'] == platform:
                job['_cancel'].set()
            return connection

    def operation(self, owner, platform, op, **args):
        with self.lock:
            if op == 'cancel':
                current = self.connection(owner, platform)
                if current.get('pending_id') != args.get('id'):
                    return {}
            if op in ('start', 'logout', 'cancel'):
                connection = self.invalidate(owner, platform)
            else:
                connection = self.connection(owner, platform)
        result = self.gateway.call(owner, platform, op, revision=connection['revision'], **args)
        with self.lock:
            current = self.connection(owner, platform)
            if current['revision'] != connection['revision']:
                raise AccountError('账号操作已被更新，请刷新后重试', 409)
            if op == 'logout':
                current.update(profile=None, catalog=[], pending_id=None)
            elif op == 'start':
                current['pending_id'] = result.get('id')
            elif op == 'cancel':
                current['pending_id'] = None
            elif op == 'poll' and result.get('status') == 'connected':
                current.update(profile=result['profile'], catalog=[], pending_id=None, revision=current['revision'] + 1)
            elif op == 'playlists':
                current['catalog'] = result
            self.store.put(owner, 'connection:' + platform, current)
        return result

    @staticmethod
    def public_job(job):
        return {k: v for k, v in job.items() if not k.startswith('_')}

    def start_job(self, owner, platform, ids):
        with self.lock:
            if owner in self.active:
                raise AccountError('已有同步任务，请等待完成或先取消', 409)
            connection = self.connection(owner, platform)
            if not connection['profile']:
                raise AccountError('请先连接平台账号', 401)
            catalog = {p['id']: p for p in connection['catalog']}
            if not isinstance(ids, list) or not ids or len(ids) > 10000 or any(not isinstance(i, str) or i not in catalog for i in ids):
                raise AccountError('请选择当前账号目录中的歌单', 400)
            ids = list(dict.fromkeys(ids))
            job = dict(id=uuid.uuid4().hex, platform=platform, status='running', total=len(ids), completed=0, current='', tracks=0, errors=[], warnings=[], keys=[], started_at=int(time.time()), _cancel=threading.Event())
            self.active[owner] = job
            self.store.put(owner, 'last-job', self.public_job(job))
            threading.Thread(target=self._run, args=(owner, connection, [catalog[i] for i in ids], job), daemon=True).start()
            return self.public_job(job)

    def _run(self, owner, connection, playlists, job):
        platform = job['platform']
        def check():
            if job['_cancel'].is_set() or self.connection(owner, platform)['revision'] != connection['revision']:
                raise AccountError('同步任务已取消', 409)
        try:
            # 协议进程重启或回收空闲实例后重新建立目录上下文；不依赖内存中的旧目录。
            latest = self.gateway.call(owner, platform, 'playlists', revision=connection['revision'])
            check()
            latest_by_id = {p['id']: p for p in latest}
            for playlist in playlists:
                check()
                job.update(current=playlist['name'], tracks=0)
                tracks, offset, expected, reported_total, pages = [], 0, None, None, set()
                try:
                    if playlist['id'] not in latest_by_id:
                        raise AccountError('歌单已不在平台目录中，已保留旧内容', 409)
                    playlist = latest_by_id[playlist['id']]
                    for _ in range(1000):
                        check()
                        page = self.gateway.call(owner, platform, 'tracks', id=playlist['id'], offset=offset, revision=connection['revision'])
                        check()
                        total, batch, next_offset = page.get('total'), page.get('tracks'), page.get('next')
                        platform_total = page.get('platform_total')
                        # 游标接口可能仅在末页给出总数；已知总数一旦出现必须保持一致。
                        if (total is not None and (type(total) is not int or total < 0 or total > 100000)) or not isinstance(batch, list) or (expected is not None and total is not None and expected != total):
                            raise AccountError('歌单在读取中发生变化或返回不完整，请重新同步', 502)
                        expected = total if total is not None else expected
                        if platform_total is not None:
                            if type(platform_total) is not int or platform_total < 0 or platform_total > 100000 or (reported_total is not None and reported_total != platform_total):
                                raise AccountError('平台歌单标记数量在读取中发生变化，请重新同步', 502)
                            reported_total = platform_total
                        fingerprint = hashlib.sha256(json.dumps(batch, sort_keys=True).encode()).hexdigest()
                        if batch and fingerprint in pages:
                            raise AccountError('平台重复返回同一页，本次未覆盖旧歌单', 502)
                        pages.add(fingerprint)
                        tracks.extend(batch)
                        job['tracks'] = len(tracks)
                        if len(tracks) > 100000:
                            raise AccountError('歌单超过本次同步上限，本次未覆盖旧歌单', 502)
                        if next_offset is None:
                            if expected is None or len(tracks) != expected:
                                if expected is not None:
                                    raise AccountError(f'平台标记 {expected} 首，曲目接口返回 {len(tracks)} 首，数量不一致，本次保留旧歌单', 502)
                                raise AccountError('歌单曲目未读取完整，本次未覆盖旧歌单', 502)
                            break
                        if not batch or not isinstance(next_offset, int) or next_offset <= offset or next_offset != len(tracks):
                            raise AccountError('歌单分页异常，本次未覆盖旧歌单', 502)
                        offset = next_offset
                    else:
                        raise AccountError('歌单超过本次同步上限，本次未覆盖旧歌单', 502)
                    key = hashlib.sha256(f"{owner}:{platform}:{connection['profile']['id']}:{playlist['id']}".encode()).hexdigest()
                    # 只保留允许的元数据，协议凭据不能借助曲目进入备份或全局缓存。
                    fields = ('identifier', 'source', 'source_label', 'song_name', 'singers', 'album', 'duration', 'cover_url', 'metadata_unavailable')
                    snapshot = dict(id='account_' + key, source_key=key, name=playlist['name'], status='ready', source=SOURCES[platform], source_label=PLATFORMS[platform], platform=platform, account_id=connection['profile']['id'], platform_playlist_id=playlist['id'], relation=playlist['kind'], synced_at=int(time.time()), tracks=[{k: t[k] for k in fields if k in t} for t in tracks])
                    with self.lock:
                        check()
                        self.store.put(owner, 'snapshot:' + key, snapshot)
                        job['keys'].append(key)
                    if reported_total is not None and reported_total != len(tracks):
                        job['warnings'].append({'id': playlist['id'], 'name': playlist['name'],
                            'message': f'平台标记 {reported_total} 首，接口可读取 {len(tracks)} 首；已同步接口返回的曲目'})
                except AccountError as error:
                    if job['_cancel'].is_set() or self.connection(owner, platform)['revision'] != connection['revision']:
                        raise
                    job['errors'].append({'id': playlist['id'], 'name': playlist['name'], 'error': str(error)})
                    if error.status == 401:
                        raise
                job['completed'] += 1
                self.store.put(owner, 'last-job', self.public_job(job))
            job['status'] = 'partial' if job['errors'] else 'completed'
        except AccountError as error:
            job['status'] = 'cancelled' if job['_cancel'].is_set() or self.connection(owner, platform)['revision'] != connection['revision'] else 'failed'
            job['error'] = str(error)
        except Exception:
            job.update(status='failed', error='同步服务发生异常，已保留上次成功的歌单，请重试')
        finally:
            with self.lock:
                job['current'] = ''
                self.store.put(owner, 'last-job', self.public_job(job))
                self.active.pop(owner, None)

    def last_job(self, owner):
        with self.lock:
            if owner in self.active:
                return self.public_job(self.active[owner])
            job = self.store.get(owner, 'last-job')
            if job and job['status'] == 'running':
                job.update(status='interrupted', error='服务已重启，请重新同步；已完成的歌单仍可保存')
            return job


def create_accounts_blueprint(directory=None, service=None):
    directory = directory or os.environ.get('SOUNDFLOW_ACCOUNT_STATE') or str(Path.home() / '.local/share/soundflow/accounts')
    # 延迟创建目录与数据库，普通搜索/播放不启动账号服务。
    service_lock, holder = threading.Lock(), [service]
    def get_service():
        with service_lock:
            if holder[0] is None:
                holder[0] = AccountService(directory)
        return holder[0]
    bp = Blueprint('accounts', __name__, url_prefix='/api/accounts')

    @bp.before_request
    def request_size():
        if request.content_length and request.content_length > 262144:
            raise AccountError('账号请求内容过大', 413)

    @bp.errorhandler(AccountError)
    def error_response(error):
        return jsonify(error=str(error)), error.status

    @bp.after_request
    def no_cache(response):
        response.headers['Cache-Control'] = 'no-store'
        response.headers['Vary'] = 'Cookie, Authorization'
        return response

    def same_origin():
        origin = request.headers.get('Origin')
        allowed = os.environ.get('SOUNDFLOW_PUBLIC_ORIGIN', request.host_url).rstrip('/')
        client = request.headers.get('X-SoundFlow-Client')
        if request.headers.get('Sec-Fetch-Site') == 'cross-site' or (origin and origin.rstrip('/') != allowed):
            raise AccountError('账号请求来源不匹配，请从本站页面操作', 403)
        if client not in ('web', 'android', 'ios'):
            raise AccountError('缺少账号请求标识', 403)

    def owner(mutation=False):
        current = get_service().store.owner(request.cookies.get(COOKIE, ''))
        if not current:
            raise AccountError('当前设备会话已失效，请重新打开账号面板', 401)
        if mutation:
            same_origin()
            if not hmac.compare_digest(request.headers.get('X-SoundFlow-CSRF', ''), get_service().store.csrf(current)):
                raise AccountError('账号请求校验失败，请刷新页面', 403)
        return current

    def platform_check(platform):
        if platform not in PLATFORMS:
            raise AccountError('暂不支持该平台', 404)

    @bp.post('/session')
    def session():
        same_origin()
        svc = get_service()
        current = svc.store.owner(request.cookies.get(COOKIE, ''))
        token = None
        if not current:
            svc.limit(('session', request.remote_addr), 10)
            token, current = svc.store.create_session()
        response = jsonify(csrf=svc.store.csrf(current), platforms=PLATFORMS)
        if token:
            response.set_cookie(COOKIE, token, max_age=SESSION_SECONDS, secure=secure_session_cookie(), httponly=True, samesite='Strict', path='/api/accounts')
        return response

    @bp.get('/state')
    def state():
        current, svc = owner(), get_service()
        return jsonify(platforms=[dict(id=p, label=label, **svc.connection(current, p)) for p, label in PLATFORMS.items()], job=svc.last_job(current))

    @bp.post('/<platform>/<operation>')
    def operation(platform, operation):
        platform_check(platform)
        current, svc = owner(True), get_service()
        payload = request.get_json(silent=True) or {}
        if not isinstance(payload, dict):
            raise AccountError('无效的请求数据')
        if operation == 'sync':
            svc.limit((current, 'sync'), 10)
            return jsonify(job=svc.start_job(current, platform, payload.get('ids'))), 202
        if operation not in ('start', 'poll', 'cancel', 'logout', 'playlists'):
            raise AccountError('不存在的账号操作', 404)
        svc.limit((current, operation), 90 if operation == 'poll' else 10)
        args = {}
        if operation == 'start':
            args['channel'] = payload.get('channel', 'qqmusic')
        elif operation in ('poll', 'cancel'):
            if not isinstance(payload.get('id'), str) or len(payload['id']) > 128:
                raise AccountError('无效的二维码会话')
            args['id'] = payload['id']
        result = svc.operation(current, platform, operation, **args)
        return jsonify(playlists=result) if operation == 'playlists' else jsonify(result)

    @bp.get('/job')
    def job_status():
        current, svc = owner(), get_service()
        return jsonify(job=svc.last_job(current))

    @bp.post('/job/cancel')
    def cancel_job():
        current, svc = owner(True), get_service()
        with svc.lock:
            if current in svc.active:
                svc.active[current]['_cancel'].set()
        return jsonify(success=True)

    @bp.get('/job/result')
    def job_result():
        current, svc = owner(), get_service()
        job = svc.last_job(current)
        return jsonify(job=job, playlists=[svc.store.get(current, 'snapshot:' + key) for key in (job or {}).get('keys', [])])

    return bp
