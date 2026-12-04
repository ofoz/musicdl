'use strict';
const crypto = require('node:crypto');
const path = require('node:path');
const { PublicError, incomplete, countOf } = require('./providers.cjs');
const { qishuiQrAuthorize } = require('./qr-handoff.cjs');

const loginRequired = () => { throw new PublicError('平台登录已失效，请重新扫码连接', 401); };
const qishuiCount = playlist => {
  const resources = playlist?.resource_cnt;
  const value = resources && typeof resources === 'object'
    ? resources.track_cnt ?? resources.media_count
    : resources;
  return countOf(playlist?.base_info?.resource_cnt ?? playlist?.base_info?.resource_count ?? value ?? playlist?.stats?.count);
};
const seconds = value => {
  const n = Math.max(0, Math.floor(Number(value) || 0));
  return `${String(Math.floor(n / 60)).padStart(2, '0')}:${String(n % 60).padStart(2, '0')}`;
};
const coverOf = value => {
  if (typeof value === 'string') return value.replaceAll('{size}', '400');
  if (!value || typeof value !== 'object') return '';
  if (typeof value.url === 'string') return value.url;
  const base = Array.isArray(value.urls) ? value.urls[0] : '';
  return base && value.uri ? `${base}${value.uri}${value.template_prefix ? `~${value.template_prefix}-${value.template || 'resize:400:400.image'}` : ''}` : '';
};
function kugouTrack(song) {
  const id = String(song.hash || song.FileHash || '');
  if (!id) incomplete();
  const full = String(song.name || song.FileName || song.filename || ''), split = full.indexOf(' - ');
  const title = song.songname || song.SongName || (split > 0 ? full.slice(split + 3) : full);
  return { identifier: id, source: 'KugouMusicClient', source_label: '酷狗音乐',
    song_name: String(title || `曲目 ${id}（信息暂不可用）`),
    singers: (song.singerinfo || song.Singers || []).map(s => s.name).filter(Boolean).join(' / ') || song.SingerName || (split > 0 ? full.slice(0, split) : '未知歌手'),
    album: String(song.albuminfo?.name || song.AlbumName || song.album_name || ''),
    duration: seconds(song.Duration ?? song.duration ?? Number(song.timelen ?? song.timelength ?? 0) / 1000),
    cover_url: coverOf(song.cover || song.trans_param?.union_cover || ''), metadata_unavailable: !title };
}
function qishuiTrack(raw) {
  const song = raw?.track_entity || raw?.entity?.media?.track_entity || raw?.entity?.track || raw?.track || raw;
  const base = song?.base_info || {}, rel = song?.related_info || {};
  const id = String(base.id || song?.id || '');
  if (!id) incomplete();
  return { identifier: id, source: 'SodaMusicClient', source_label: '汽水音乐',
    song_name: String(base.name || `曲目 ${id}（信息暂不可用）`),
    singers: (rel.artist_links || []).map(a => a.name).filter(Boolean).join(' / ') || '未知歌手',
    album: String(rel.album_link?.name || ''), duration: seconds(Number(base.duration_ms || 0) / 1000),
    cover_url: coverOf(song.display_info?.cover_url), metadata_unavailable: !base.name };
}

