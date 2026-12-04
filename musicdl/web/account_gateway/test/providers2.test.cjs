const { test } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const { Kugou, Qishui, kugouTrack, qishuiTrack } = require('../providers2.cjs');
const { qishuiQrAuthorize } = require('../qr-handoff.cjs');
const QRCode = require('qrcode');
const reply = data => ({ status: 200, body: { status: 1, data } });

test('酷狗二维码和授权页共享临时键，换码撤销旧会话', async () => {
  let sequence = 0;
  const created = [], checked = [];
  const provider = new Kugou({}, () => {}, { api: {
    login_qr_key: async () => reply({ qrcode: 'key+&=?' + ++sequence }),
    login_qr_create: async ({ key }) => { created.push(key); return reply({ base64: 'data:image/png;base64,abc' }); },
    login_qr_check: async ({ key }) => { checked.push(key); return reply({ status: 1 }); },
  } });
  const first = await provider.start();
  assert.equal(new URL(first.app_authorize_url).searchParams.get('qrcode'), created[0]);
  assert.equal((await provider.poll(first.id)).status, 'waiting');
  assert.deepEqual(checked, created);
  const second = await provider.start();
  assert.notEqual(second.id, first.id);
  assert.notEqual(second.app_authorize_url, first.app_authorize_url);
  assert.equal((await provider.poll(first.id)).status, 'expired');
  await provider.cancel(second.id);
  assert.equal((await provider.poll(second.id)).status, 'expired');
  for (const key of [true, 123, {}, 'a'.repeat(1025)]) {
    provider.api.login_qr_key = async () => reply({ qrcode: key });
    await assert.rejects(provider.start(), /不完整/);
    assert.equal(provider.pending, null);
  }
});
const kgState = () => ({ credential: { userid: '42', token: 'PRIVATE' }, profile: { id: '42', name: '测试用户' } });
const qsState = () => ({ session: { userId: '42', user: { id: '42', nickname: '测试用户' } }, profile: { id: '42', name: '测试用户' } });
const qishuiAuthUrl = 'aweme://authorizedy?certification_scope=&client_key=aw4bbxfujo741d09&not_skip_confirm=true&openid=&optional_scope_check=&optional_scope_uncheck=&qr_source_aid=0&scopes=user_info%2Cluna.openapi.platform.interaction%2Cluna.openapi.platform.me_tab%2Cluna.commerce.openapi_platform.vip_info&source=pc_auth&token=qr-token-123&user_ticket=';

test('汽水二维码可提取同次抖音授权链接，异常链接回退扫码', async () => {
  const image = await QRCode.toDataURL(qishuiAuthUrl, { width: 360, margin: 2 });
  assert.equal(qishuiQrAuthorize(image), qishuiAuthUrl);
  assert.equal(qishuiQrAuthorize(image.replace('data:image/png;base64,', 'data:image/jpeg;base64,')), null);
});

test('汽水登录响应仅从本次二维码提取 App 链接', async () => {
  const imageUrl = await QRCode.toDataURL(qishuiAuthUrl, { width: 360, margin: 2 });
  const provider = qishui({}, async () => {}, sessions => ({
    start: async () => ({ key: 'same-session' }),
    qr: key => { assert.equal(key, 'same-session'); return { imageUrl }; },
    cancel() {}, check: async () => ({ state: 'waiting' }), logout() {},
  }));
  const qr = await provider.start();
  assert.equal(qr.app_authorize_url, qishuiAuthUrl);
  assert.equal((await provider.poll(qr.id)).status, 'waiting');
});
function qishui(state = qsState(), platform = async () => {}, authFactory) {
  return new Qishui(state, () => {}, { lib: { createQishuiDeviceId: crypto.randomUUID }, client: { platform },
    auth: authFactory || (sessions => ({ status: async () => sessions.get().user,
      cancel() {}, logout() { sessions.clear(); } })) });
}

