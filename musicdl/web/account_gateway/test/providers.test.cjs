const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
process.env.LOG_LEVEL = 'silent';
const { Netease, QQ } = require('../providers.cjs');
const { Vault } = require('../vault.cjs');

test('加密状态重启恢复、篡改检测与设备隔离', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'sf-vault-'));
  try {
    const vault = new Vault(dir), one = '1'.repeat(32), two = '2'.repeat(32);
    vault.save(one, 'qq', { token: 'PRIVATE', sessions: [] });
    assert.equal(new Vault(dir).load(one, 'qq').token, 'PRIVATE');
    assert.deepEqual(vault.load(two, 'qq'), {});
    assert.equal(fs.readFileSync(vault.file(one, 'qq')).includes(Buffer.from('PRIVATE')), false);
    fs.copyFileSync(vault.file(one, 'qq'), vault.file(two, 'qq'));
    assert.throws(() => vault.load(two, 'qq'));
    assert.throws(() => vault.file('../escape', 'qq'));
  } finally { fs.rmSync(dir, { recursive: true }); }
});

test('网易云一次性二维码凭据校验重试，不再消费扫码结果', async () => {
  let checks = 0, validations = 0;
  const state = {};
  const api = {
    login_qr_key: async () => ({ body: { data: { unikey: 'key' } } }),
    login_qr_create: async () => ({ body: { data: { qrimg: 'data:image/png;base64,abc' } } }),
    login_qr_check: async () => { checks++; return { body: { code: 803 }, cookie: ['MUSIC_U=PRIVATE; Path=/', '__csrf=csrf; Path=/'] }; },
    login_status: async () => { if (++validations === 1) throw Error('network'); return { body: { code: 200, data: { profile: { userId: 123, nickname: '甲' } } } }; },
  };
  const provider = new Netease(state, () => {}, api);
  const qr = await provider.start();
  await assert.rejects(provider.poll(qr.id));
  assert.equal((await provider.poll(qr.id)).status, 'connected');
  assert.equal(checks, 1);
  assert.equal(state.cookie.MUSIC_U, 'PRIVATE');
  assert.equal(JSON.stringify(await provider.status()).includes('PRIVATE'), false);
  await provider.logout();
  assert.equal(state.cookie, undefined);
});

test('网易云目录超过千张仍继续分页，曲目按 ID 排序且不丢失缺少信息的歌', async () => {
  const api = {
    user_playlist: async ({ offset, limit }) => ({ body: { code: 200, more: offset + limit < 1001, playlist: Array.from({ length: Math.min(limit, 1001 - offset) }, (_, i) => ({ id: offset + i + 1, name: '歌单', trackCount: 1001, subscribed: (offset + i) % 2 === 0 })) } }),
    playlist_detail: async () => ({ body: { code: 200, playlist: { trackCount: 1001, trackIds: Array.from({ length: 1001 }, (_, i) => ({ id: i + 1 })) } } }),
    song_detail: async ({ ids }) => ({ body: { code: 200, songs: ids.split(',').filter(id => id !== '4').reverse().map(id => ({ id, name: `歌${id}`, ar: [] })) } }),
  };
  const provider = new Netease({ profile: { id: '1' } }, () => {}, api);
  assert.equal((await provider.playlists()).length, 1001);
  let offset = 0, all = [];
  do { const page = await provider.tracks('1', offset); all.push(...page.tracks); offset = page.next; } while (offset !== null);
  assert.equal(all.length, 1001);
  assert.equal(all[3].identifier, '4');
  assert.equal(all[3].metadata_unavailable, true);
  assert.equal(all[1000].identifier, '1001');
});

test('网易云目录区分未知数量与零首，异常字段不能替换旧目录', async () => {
  let response = { more: false, playlist: [
    { id: 1, name: '未知数量' }, { id: 2, trackCount: 0, specialType: 5 },
    { id: 3, trackCount: '12', subscribed: true },
  ] };
  const provider = new Netease({ profile: { id: '42' } }, () => {}, {
    user_playlist: async () => ({ body: { code: 200, ...response } }),
  });
  const catalog = await provider.playlists();
  assert.deepEqual(catalog.map(p => p.count), [null, 0, 12]);
  assert.deepEqual(catalog.map(p => p.kind), ['owned', 'liked', 'collected']);
  for (const trackCount of [{ track_cnt: 12 }, false, -1, 1.5, '未知']) {
    response = { more: false, playlist: [{ id: 4, trackCount }] };
    await assert.rejects(provider.playlists(), /不完整/);
    assert.deepEqual([...provider.catalog.values()], catalog);
  }
  for (const more of [undefined, 'false', {}]) {
    response = { more, playlist: [] };
    await assert.rejects(provider.playlists(), /不完整/);
    assert.deepEqual([...provider.catalog.values()], catalog);
  }
});