class Kugou {
  constructor(state, save, dependencies) {
    this.state = state; this.save = save; this.pending = null; this.generation = 0; this.catalog = new Map(); this.positions = new Map();
    if (dependencies) this.api = dependencies.api;
    else {
      // 固定标准版，只加载只读模块，不加载 HTTP 服务或切换进程级平台变量。
      const root = path.dirname(require.resolve('kugoumusicapi/package.json'));
      const { createRequest } = require(path.join(root, 'util/request.js'));
      // 上游 axios 未设超时；使用同包 axios 的统一超时限制，避免管道请求悬挂。
      const axios = require(require.resolve('axios', { paths: [root] }));
      axios.defaults.timeout = 20000;
      this.api = Object.fromEntries(['login_qr_key', 'login_qr_create', 'login_qr_check', 'user_detail', 'user_playlist', 'playlist_track_all_new'].map(name => {
        const run = require(path.join(root, 'module', `${name}.js`));
        return [name, args => run(args, createRequest)];
      }));
    }
    state.device ||= { KUGOU_API_GUID: crypto.randomUUID().replaceAll('-', ''), KUGOU_API_MID: BigInt(`0x${crypto.randomBytes(16).toString('hex')}`).toString(), KUGOU_API_DEV: crypto.randomBytes(5).toString('hex').toUpperCase(), KUGOU_API_MAC: '02:00:00:00:00:00', KUGOU_API_WEBGL: crypto.randomBytes(16).toString('hex') };
    this.save();
  }
  async call(name, args = {}, credential = this.state.credential || {}) {
    try {
      const response = await this.api[name]({ ...args, cookie: { ...this.state.device, ...credential } });
      if (!response?.body || response.status >= 400 || Number(response.body.status) === 0 || Number(response.body.error_code || response.body.errcode || 0)) incomplete();
      return response;
    } catch (error) {
      if (error instanceof PublicError) throw error;
      throw new PublicError('酷狗请求失败，请稍后重试；如官方 App 提示验证，请先完成验证');
    }
  }
  async start() {
    await this.cancel();
    const generation = this.generation;
    const data = (await this.call('login_qr_key', {}, {})).body.data;
    const key = data?.qrcode || data?.key;
    if (typeof key !== 'string' || !key || key.length > 1024) incomplete();
    const image = (await this.call('login_qr_create', { key, qrimg: true }, {})).body.data?.base64;
    if (!image) incomplete();
    if (generation !== this.generation) throw new PublicError('扫码请求已取消，请重新连接', 409);
    this.pending = { id: crypto.randomUUID(), key, expires: Date.now() + 180000 };
    const appAuthorizeUrl = `https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=${encodeURIComponent(key)}`;
    return { id: this.pending.id, image, expires_at: this.pending.expires, app_authorize_url: appAuthorizeUrl, hint: '请使用酷狗音乐 App（标准版）扫码并确认' };
  }
  async poll(id) {
    const pending = this.pending;
    if (!pending || pending.id !== id || pending.expires < Date.now()) return { status: 'expired' };
    if (!pending.credential) {
      const data = (await this.call('login_qr_check', { key: pending.key }, {})).body.data;
      if (!data || ![0, 1, 2, 4].includes(Number(data.status))) incomplete();
      if (Number(data.status) !== 4) return { status: Number(data.status) === 1 ? 'waiting' : Number(data.status) === 2 ? 'scanned' : 'expired' };
      if (!data.token || !data.userid) incomplete();
      pending.credential = { token: String(data.token), userid: String(data.userid) };
    }
    const info = (await this.call('user_detail', {}, pending.credential)).body.data;
    if (this.pending !== pending) return { status: 'expired' };
    if (!info || String(info.userid || info.user_id || '') !== pending.credential.userid) loginRequired();
    this.state.credential = pending.credential;
    this.state.profile = { id: pending.credential.userid, name: String(info.nickname || info.username || '酷狗用户') };
    this.pending = null; this.catalog.clear(); this.positions.clear(); this.save();
    return { status: 'connected', profile: this.state.profile };
  }
  async cancel(id) { if (!id || this.pending?.id === id) { this.pending = null; this.generation++; } }
  async status() { return { profile: this.state.profile || null }; }
  async logout() { await this.cancel(); delete this.state.credential; delete this.state.profile; this.catalog.clear(); this.positions.clear(); this.save(); }
  async playlists() {
    if (!this.state.credential || !this.state.profile) loginRequired();
    const list = [], seen = new Set(), pages = new Set();
    let consumed = 0, expected = null;
    for (let page = 1; page <= 1000; page++) {
      const data = (await this.call('user_playlist', { page, pagesize: 100 })).body.data;
      if (!Array.isArray(data?.info)) incomplete();
      const total = countOf(data.total);
      if (total === null || (expected !== null && expected !== total)) incomplete();
      expected = total;
      const fingerprint = JSON.stringify(data.info.map(p => [p.listid, p.global_collection_id, p.musiclib_id]));
      if (data.info.length && pages.has(fingerprint)) incomplete();
      pages.add(fingerprint); consumed += data.info.length;
      for (const p of data.info) {
        const musiclibId = p.musiclib_id ?? p.musicLibId;
        if (Number(p.source) === 2 || (musiclibId && String(musiclibId) !== '0')) continue;
        const listId = String(p.listid ?? p.list_id ?? ''), globalId = String(p.global_collection_id || '');
        const id = listId || globalId;
        if (!id) incomplete();
        if (seen.has(id)) continue;
        seen.add(id);
        const liked = /_2_0$/.test(globalId) || (!globalId && listId === '2' && Number(p.source || 0) === 0);
        const kind = liked ? 'liked' : Number(p.source || 0) === 1 || (p.list_create_userid && String(p.list_create_userid) !== this.state.profile.id) ? 'collected' : 'owned';
        list.push({ id, listId, globalId, name: String(p.listname || p.name || p.specialname || (liked ? '我喜欢' : '未命名歌单')), kind,
          count: countOf(p.songcount ?? p.song_count ?? p.count ?? p.total), cover_url: coverOf(p.img_url || p.imgurl || p.pic || p.cover) });
      }
      if (consumed > expected) incomplete();
      if (consumed === expected) {
        this.catalog = new Map(list.map(p => [p.id, p])); this.positions.clear(); return list;
      }
      // 返回条数可能少于请求的 pagesize；以平台总数决定结束，空页仍视为截断。
      if (!data.info.length) incomplete();
    }
    incomplete();
  }
  async tracks(id, offset) {
    const playlist = this.catalog.get(id);
    if (!playlist) throw new PublicError('歌单目录已变化，请重新读取目录', 409);
    if (!playlist.listId) incomplete();
    if (offset === 0) this.positions.set(id, { offset: 0, page: 1, total: null });
    const position = this.positions.get(id);
    if (!position || position.offset !== offset) throw new PublicError('歌单分页上下文已变化，请重新同步', 409);
    // 账号云端 listid 能读取私密及收藏副本，不能退回匿名公开歌单接口。
    const data = (await this.call('playlist_track_all_new', { listid: playlist.listId, page: position.page, pagesize: 100 })).body.data;
    const rows = data?.info ?? data?.songs ?? data?.list;
    const total = countOf(data?.count ?? data?.total) ?? position.total ?? playlist.count;
    if (!Array.isArray(rows) || total == null || (position.total !== null && position.total !== total)) incomplete();
    const nextOffset = offset + rows.length;
    if (nextOffset > total || (nextOffset < total && !rows.length)) incomplete();
    const tracks = rows.map(kugouTrack), next = nextOffset < total ? nextOffset : null;
    // 页码与实际已读条数分别记录，不能用 offset / 100 推算短页的下一页。
    if (next !== null) { position.offset = next; position.page++; position.total = total; }
    else this.positions.delete(id);
    return { total, tracks, next };
  }
}