test('酷狗成功当次捕获凭据，校验失败重试及取消均不落入错误账号', async () => {
  const state = {};
  let checks = 0, validations = 0, release;
  const api = { login_qr_key: async () => reply({ qrcode: 'key' }), login_qr_create: async () => reply({ base64: 'data:image/png;base64,abc' }),
    login_qr_check: async () => { checks++; return reply({ status: 4, token: 'PRIVATE', userid: '42' }); },
    user_detail: async ({ cookie }) => { assert.equal(cookie.userid, '42'); if (++validations === 1) throw Error('network PRIVATE'); return reply({ userid: 42, nickname: '用户' }); } };
  const provider = new Kugou(state, () => {}, { api });
  const qr = await provider.start();
  await assert.rejects(provider.poll(qr.id), /酷狗请求失败/);
  assert.equal((await provider.poll(qr.id)).status, 'connected');
  assert.equal(checks, 1); assert.equal(state.credential.token, 'PRIVATE');
  assert.equal(JSON.stringify(await provider.status()).includes('PRIVATE'), false);
  const device = JSON.stringify(state.device);
  await provider.logout(); assert.equal(state.credential, undefined);
  assert.equal(JSON.stringify(state.device), device);
  const late = await provider.start();
  api.user_detail = () => new Promise(resolve => { release = () => resolve(reply({ userid: 42 })); });
  const poll = provider.poll(late.id);
  while (!release) await new Promise(resolve => setImmediate(resolve));
  await provider.cancel(late.id); release();
  assert.equal((await poll).status, 'expired'); assert.equal(state.credential, undefined);
});

test('酷狗完整目录分页保留自建收藏喜欢，排除收藏专辑', async () => {
  const requested = [];
  const provider = new Kugou(kgState(), () => {}, { api: { user_playlist: async ({ page, cookie }) => {
    requested.push(page); assert.equal(cookie.token, 'PRIVATE');
    const all = [
      { listid: 2, source: 0, global_collection_id: 'collection_42_2_0', listname: '我喜欢', songcount: 101 },
      { listid: 3, source: 0, list_create_userid: '42', listname: '私人歌单', is_pri: 1 },
      { listid: 4, source: 1, listname: '他人歌单', list_create_userid: '99' },
      { listid: 5, source: 2, listname: '收藏专辑', musiclib_id: 123 },
      ...Array.from({ length: 98 }, (_, i) => ({ listid: 100 + i, source: 0, name: `歌单${i}` })),
    ];
    return reply({ info: all.slice((page - 1) * 100, page * 100), total: all.length });
  } } });
  const list = await provider.playlists();
  assert.equal(list.length, 101); assert.deepEqual(requested, [1, 2]);
  assert.deepEqual(list.slice(0, 3).map(p => p.kind), ['liked', 'owned', 'collected']);
  assert.deepEqual(list.slice(0, 3).map(p => p.name), ['我喜欢', '私人歌单', '他人歌单']);
  provider.api.user_playlist = async () => reply({ info: [], total: 102 });
  await assert.rejects(provider.playlists(), /不完整/);
  assert.equal(provider.catalog.size, 101);
  for (const total of [undefined, true, -1]) {
    provider.api.user_playlist = async () => reply({ info: [], total });
    await assert.rejects(provider.playlists(), /不完整/);
    assert.equal(provider.catalog.size, 101);
  }
});

test('酷狗账号歌单使用 listid 和完整曲目分页，缺页及缺失 ID 拒绝提交', async () => {
  const calls = [];
  const provider = new Kugou(kgState(), () => {}, { api: { playlist_track_all_new: async args => {
    calls.push(args); return reply({ count: 101, info: Array.from({ length: args.page === 1 ? 100 : 1 }, (_, i) => ({ hash: `hash-${args.page}-${i}`, name: '歌手 - 歌名', timelen: 185000 })) });
  } } });
  provider.catalog.set('2', { listId: '2', kind: 'liked', count: 101 });
  const first = await provider.tracks('2', 0), last = await provider.tracks('2', first.next);
  assert.equal(first.tracks.length + last.tracks.length, 101); assert.equal(last.next, null);
  assert.deepEqual(calls.map(c => [c.listid, c.page, c.cookie.userid]), [['2', 1, '42'], ['2', 2, '42']]);
  assert.equal(first.tracks[0].song_name, '歌名'); assert.equal(first.tracks[0].duration, '03:05');
  provider.api.playlist_track_all_new = async () => reply({ count: 101, info: [] });
  await assert.rejects(provider.tracks('2', 0), /不完整/);
  assert.throws(() => kugouTrack({ name: '无 ID' }), /不完整/);
});

