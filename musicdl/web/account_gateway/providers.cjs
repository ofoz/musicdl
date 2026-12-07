'use strict';
const path = require('node:path');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');

class PublicError extends Error {
  constructor(message, status = 502) { super(message); this.status = status; }
}
const requireLogin = () => { throw new PublicError('平台登录已失效，请重新扫码连接', 401); };
const incomplete = () => { throw new PublicError('平台返回的数据不完整，本次未覆盖旧歌单，请稍后重试'); };
const qqFailureDetail = failure => {
  const { upstreamCode, upstreamGlobalCode, upstreamHttpStatus, failureReason } = failure;
  const details = [];
  if (Number.isSafeInteger(upstreamCode) && upstreamCode !== 0) details.push('业务码 ' + upstreamCode);
  if (Number.isSafeInteger(upstreamGlobalCode) && upstreamGlobalCode !== 0) details.push('网关码 ' + upstreamGlobalCode);
  if (Number.isInteger(upstreamHttpStatus) && upstreamHttpStatus >= 400 && upstreamHttpStatus <= 599) details.push('HTTP ' + upstreamHttpStatus);
  if (details.length) return details.join(' / ');
  switch (failureReason) {
    case 'network-timeout': return '连接超时';
    case 'dns-error': return '域名解析失败';
    case 'connection-reset':
    case 'connection-refused':
    case 'network-error': return '网络连接异常';
    case 'upstream-rejected': return '平台拒绝';
    default: return '原因未知';
  }
};
const qqLoginFailureMessage = (failure, channel) => {
  const byHint = {
    'login.device-limit': 'QQ 音乐登录设备数已达上限，请在 QQ 音乐 App 中移除旧设备后重试。',
    'login.wrong-scan-app': channel === 'qqmusic'
      ? 'QQ 音乐未接受本次登录凭据，可改用手机 QQ 或微信扫码。'
      : '请选择与扫码 App 对应的登录方式后重试。',
    'login.rate-limited': 'QQ 音乐登录过于频繁，请稍后再试。',
    'login.account-restricted': 'QQ 音乐账号当前受限，请在 QQ 音乐 App 中检查账号状态。',
    'login.account-banned': 'QQ 音乐账号当前无法登录，请在 QQ 音乐 App 中检查账号状态。',
    'login.account-binding': 'QQ 音乐账号绑定状态异常，请在 QQ 音乐 App 中检查账号设置。',
    'login.rejected': 'QQ 音乐拒绝了本次登录，请重新扫码确认。',
  };
  const byStage = {
    'credential-exchange': 'QQ 音乐已确认授权，但服务器换取登录凭据失败，请重新扫码。',
    'credential-validation': 'QQ 音乐已确认授权，但服务器校验账号失败，请重新扫码。',
    'session-issue': 'QQ 音乐已确认授权，但服务器保存登录状态失败，请重新扫码。',
    'qr-event': 'QQ 音乐没有完成二维码确认，请在 App 中确认后重试。',
    'mqtt-listener': 'QQ 登录状态连接中断，请重新发起登录。',
    'qr-poll': '暂时无法读取 QQ 登录状态，请重新发起登录。',
  };
  const hintKey = failure.failureHint?.key;
  const exchange = failure.primaryFailure;
  if (failure.failureStage === 'credential-validation' && exchange?.failureStage === 'credential-exchange') {
    const hint = Object.hasOwn(byHint, hintKey) ? byHint[hintKey]
      : channel === 'qqmusic'
        ? 'QQ 音乐已确认授权，但服务器未能取得可用的登录凭据。可改用手机 QQ 或微信扫码。'
        : 'QQ 音乐已确认授权，但服务器未能取得可用的登录凭据。';
    // 只展示可归类的原因和数字错误码，避免把上游原始报文或账号凭据发给客户端。
    return hint + '（换取凭据：' + qqFailureDetail(exchange) + '，校验账号：' + qqFailureDetail(failure) + '）';
  }
  if (Object.hasOwn(byHint, hintKey)) return byHint[hintKey];
  if (Object.hasOwn(byStage, failure.failureStage)) return byStage[failure.failureStage];
  return 'QQ 音乐未能完成授权校验，请重新发起登录。';
};
const number = value => Number.isFinite(Number(value)) ? Number(value) : 0;
const countOf = value => {
  if (value === null || value === undefined || value === '') return null;
  if (!['number', 'string'].includes(typeof value) || !Number.isSafeInteger(Number(value)) || Number(value) < 0) incomplete();
  return Number(value);
};
const neteaseId = value => {
  if (!['number', 'string'].includes(typeof value) || !/^[1-9]\d*$/.test(String(value))) incomplete();
  return String(value);
};
const duration = seconds => `${Math.floor(seconds / 60).toString().padStart(2, '0')}:${Math.floor(seconds % 60).toString().padStart(2, '0')}`;
const moreOf = page => page.hasmore === true || Number(page.hasmore) === 1;
const idOf = p => String(p.tid || p.dissid || p.disstid || p.id || p.dirId || p.dirid || '');
function track(song, platform, fallbackId) {
  const ne = platform === 'netease', album = song.al || song.album || {};
  const id = String(ne ? song.id || fallbackId || '' : song.mid || song.songmid || song.id || song.songid || '');
  if (!id) incomplete();
  return {
    identifier: id, source: ne ? 'NeteaseMusicClient' : 'QQMusicClient',
    source_label: ne ? '网易云音乐' : 'QQ 音乐',
    song_name: String(song.name || song.title || song.songname || `曲目 ${id}（信息暂不可用）`),
    singers: (song.ar || song.artists || song.singer || []).map(s => s.name).filter(Boolean).join(' / ') || '未知歌手',
    album: String(album.name || album.title || song.albumname || ''),
    duration: duration(ne ? number(song.dt) / 1000 : number(song.interval)),
    cover_url: String(album.picUrl || (album.mid ? `https://y.gtimg.cn/music/photo_new/T002R300x300M000${album.mid}.jpg` : '')),
    metadata_unavailable: !song.name && !song.title && !song.songname,
  };
}