class Qishui {
  constructor(state, save, dependencies) {
    this.state = state; this.save = save; this.pending = null; this.generation = 0; this.catalog = new Map(); this.positions = new Map();
    let revision = 0;
    const lib = dependencies?.lib || require('qishui-music-api');
    state.deviceId ||= lib.createQishuiDeviceId();
    this.sessions = { deviceId: state.deviceId, get revision() { return revision; }, get: () => state.session || null,
      set: value => { state.session = value; revision++; save(); },
      clear: () => { delete state.session; delete state.profile; revision++; save(); } };
    if (dependencies) { this.client = dependencies.client; this.auth = dependencies.auth(this.sessions); }
    else {
      // 直接调用固定版本的只读客户端，避免 user_playlists 本地切片反复读取整份目录。
      const root = path.dirname(require.resolve('qishui-music-api'));
      this.client = require(path.join(root, 'src/client.cjs')).createClient({ sessions: this.sessions, log: () => {}, warn: () => {} });
      this.auth = require(path.join(root, 'src/auth.cjs')).createAuth(this.client, { log: () => {} });
    }
    this.save();
  }
  async call(run) {
    try { return await run(); }
    catch (error) {
      if (error instanceof PublicError) throw error;
      if (error.code === 'auth-required') loginRequired();
      throw new PublicError('汽水请求失败，请稍后重试；扫码后请在抖音中确认授权');
    }
  }
  async start() {
    await this.cancel();
    const generation = this.generation;
    const { key } = await this.call(() => this.auth.start());
    if (generation !== this.generation) { this.auth.cancel(key); throw new PublicError('扫码请求已取消，请重新连接', 409); }
    this.pending = { id: crypto.randomUUID(), key, expires: Date.now() + 300000 };
    const { imageUrl: image } = this.auth.qr(key);
    return { id: this.pending.id, image, expires_at: this.pending.expires, app_authorize_url: qishuiQrAuthorize(image), hint: '请使用抖音 App 扫码，为汽水音乐账号确认授权' };
  }
  async poll(id) {
    const pending = this.pending;
    if (!pending || pending.id !== id || pending.expires < Date.now()) return { status: 'expired' };
    const result = await this.call(() => this.auth.check(pending.key));
    if (this.pending !== pending) return { status: 'expired' };
    if (result.state !== 'confirmed') return { status: ['waiting', 'scanned'].includes(result.state) ? result.state : 'expired' };
    const session = this.sessions.get();
    if (!session?.userId || !session.user) loginRequired();
    this.state.profile = { id: String(session.userId), name: String(session.user.nickname || '汽水用户') };
    this.pending = null; this.catalog.clear(); this.positions.clear(); this.save();
    return { status: 'connected', profile: this.state.profile };
  }
  async cancel(id) {
    if (id && this.pending?.id !== id) return;
    if (this.pending) this.auth.cancel(this.pending.key);
    this.pending = null; this.generation++;
  }
  async status() { return { profile: this.state.profile || null }; }
  async logout() { await this.cancel(); this.auth.logout(); this.catalog.clear(); this.positions.clear(); this.save(); }
  async playlists() {
    if (!this.sessions.get()) loginRequired();
    // 校验/续期仅使用当前设备的会话，网络失败不删除旧快照。
    const user = await this.call(() => this.auth.status());
    if (!user || String(user.id) !== this.state.profile?.id) loginRequired();
    const list = new Map();
    for (const [url, field, kind] of [['/me/playlist/', 'playlists', 'owned'], ['/me/collection/mixed/', 'mixed_collections', 'collected']]) {
      let cursor = '', complete = false;
      const seen = new Set();
      for (let page = 0; page < 1000; page++) {
        seen.add(cursor);
        const data = await this.call(() => this.client.platform(url, { count: 100, cursor, item_types: ['playlist'] }, true));
        const rows = data[field] ?? (kind === 'owned' ? data.playlist_list : undefined);
        if (!Array.isArray(rows) || ![true, false, 0, 1].includes(data.has_more)) incomplete();
        for (const row of rows) {
          const p = row.playlist || row, base = p.base_info;
          if (!base?.id) incomplete();
          const id = String(base.id);
          if (list.has(id)) continue;
          list.set(id, { id, ownerId: String(base.owner_id || p.relation_info?.owner?.id || ''), type: Number(base.type) || 0,
            name: String(base.title || base.name || '未命名歌单'), kind: kind === 'owned' && Number(base.type) === 1 ? 'liked' : kind,
            count: qishuiCount(p), cover_url: coverOf(p.display_info?.url_cover || p.display_info?.cover_url) });
        }
        if (!data.has_more) { complete = true; break; }
        const next = String(data.next_cursor ?? '');
        if (!rows.length || !next || seen.has(next)) incomplete();
        cursor = next;
      }
      if (!complete) incomplete();
    }
    this.catalog = list; this.positions.clear(); return [...list.values()];
  }
  async tracks(id, offset) {
    const playlist = this.catalog.get(id);
    if (!playlist) throw new PublicError('歌单目录已变化，请重新读取目录', 409);
    if (offset === 0) this.positions.set(id, { offset: 0, cursor: '0', seen: new Set(['0']), reportedTotal: null });
    const position = this.positions.get(id);
    if (!position || position.offset !== offset) throw new PublicError('歌单分页上下文已失效，请重新同步', 409);
    if (!this.sessions.get() || !this.state.profile) loginRequired();
    // 该只读接口按车载 SDK 协议使用 client token，携带当前会话的 user_id。
    // ticket-guard 仅供账号目录等接口使用；在详情接口传票据会被平台拒绝。
    const data = await this.call(() => this.client.platform('/playlist/detail/', { playlist_id: id, owner_id: playlist.ownerId, type: playlist.type || null, count: 100, cursor: position.cursor }));
    const rows = data.media_entities ?? data.media_list;
    if (!Array.isArray(rows) || ![true, false, 0, 1].includes(data.has_more)) incomplete();
    const base = data.playlist?.base_info;
    if (base?.id && String(base.id) !== id) incomplete();
    const reportedTotal = qishuiCount(data.playlist);
    if (position.reportedTotal !== null && reportedTotal !== null && reportedTotal !== position.reportedTotal) incomplete();
    if (position.reportedTotal === null && reportedTotal !== null) position.reportedTotal = reportedTotal;
    const nextOffset = offset + rows.length;
    if (data.has_more) {
      const next = String(data.next_cursor ?? '');
      if (!rows.length || !next || position.seen.has(next)) incomplete();
      position.seen.add(next); position.cursor = next; position.offset = nextOffset;
    } else this.positions.delete(id);
    // 汽水歌单元数据计数会包含详情接口未返回的曲目。明确的末页游标才是本次可读取曲目的边界。
    return { total: data.has_more ? null : nextOffset,
      platform_total: data.has_more ? null : position.reportedTotal ?? playlist.count ?? null,
      tracks: rows.map(qishuiTrack), next: data.has_more ? nextOffset : null };
  }
}
module.exports = { Kugou, Qishui, kugouTrack, qishuiTrack };