test('酷狗短页按总数继续目录和曲目分页，零首与数字字符串保持有效', async () => {
  const catalogPages = [], trackPages = [];
  const provider = new Kugou(kgState(), () => {}, { api: {
    user_playlist: async ({ page }) => {
      catalogPages.push(page);
      return reply({ total: '3', info: [{ listid: page, source: 0, songcount: page === 3 ? '0' : '3' }] });
    },
    playlist_track_all_new: async ({ page, listid }) => {
      trackPages.push([listid, page]);
      return reply({ count: listid === '3' ? '0' : '3', info: listid === '3' ? [] : [{ hash: `hash-${page}` }] });
    },
  } });
  const list = await provider.playlists();
  assert.deepEqual(catalogPages, [1, 2, 3]);
  assert.deepEqual(list.map(p => p.count), [3, 3, 0]);
  const all = [];
  let offset = 0;
  do {
    const page = await provider.tracks('1', offset);
    all.push(...page.tracks); offset = page.next;
  } while (offset !== null);
  assert.deepEqual(all.map(t => t.identifier), ['hash-1', 'hash-2', 'hash-3']);
  assert.deepEqual(trackPages, [['1', 1], ['1', 2], ['1', 3]]);
  assert.deepEqual(await provider.tracks('3', 0), { total: 0, tracks: [], next: null });
});

test('酷狗拒绝目录数量对象、曲目总数变化和错误分页上下文', async () => {
  let response;
  const provider = new Kugou(kgState(), () => {}, { api: {
    user_playlist: async () => reply(response), playlist_track_all_new: async () => reply(response),
  } });
  provider.catalog.set('1', { listId: '1', count: 101 });
  response = { total: 1, info: [{ listid: '2', songcount: { track_cnt: 3 } }] };
  await assert.rejects(provider.playlists(), /不完整/);
  assert.equal(provider.catalog.has('1'), true);
  for (const count of [{ track_cnt: 0 }, false, -1, 1.5]) {
    response = { count, info: [] };
    await assert.rejects(provider.tracks('1', 0), /不完整/);
  }
  response = { count: 101, info: Array.from({ length: 100 }, (_, i) => ({ hash: `hash-${i}` })) };
  await provider.tracks('1', 0);
  response = { count: 102, info: [{ hash: 'last' }] };
  await assert.rejects(provider.tracks('1', 100), /不完整/);
  await assert.rejects(provider.tracks('1', 200), /上下文/);
});

test('汽水一次遍历两类目录及游标，喜欢按类型识别，保留 owner ID', async () => {
  const calls = [];
  const provider = qishui(qsState(), async (url, body, credential) => {
    calls.push([url, body.cursor]); assert.equal(credential, true);
    if (url === '/me/collection/mixed/') return { mixed_collections: [{ playlist: { base_info: { id: '3', title: '收藏名', owner_id: '99', resource_cnt: 101 } } }], has_more: false };
    return body.cursor === ''
      ? { playlists: [{ base_info: { id: '1', title: '喜欢', type: 1, owner_id: '42' } }], has_more: true, next_cursor: 'opaque.abc' }
      : { playlist_list: [{ base_info: { id: '2', title: '自建名', type: 2 } }], has_more: false };
  });
  const list = await provider.playlists();
  assert.deepEqual(list.map(p => p.kind), ['liked', 'owned', 'collected']);
  assert.deepEqual(list.map(p => p.name), ['喜欢', '自建名', '收藏名']);
  assert.equal(list[2].ownerId, '99'); assert.equal(list[2].count, 101);
  assert.deepEqual(calls, [['/me/playlist/', ''], ['/me/playlist/', 'opaque.abc'], ['/me/collection/mixed/', '']]);
  provider.client.platform = async () => ({ playlists: [{ base_info: { id: '1' } }], has_more: true, next_cursor: 'repeat' });
  await assert.rejects(provider.playlists(), /不完整/); assert.equal(provider.catalog.size, 3);
});