class Netease {
  constructor(state, save, api) {
    this.state = state; this.save = save;
    if (api) this.api = api;
    else {
      // 只装配所需只读模块，避开包根入口的 dotenv 和 HTTP 服务装配。
      const root = path.dirname(require.resolve('@neteasecloudmusicapienhanced/api/package.json'));
      try { fs.writeFileSync(path.join(os.tmpdir(), 'anonymous_token'), '', { flag: 'wx', mode: 0o600 }); }
      catch (error) { if (error.code !== 'EEXIST') throw error; }
      const request = require(path.join(root, 'util/request.js'));
      this.api = Object.fromEntries(['login_qr_key', 'login_qr_create', 'login_qr_check', 'login_status', 'user_playlist', 'playlist_detail', 'song_detail'].map(name => {
        const module = require(path.join(root, 'module', `${name}.js`));
        return [name, args => module(args, request)];
      }));
      // 4.41.1 的扫码检查 catch 引用了块外 result，网络失败会变成 ReferenceError。
      // 直接调用同一请求层，保留真实错误供上层重试；不修改 node_modules。
      const option = require(path.join(root, 'util/option.js'));
      this.api.login_qr_check = args => request('/api/login/qrcode/client/login', { key: args.key, type: 3 }, option(args));
    }
    state.device ||= { deviceId: crypto.randomBytes(16).toString('hex'), NMTID: crypto.randomBytes(16).toString('hex'), os: 'pc' };
    state.device._ntes_nuid ||= crypto.randomBytes(16).toString('hex');
    state.device._ntes_nnid ||= `${state.device._ntes_nuid},${Date.now()}`;
    state.device.WNMCID ||= `${crypto.randomBytes(4).toString('hex')}.${Date.now()}.01.0`;
    this.pending = null; this.generation = 0; this.catalog = new Map(); this.details = new Map();
    this.save();
  }
  async call(name, args = {}, cookie = this.state.cookie || {}) {
    try {
      const r = await this.api[name]({ ...args, cookie: { ...this.state.device, ...cookie }, timeout: 20000, timestamp: Date.now() });
      const body = r.body;
      if ([301, 302].includes(body?.code)) requireLogin();
      if (name === 'login_qr_check' && ![800, 801, 802, 803].includes(body?.code)) throw new PublicError('网易云扫码状态暂不可用，请稍后重试');
      if (!body || (body.code !== undefined && body.code !== 200 && !name.startsWith('login_qr_'))) throw new PublicError('网易云接口暂时不可用，请稍后重试');
      return { ...r, body };
    } catch (e) {
      if (e instanceof PublicError) throw e;
      if ([301, 302].includes(e?.body?.code)) requireLogin();
      throw new PublicError('网易云请求失败，请检查网络或稍后重试');
    }
  }
  async start() {
    await this.cancel();
    const generation = this.generation;
    const key = (await this.call('login_qr_key', {}, {})).body.data?.unikey;
    if (!key) incomplete();
    const image = (await this.call('login_qr_create', { key, qrimg: true }, {})).body.data?.qrimg;
    if (generation !== this.generation) throw new PublicError('扫码请求已取消，请重新连接', 409);
    this.pending = { id: crypto.randomUUID(), key, expires: Date.now() + 180000 };
    return { id: this.pending.id, image, expires_at: this.pending.expires, hint: '请使用网易云音乐 App 扫码并确认' };
  }
  async poll(id) {
    const p = this.pending;
    if (!p || p.id !== id || p.expires < Date.now()) return { status: 'expired' };
    if (p.cookie) return this.finish(p);
    const result = await this.call('login_qr_check', { key: p.key }, {});
    const code = result.body.code;
    if (code === 803) {
      const cookies = {};
      for (const item of (Array.isArray(result.cookie) ? result.cookie : [result.body.cookie || result.cookie || ''])) {
        for (const part of item.split(';')) {
          const i = part.indexOf('=');
          if (i > 0 && !['path','domain','expires','max-age','samesite'].includes(part.slice(0, i).trim().toLowerCase())) cookies[part.slice(0, i).trim()] = part.slice(i + 1).trim();
        }
      }
      if (!cookies.MUSIC_U) throw new PublicError('网易云未返回登录凭据，请重新扫码');
      // 成功当次保留凭据，校验失败时下次只重试校验，避免再次消费二维码。
      p.cookie = cookies;
    } else if (!p.cookie) return { status: code === 802 ? 'scanned' : code === 801 ? 'waiting' : 'expired' };
    return this.finish(p);
  }
  async finish(p) {
    const profile = (await this.call('login_status', {}, p.cookie)).body.data?.profile;
    if (this.pending !== p) return { status: 'expired' };
    if (!profile?.userId) requireLogin();
    this.state.cookie = p.cookie;
    this.state.profile = { id: String(profile.userId), name: String(profile.nickname || '网易云用户') };
    this.catalog.clear(); this.details.clear(); this.pending = null; this.save();
    return { status: 'connected', profile: this.state.profile };
  }
  async status() { return { profile: this.state.profile || null }; }
  async cancel(id) {
    if (!id || this.pending?.id === id) { this.pending = null; this.generation++; }
  }
  async logout() { await this.cancel(); delete this.state.cookie; delete this.state.profile; this.catalog.clear(); this.details.clear(); this.save(); }
  async playlists() {
    if (!this.state.profile) requireLogin();
    const list = [], seen = new Set();
    for (let pageNumber = 0, offset = 0; pageNumber < 1000; pageNumber++) {
      const page = (await this.call('user_playlist', { uid: this.state.profile.id, limit: 100, offset })).body;
      if (!Array.isArray(page.playlist) || ![true, false, 0, 1, '0', '1'].includes(page.more)) incomplete();
      let fresh = 0;
      for (const p of page.playlist) {
        const id = neteaseId(p?.id);
        if (seen.has(id)) continue;
        fresh++; seen.add(id);
        list.push({ id, name: String(p.name || '未命名歌单'), kind: p.specialType === 5 ? 'liked' : p.subscribed ? 'collected' : 'owned', count: countOf(p.trackCount), cover_url: String(p.coverImgUrl || '') });
      }
      if (!Number(page.more)) {
        this.catalog = new Map(list.map(p => [p.id, p])); this.details.clear(); return list;
      }
      if (!fresh) incomplete();
      offset += page.playlist.length;
    }
    incomplete();
  }
  async tracks(id, offset) {
    if (!this.catalog.has(id)) throw new PublicError('歌单目录已变化，请重新读取目录', 409);
    if (offset === 0 || !this.details.has(id)) {
      const p = (await this.call('playlist_detail', { id })).body.playlist;
      if (!Array.isArray(p?.trackIds) || countOf(p.trackCount) !== p.trackIds.length) incomplete();
      this.details.set(id, p.trackIds.map(t => neteaseId(t?.id)));
    }
    const ids = this.details.get(id), slice = ids.slice(offset, offset + 500);
    const songs = slice.length ? (await this.call('song_detail', { ids: slice.join(',') })).body.songs : [];
    if (!Array.isArray(songs)) incomplete();
    const byId = new Map(songs.map(s => [String(s.id), s]));
    return { total: ids.length, tracks: slice.map(id => track(byId.get(id) || {}, 'netease', id)), next: offset + slice.length < ids.length ? offset + slice.length : null };
  }
}

