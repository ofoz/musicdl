"""安卓下载准备：只下发源站地址，不读取、转码或中转音频。"""
import ipaddress
import copy
from urllib.parse import urlsplit

from flask import Blueprint, jsonify, request


def create_direct_download_blueprint(config, registry, song_factory, resolve, normalize):
    bp = Blueprint('direct_download', __name__)

    @bp.after_request
    def no_cache(response):
        response.headers['Cache-Control'] = 'no-store'
        return response

    def disabled():
        return jsonify(error='本站已关闭下载，仅支持在线收听', code='download_disabled'), 403

    @bp.post('/api/download/prepare')
    def prepare():
        if not config.downloads_enabled():
            return disabled()
        data = request.get_json(silent=True)
        if not isinstance(data, dict):
            return jsonify(error='无效的曲目数据'), 400
        token = str(data.get('token') or '')[:256]
        entry = registry.get(token) if token else None
        if not entry:
            name = str(data.get('song_name') or '').strip()[:500]
            source = str(data.get('source') or 'QQMusicClient').strip()[:100]
            if not name:
                return jsonify(error='缺少歌曲名'), 400
            # 本地收藏、平台镜像和同步歌单只有元数据，也可以单独解析；不加载封面或歌词。
            song = song_factory(source=source, song_name=name,
                                singers=str(data.get('singers') or '')[:500],
                                album=str(data.get('album') or '')[:500])
            song.identifier = str(data.get('identifier') or '')[:256]
            entry = {'song_info': song, 'source': source}
        song = entry['song_info']
        if data.get('refresh') is True:
            # 重试失效 CDN 链接时绕过缓存，不修改正在播放曲目的注册状态。
            song = copy.copy(song)
            song.download_url = ''
            entry = dict(entry, song_info=song, refresh_direct_url=True)
        try:
            url = normalize(resolve(song, entry) or '')
            parsed = urlsplit(url)
            host = (parsed.hostname or '').lower()
            own_hosts = {request.host.split(':')[0].lower(), 'music.dbas.fun', 'localhost'}
            if parsed.scheme != 'https' or not host or host in own_hosts or parsed.username or parsed.password:
                raise ValueError('不是独立的 HTTPS 音源直链')
            try:
                address = ipaddress.ip_address(host)
            except ValueError:
                address = None
            if address is not None and not address.is_global:
                raise ValueError('不是公共音源直链')
            if parsed.path.startswith('/api/'):
                raise ValueError('不允许使用服务器转发地址')
        except Exception:
            return jsonify(error='这首歌暂时没有可下载的原始音源，请稍后重试', code='no_direct_url'), 503
        # 解析过程中可能关掉下载，必须在下发直链之前再次检查。
        if not config.downloads_enabled():
            return disabled()
        headers = {'User-Agent': 'Mozilla/5.0', 'Accept-Encoding': 'identity'}
        # 只提供公开 CDN 所需请求头，绝不向客户端暴露服务端 Cookie 或平台登录凭据。
        if host == 'kuwo.cn' or host.endswith('.kuwo.cn'):
            headers['Referer'] = 'http://www.kuwo.cn/'
        elif host.endswith('.music.126.net') or host == 'music.126.net' or host.endswith('.163.com'):
            headers['Referer'] = 'https://music.163.com/'
        elif host == 'qq.com' or host.endswith('.qq.com'):
            headers['Referer'] = 'https://y.qq.com/'
        # 只是提示；安卓还会在本机根据响应头及文件头识别真实容器，不转码、不改写音频。
        ext = parsed.path.rsplit('.', 1)[-1].lower()
        allowed = {'mp3', 'flac', 'm4a', 'aac', 'wav', 'ogg', 'opus', 'ape', 'webm', 'aiff'}
        if ext not in allowed:
            ext = str(getattr(song, 'ext', '') or '').lower().lstrip('.')
        if ext not in allowed:
            ext = ''
        return jsonify(url=url, headers=headers, ext=ext), {'Cache-Control': 'no-store'}

    return bp