test('汽水真实 resource_cnt 对象按 track_cnt 解析，目录和详情采用各自凭据', async () => {
  const provider = qishui(qsState(), async (url, body, credential) => {
    if (url === '/me/playlist/') {
      assert.equal(credential, true);
      return { playlists: [{ base_info: { id: '1', title: '自建原名', type: 2, owner_id: '42' },
        resource_cnt: { track_cnt: 3, media_count: 4, mv_cnt: 1 } }], has_more: false, total_num: 1 };
    }
    if (url === '/me/collection/mixed/') {
      assert.equal(credential, true);
      return { mixed_collections: [{ playlist: { base_info: { id: '2', title: '收藏原名', type: 2, owner_id: '99' },
        resource_cnt: { track_cnt: 0, media_count: 0 } } }], has_more: false, total_num: 1 };
    }
    assert.equal(url, '/playlist/detail/'); assert.equal(credential, undefined);
    return { playlist: { base_info: { id: '1' }, resource_cnt: { track_cnt: 3, media_count: 4 } },
      media_entities: [{ track_entity: { base_info: { id: body.cursor === '0' ? '11' : '12', name: '歌曲' } } }],
      has_more: body.cursor === '0', next_cursor: 'opaque.next' };
  });
  const list = await provider.playlists();
  assert.deepEqual(list.map(p => [p.name, p.count]), [['自建原名', 3], ['收藏原名', 0]]);
  const first = await provider.tracks('1', 0), last = await provider.tracks('1', first.next);
  assert.equal(first.total, null); assert.equal(last.total, 2);
  assert.equal(first.platform_total, null); assert.equal(last.platform_total, 3);
  // 明确的末页决定可读取总数；元数据计数单独返回，避免因不可读取曲目拒绝整张歌单。
  assert.equal(last.next, null);
  provider.client.platform = async () => ({ playlist: { base_info: { id: 'wrong' } }, media_entities: [], has_more: false });
  await assert.rejects(provider.tracks('1', 0), /不完整/);
});

test('汽水详情分页完整结束但平台标记数量更大时，按可读取曲目成功结束', async () => {
  const provider = qishui(qsState(), async (url, body) => ({
    playlist: { base_info: { id: 'large' }, resource_cnt: { track_cnt: 130 } },
    media_entities: Array.from({ length: body.cursor === '0' ? 100 : 10 }, (_, i) => ({
      track_entity: { base_info: { id: 'track-' + i, name: '歌曲' } },
    })),
    has_more: body.cursor === '0', next_cursor: 'opaque.next',
  }));
  provider.catalog.set('large', { id: 'large', ownerId: '42', count: 130 });
  const first = await provider.tracks('large', 0);
  const last = await provider.tracks('large', first.next);
  assert.equal(first.total, null);
  assert.equal(last.total, 110);
  assert.equal(first.platform_total, null);
  assert.equal(last.platform_total, 130);
  assert.equal(last.next, null);
});

test('汽水曲目使用 SDK 详情协议，游标跨页恢复且不要求总数提前已知', async () => {
  const calls = [];
  const provider = qishui(qsState(), async (url, body, account) => {
    assert.equal(account, undefined); calls.push(body);
    return { media_entities: [{ track_entity: { base_info: { id: body.cursor === '0' ? '11' : '12', name: '曲目', duration_ms: 62000 } } }],
      has_more: body.cursor === '0', next_cursor: 'opaque.cursor' };
  });
  provider.catalog.set('1', { id: '1', ownerId: '42', type: 1 });
  const first = await provider.tracks('1', 0), last = await provider.tracks('1', first.next);
  assert.equal(first.total, null); assert.equal(last.total, 2); assert.equal(last.next, null);
  assert.deepEqual(calls.map(c => [c.cursor, c.owner_id, c.type]), [['0', '42', 1], ['opaque.cursor', '42', 1]]);
  assert.equal(first.tracks[0].source, 'SodaMusicClient'); assert.equal(last.tracks[0].duration, '01:02');
  await assert.rejects(provider.tracks('1', 1), /上下文/);
  provider.client.platform = async () => ({ media_entities: [{ id: '11' }], has_more: true, next_cursor: '0' });
  await assert.rejects(provider.tracks('1', 0), /不完整/);
});