class QQ {
  constructor(state, save, dependencies) {
    this.state = state; this.save = save; this.pending = null; this.generation = 0; this.catalog = new Map();
    if (dependencies) { Object.assign(this, dependencies); return; }
    // 不载入包根入口：根入口会启动 HTTP 服务并构造全局账号实例。
    const root = path.dirname(require.resolve('@yakult-green-tea/qq-music-api/package.json'));
    const internal = name => require(path.join(root, 'dist/src/services/auth', `${name}.js`));
    const { createQrLoginService, createMqttListen } = internal('qrLogin');
    const { createAuthHttpClient } = internal('httpClient');
    this.callMusicu = internal('musicuProtocol').callMusicu;
    this.musicId = internal('androidDevice').credentialMusicId;
    this.mapRejection = internal('authenticatedReads').withCredentialRejectionMapped;
    this.http = createAuthHttpClient();
    const ws = require(require.resolve('ws', { paths: [root] }));
    this.service = createQrLoginService({
      http: this.http, createSessionHttp: createAuthHttpClient,
      randomBytes: crypto.randomBytes, listen: createMqttListen(ws), playbackHintsEnabled: false,
      deviceRepository: { kind: 'soundflow', load: () => state.device || null, save: value => { state.device = value; save(); } },
      authSessionRepository: { kind: 'soundflow', load: () => state.sessions || [], save: value => { state.sessions = value; save(); } },
    });
  }
  async start(channel = 'qqmusic') {
    if (!['qqmusic', 'qq', 'wechat'].includes(channel)) throw new PublicError('不支持的 QQ 登录方式', 400);
    await this.cancel();
    const generation = this.generation;
    const key = await this.service.createSession(channel);
    if (generation !== this.generation) { this.service.cancelSession(key); throw new PublicError('扫码请求已取消，请重新连接', 409); }
    this.pending = { id: crypto.randomUUID(), key, channel, expires: Date.now() + 180000 };
    const pending = this.pending, image = await this.service.createQr(key);
    if (this.pending !== pending) { this.service.cancelSession(key); throw new PublicError('扫码请求已取消，请重新连接', 409); }
    // 仅 qqmusic 通道使用 QQ 音乐官方确认页；不能混用 QQ/微信的二维码标识。
    const qrId = channel === 'qqmusic' && this.service.qrSessionStore?.get(key)?.qrcodeId;
    const appAuthorizeUrl = typeof qrId === 'string' && qrId.length > 0 && qrId.length <= 1024
      ? `https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=${encodeURIComponent(qrId)}` : null;
    return { id: pending.id, image, expires_at: pending.expires, app_authorize_url: appAuthorizeUrl, hint: channel === 'wechat' ? '请使用微信扫码并确认' : channel === 'qq' ? '请使用 QQ 扫码并确认' : '请使用 QQ 音乐 App 扫码并确认' };
  }
  async poll(id) {
    const p = this.pending;
    if (!p || p.id !== id || p.expires < Date.now()) return { status: 'expired' };
    const r = await this.service.checkQr(p.key);
    const session = this.service.qrSessionStore?.get(p.key);
    // MQTT 授权可能异步完成；只有已确认的服务端会话可以补齐轮询结果。
    const token = /qqmusic_session=([^;]+)/.exec(r.cookie || '')?.[1]
      || (session?.state === 'confirmed' && typeof session.authToken === 'string' ? session.authToken : null);
    if (!token) {
      if (session?.state === 'failed') {
        const failure = r.failureStage === session.failureStage && r.failureStage ? r : session;
        return { status: 'failed', message: qqLoginFailureMessage(failure, p.channel) };
      }
      if (r.code === 802 || session?.state === 'scanned' || session?.state === 'exchanging') return { status: 'scanned' };
      if (r.code === 801 || session?.state === 'waiting') return { status: 'waiting' };
      if (session?.state === 'expired') {
        const message = session.failureReason === 'user-canceled'
          ? 'QQ 登录尚未确认，请在 QQ 音乐中完成确认后重试。'
          : session.failureReason === 'qr-timeout' ? 'QQ 登录确认超时，请重新扫码。' : undefined;
        return { status: 'expired', ...(message ? { message } : {}) };
      }
      if (session && ['created', 'creating'].includes(session.state)) return { status: 'waiting' };
      if (r.code === 800 && r.failureStage) return { status: 'failed', message: qqLoginFailureMessage(r, p.channel) };
      return { status: 'expired' };
    }
    const profile = await this.service.getLoginStatus(token);
    if (this.pending !== p) { await this.service.logout(token); return { status: 'expired' }; }
    const uid = profile?.str_musicid || profile?.musicid;
    if (!uid) requireLogin();
    if (this.state.token && this.state.token !== token) await this.service.logout(this.state.token);
    this.state.token = token;
    this.state.profile = { id: String(uid), name: String(profile.info?.nick || profile.nickname || profile.nick || 'QQ 音乐用户') };
    this.pending = null; this.catalog.clear(); this.save();
    return { status: 'connected', profile: this.state.profile };
  }
  async status() { return { profile: this.state.profile || null }; }
  async cancel(id) {
    if (id && this.pending?.id !== id) return;
    const token = this.pending && this.service.qrSessionStore?.get(this.pending.key)?.authToken;
    if (this.pending) this.service.cancelSession(this.pending.key);
    this.pending = null; this.generation++;
    if (token && token !== this.state.token) await this.service.logout(token);
  }
  async logout() {
    await this.cancel(); await this.service.logout(this.state.token);
    delete this.state.token; delete this.state.profile; this.state.sessions = [];
    this.catalog.clear(); this.save();
  }
  async rpc(module, method, params) {
    const auth = await this.service.resolveSession(this.state.token);
    if (!auth) requireLogin();
    const read = () => this.callMusicu(this.http, auth.device, 'soundflow-read', module, method, params, auth.credential);
    return this.mapRejection ? this.mapRejection(read) : read();
  }
  async playlists() {
    const auth = await this.service.resolveSession(this.state.token);
    if (!auth) requireLogin();
    if (!auth.credential.encryptUin) incomplete();
    const data = await this.rpc('music.musicasset.PlaylistBaseRead', 'GetPlaylistByUin', { uin: this.musicId(auth.credential) });
    if (!Array.isArray(data.v_playlist)) incomplete();
    const list = data.v_playlist.map(p => this.playlist(p, Number(p.dirId ?? p.dirid) === 201 ? 'liked' : 'owned'));
    if (!list.some(p => p.kind === 'liked')) list.unshift({ id: 'dir:201', dirId: 201, name: '我喜欢', kind: 'liked', count: null, cover_url: '' });
    const seen = new Set();
    for (let offset = 0; offset < 100000;) {
      const page = await this.rpc('music.musicasset.PlaylistFavRead', 'CgiGetPlaylistFavInfo', { uin: auth.credential.encryptUin, offset, size: 100 });
      if (!Array.isArray(page.v_list)) incomplete();
      let fresh = 0;
      for (const p of page.v_list) {
        const item = this.playlist(p, 'collected');
        if (seen.has(item.id)) continue;
        fresh++; seen.add(item.id); list.push(item);
      }
      if (!moreOf(page)) {
        if (number(page.total) > offset + page.v_list.length) incomplete();
        this.catalog = new Map(list.map(p => [p.id, p])); return [...this.catalog.values()];
      }
      if (!fresh) incomplete();
      offset += page.v_list.length;
    }
    incomplete();
  }
  playlist(p, kind) {
    const id = idOf(p);
    if (!id) incomplete();
    return { id, dirId: number(p.dirId ?? p.dirid), name: String(p.dirName || p.dissname || p.name || p.title || '未命名歌单'), kind, count: number(p.songNum ?? p.songnum ?? p.song_cnt), cover_url: String(p.bigpicUrl || p.picUrl || p.logo || p.albumPicUrl || '') };
  }
  async tracks(id, offset) {
    const p = this.catalog.get(id);
    if (!p) throw new PublicError('歌单目录已变化，请重新读取目录', 409);
    let data;
    if (p.kind !== 'collected') data = await this.service.getOwnedPlaylistSongs(this.state.token, { disstid: id.startsWith('dir:') ? 0 : id, dirid: p.dirId, offset, limit: 100 });
    else data = await this.rpc('music.srfDissInfo.aiDissInfo', 'uniform_get_Dissinfo', { disstid: number(id), userinfo: 1, tag: 1, orderlist: 1, song_begin: offset, song_num: 100, onlysonglist: 0, enc_host_uin: '' });
    if (!data) requireLogin();
    if (!Array.isArray(data.songlist) || !Number.isFinite(Number(data.total_song_num))) incomplete();
    const total = number(data.total_song_num), songs = data.songlist;
    if (offset + songs.length < total && !songs.length) incomplete();
    return { total, tracks: songs.map(s => track(s, 'qq')), next: offset + songs.length < total ? offset + songs.length : null };
  }
}
module.exports = { Netease, QQ, PublicError, track, incomplete, countOf };