test('网易云详情缺失数量、非法 ID 和截断均不能伪装成空歌单', async () => {
  let playlist;
  const provider = new Netease({ profile: { id: '42' } }, () => {}, {
    playlist_detail: async () => ({ body: { code: 200, playlist } }),
    song_detail: async () => ({ body: { code: 200, songs: [] } }),
  });
  provider.catalog.set('1', { id: '1' });
  for (const bad of [
    { trackIds: [] }, { trackCount: { track_cnt: 0 }, trackIds: [] },
    { trackCount: false, trackIds: [] }, { trackCount: 2, trackIds: [{ id: 1 }] },
    { trackCount: 1, trackIds: [{}] }, { trackCount: 1, trackIds: [{ id: null }] },
  ]) {
    playlist = bad;
    await assert.rejects(provider.tracks('1', 0), /不完整/);
  }
  playlist = { trackCount: '0', trackIds: [] };
  assert.deepEqual(await provider.tracks('1', 0), { total: 0, tracks: [], next: null });
  playlist = { trackCount: '1', trackIds: [{ id: 123 }] };
  const page = await provider.tracks('1', 0);
  assert.equal(page.tracks[0].identifier, '123');
  assert.equal(page.tracks[0].metadata_unavailable, true);
});

test('网易云短目录页按实际条数推进 offset，并识别数字结束标记', async () => {
  const offsets = [];
  const provider = new Netease({ profile: { id: '42' } }, () => {}, {
    user_playlist: async ({ offset }) => {
      offsets.push(offset);
      return { body: { code: 200, more: offset < 2 ? '1' : '0', playlist: [{ id: offset + 1, trackCount: '0' }] } };
    },
  });
  const list = await provider.playlists();
  assert.deepEqual(list.map(p => p.id), ['1', '2', '3']);
  assert.deepEqual(offsets, [0, 1, 2]);
});

test('旧二维码取消请求不影响新二维码', async () => {
  const provider = new Netease({}, () => {}, {});
  provider.pending = { id: 'new' };
  await provider.cancel('old'); assert.equal(provider.pending.id, 'new');
  await provider.cancel('new'); assert.equal(provider.pending, null);
});

test('网易云取消发生在账号校验期间，迟到的凭据不能落盘', async () => {
  let release;
  const state = {}, wait = new Promise(resolve => { release = resolve; });
  const provider = new Netease(state, () => {}, { login_status: async () => { await wait; return { body: { code: 200, data: { profile: { userId: 'late' } } } }; } });
  const pending = { id: 'old', cookie: { MUSIC_U: 'late-secret' } };
  provider.pending = pending;
  const finish = provider.finish(pending);
  await provider.cancel('old'); release();
  assert.equal((await finish).status, 'expired');
  assert.equal(state.cookie, undefined);
});

test('QQ 私密自建歌单按目录读完整分页，空页不能视为成功', async () => {
  const offsets = [];
  const provider = new QQ({}, () => {}, {
    service: { getOwnedPlaylistSongs: async (token, args) => {
      offsets.push(args.offset); assert.equal(args.dirid, 7);
      return { total_song_num: 101, songlist: Array.from({ length: args.offset === 0 ? 100 : 1 }, (_, i) => ({ mid: 'mid' + (args.offset + i), name: '歌' })) };
    } },
  });
  provider.catalog.set('123', { id: '123', dirId: 7, kind: 'owned' });
  const first = await provider.tracks('123', 0), second = await provider.tracks('123', first.next);
  assert.equal(first.tracks.length + second.tracks.length, 101);
  assert.equal(second.next, null); assert.deepEqual(offsets, [0, 100]);
  provider.service.getOwnedPlaylistSongs = async () => ({ total_song_num: 101, songlist: [] });
  await assert.rejects(provider.tracks('123', 0), /不完整/);
});

test('QQ 授权页使用同次二维码标识，QQ 与微信通道不混用', async () => {
  const records = new Map();
  let sequence = 0;
  const provider = new QQ({}, () => {}, { service: {
    createSession: async channel => { const key = `session-${++sequence}`; records.set(key, { qrcodeId: channel === 'qqmusic' ? `qr-${sequence}` : 'must-not-use' }); return key; },
    createQr: async () => 'data:image/png;base64,abc',
    qrSessionStore: records, cancelSession: key => records.delete(key),
  } });
  const first = await provider.start();
  assert.equal(new URL(first.app_authorize_url).searchParams.get('qrcode_id'), 'qr-1');
  const second = await provider.start();
  assert.equal(new URL(second.app_authorize_url).searchParams.get('qrcode_id'), 'qr-2');
  assert.notEqual(first.id, second.id);
  assert.equal(records.size, 1);
  const qq = await provider.start('qq');
  assert.equal(qq.app_authorize_url, null);
  assert.match(qq.hint, /使用 QQ 扫码/);
  const wechat = await provider.start('wechat');
  assert.equal(wechat.app_authorize_url, null);
  assert.match(wechat.hint, /使用微信扫码/);
  assert.notEqual(qq.id, wechat.id);
  await provider.cancel();
  assert.equal(records.size, 0);
});