test('汽水已知总数变化、空的中间页及缺失结束标记不能覆盖快照', async () => {
  for (const bad of [
    { media_entities: [], has_more: true, next_cursor: 'next' },
    { media_entities: [], next_cursor: 'next' },
    { media_entities: [], has_more: false, playlist: { base_info: { resource_cnt: false } } },
  ]) {
    const provider = qishui(qsState(), async () => bad);
    provider.catalog.set('1', { id: '1', ownerId: '42' });
    await assert.rejects(provider.tracks('1', 0), /不完整/);
  }
  const provider = qishui(qsState(), async (url, body) => ({ playlist: { base_info: { resource_cnt: body.cursor === '0' ? 3 : 4 } }, media_entities: [{ id: '11' }], has_more: body.cursor === '0', next_cursor: 'next' }));
  provider.catalog.set('1', { id: '1', ownerId: '42' });
  await provider.tracks('1', 0); await assert.rejects(provider.tracks('1', 1), /不完整/);
});

test('汽水取消在凭据交换期间阻止迟到授权，账号设备各自独立', { timeout: 3000 }, async () => {
  const state = {}, other = qishui({});
  const root = require('node:path').dirname(require.resolve('qishui-music-api'));
  const { createAuth } = require(require('node:path').join(root, 'src/auth.cjs'));
  let release, entered;
  const validating = new Promise(resolve => { entered = resolve; });
  const provider = qishui(state, async () => {}, sessions => createAuth({ sessions,
    http: async url => {
      if (url.includes('get_qrcode')) return { data: { data: { token: 'qr-private', qrcode: 'abc' } } };
      if (url.includes('check_qrcode')) return { data: { data: { status: 'confirmed', code: 'private-code' } } };
      if (url.includes('/access/code/get/')) return { data: { data: { access_code: 'private-access', open_id: '42', expires_time: 3600 } } };
      assert.match(url, /get_access_ticket/);
      return { headers: new Headers({ 'bd-ticket-guard-server-data': Buffer.from(JSON.stringify({ ticket: 'PRIVATE', ts_sign: 'PRIVATE', client_cert: 'PRIVATE' })).toString('base64') }) };
    }, query: url => url, platform: async (url, body, credential) => {
      assert.equal(url, '/me/info/'); assert.equal(credential.ticket, 'PRIVATE');
      entered();
      return new Promise(resolve => { release = () => resolve({ my_info: { id: '42', nickname: '测试用户' } }); });
    } }, { log: () => {} }));
  assert.notEqual(provider.sessions.deviceId, other.sessions.deviceId);
  const qr = await provider.start();
  assert.match(qr.hint, /抖音/);
  await provider.cancel('old'); assert.equal(provider.pending.id, qr.id);
  // 已换取票据、正在校验账号时取消，迟到的账号结果仍不能保存会话。
  const poll = provider.poll(qr.id);
  await validating;
  await provider.cancel(qr.id); release();
  assert.equal((await poll).status, 'expired');
  assert.equal((await provider.poll(qr.id)).status, 'expired');
  assert.equal(state.session, undefined);
  assert.equal((await provider.status()).profile, null);
  release = undefined;
  const next = await provider.start(), confirmed = provider.poll(next.id);
  while (!release) await new Promise(resolve => setImmediate(resolve));
  // 新的扫码会话可以独立完成授权，旧取消不能清除新会话。
  await provider.cancel(qr.id); release();
  assert.equal((await confirmed).status, 'connected');
  assert.equal(state.session.userId, '42');
  assert.equal(other.sessions.get(), null);
  await provider.logout(); assert.equal(state.session, undefined);
});

test('新平台元数据白名单不带凭据，固定版本中立工厂可用', async () => {
  const song = qishuiTrack({ base_info: { id: '1', name: '歌' }, related_info: { artist_links: [{ name: '人' }] }, player_info: { key: 'PRIVATE' }, token: 'PRIVATE' });
  assert.equal(JSON.stringify(song).includes('PRIVATE'), false);
  const kg = new Kugou({}, () => {}), qs = new Qishui({}, () => {});
  assert.equal(typeof kg.api.user_playlist, 'function'); assert.equal(typeof qs.client.platform, 'function');
  assert.equal((await kg.status()).profile, null); assert.equal((await qs.status()).profile, null);
  await kg.logout(); await qs.logout();
});