test('QQ 轮询以服务端最终会话状态为准，并区分暂态、失败与确认成功', async () => {
  const records = new Map([['pending', { state: 'scanned' }]]);
  const state = {};
  const provider = new QQ(state, () => {}, { service: {
    checkQr: async () => ({ code: 800 }),
    qrSessionStore: records,
    getLoginStatus: async token => ({ str_musicid: token === 'auth-token' ? '7788' : '', info: { nick: 'QQ 用户' } }),
  } });
  provider.pending = { id: 'qr', key: 'pending', expires: Date.now() + 60000 };
  assert.deepEqual(await provider.poll('qr'), { status: 'scanned' });

  records.set('pending', { state: 'failed', failureHint: { key: 'login.device-limit', message: 'This account reached the device limit.' } });
  assert.deepEqual(await provider.poll('qr'), { status: 'failed', message: 'QQ 音乐登录设备数已达上限，请在 QQ 音乐 App 中移除旧设备后重试。' });

  records.set('pending', { state: 'confirmed', authToken: 'auth-token' });
  assert.deepEqual(await provider.poll('qr'), { status: 'connected', profile: { id: '7788', name: 'QQ 用户' } });
  assert.equal(state.profile.id, '7788');
});

test('QQ 凭据换取失败后保留两步诊断，过滤上游原文和临时凭据', async () => {
  const session = {
    state: 'failed',
    failureStage: 'credential-validation',
    primaryFailure: { failureStage: 'credential-exchange', upstreamCode: 12345 },
    upstreamCode: 23456,
    authToken: 'PRIVATE_TOKEN',
  };
  const provider = new QQ({}, () => {}, { service: {
    createSession: async () => 'pending',
    createQr: async () => 'data:image/png;base64,abc',
    qrSessionStore: new Map([['pending', session]]),
    checkQr: async () => ({
      code: 800,
      failureStage: session.failureStage,
      upstreamCode: session.upstreamCode,
      primaryFailure: session.primaryFailure,
      failureHint: { key: 'login.wrong-scan-app', message: 'PRIVATE_UPSTREAM_TEXT' },
    }),
  } });
  const qr = await provider.start();
  const result = await provider.poll(qr.id);
  assert.equal(result.status, 'failed');
  assert.match(result.message, /改用手机 QQ 或微信扫码/);
  assert.match(result.message, /换取凭据：业务码 12345，校验账号：业务码 23456/);
  assert.doesNotMatch(JSON.stringify(result), /PRIVATE/);

  // 轮询期间收到终态时，不能让较早的「已扫码」响应遮盖失败。
  provider.service.checkQr = async () => ({ code: 802 });
  const late = await provider.poll(qr.id);
  assert.equal(late.status, 'failed');
  assert.match(late.message, /换取凭据：业务码 12345/);
});

test('QQ 保留自建、收藏和喜欢关系并继续收藏分页', async () => {
  const provider = new QQ({}, () => {}, {
    service: { resolveSession: async () => ({ credential: { encryptUin: 'private' }, device: {} }) },
    musicId: () => '123',
    callMusicu: async (http, device, phase, module, method, args) => {
      if (method === 'GetPlaylistByUin') return { v_playlist: [{ tid: '1', dirId: 201, dirName: '我喜欢' }, { tid: '2', dirId: 2, dirName: '收藏' }] };
      // 收藏接口与自建接口的名称字段不同，真实收藏条目使用 name。
      const entry = args.offset === 0
        ? { tid: '3', dirId: 5, name: '收藏歌单甲', songnum: 37, logo: 'https://example.com/cover.jpg' }
        : { tid: '4', title: '收藏歌单乙', songnum: 12 };
      return { v_list: [entry], hasmore: args.offset === 0, total: 2 };
    },
  });
  const list = await provider.playlists();
  assert.deepEqual(list.map(p => p.kind), ['liked', 'owned', 'collected', 'collected']);
  assert.deepEqual(list.map(p => p.id), ['1', '2', '3', '4']);
  assert.deepEqual(list.map(p => p.name), ['我喜欢', '收藏', '收藏歌单甲', '收藏歌单乙']);
  assert.deepEqual(list.slice(2).map(p => p.count), [37, 12]);
  assert.equal(list[2].cover_url, 'https://example.com/cover.jpg');
});

test('QQ 固定版本内部工厂可实例化，两账号的服务与设备仓库分离', async () => {
  const a = new QQ({}, () => {}), b = new QQ({}, () => {});
  assert.notEqual(a.service, b.service);
  assert.notEqual(a.http, b.http);
  assert.equal((await a.status()).profile, null);
  assert.equal(typeof a.service.getOwnedPlaylistSongs, 'function');
  assert.equal(typeof a.service.cancelSession, 'function');
  await a.logout(); await b.logout();
});
