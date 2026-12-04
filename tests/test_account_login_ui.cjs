const { test } = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const handoff = require('../musicdl/web/static/account-handoff.js');
class TestFile { constructor(parts, name, options) { this.parts = parts; this.name = name; this.type = options.type; } }

// 用最小 DOM 驱动真实账号界面，检查跨 App 切换时的会话生命周期。
class Node {
  constructor(tag = 'div') {
    this.tag = tag; this.children = []; this.events = {}; this.textContent = '';
    this.classList = { toggle() {}, contains: () => false };
  }
  append(...items) { this.children.push(...items); }
  prepend(...items) { this.children.unshift(...items); }
  replaceChildren(...items) { this.children = items; }
  setAttribute() {}
  addEventListener(name, handler) { this.events[name] = handler; }
  focus() { this.focused = true; }
  querySelectorAll() { return []; }
}
const flush = () => new Promise(resolve => setImmediate(resolve));
async function setup(userAgent = 'Mozilla Android 10', browser = {}) {
  const nodes = Object.fromEntries(['accountSyncPanel', 'accountSyncBody', 'accountSyncNotice', 'accountSyncProgress'].map(id => [id, new Node()]));
  const panel = nodes.accountSyncPanel; panel.open = true;
  const document = new Node(); document.createElement = tag => new Node(tag); document.getElementById = id => nodes[id];
  const window = new Node(); window.SoundFlowAccountHandoff = handoff;
  const timers = new Map(), calls = []; let nextTimer = 0, sequence = 0, now = 1000, pollResult = async () => ({ status: 'waiting' });
  const fetch = async (url, options) => {
    const path = url.slice('/api/accounts/'.length); calls.push(path);
    const reply = browser.respond?.(path, options);
    if (reply) return { ok: reply.status < 400, status: reply.status, json: async () => reply.body };
    let result;
    if (path === 'session') result = { csrf: 'test' };
    else if (path === 'state') result = { platforms: [{ id: 'qq', label: 'QQ 音乐' }, { id: 'netease', label: '网易云' }, { id: 'kugou', label: '酷狗' }, { id: 'qishui', label: '汽水' }], job: null };
    else if (path.endsWith('/start')) result = { id: `qr-${++sequence}`, image: 'data:image/png;base64,abc', expires_at: now + 180000, app_authorize_url: path.startsWith('kugou/') ? 'https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=' + sequence : path.startsWith('qishui/') ? 'aweme://authorizedy?certification_scope=&client_key=aw4bbxfujo741d09&not_skip_confirm=true&openid=&optional_scope_check=&optional_scope_uncheck=&qr_source_aid=0&scopes=user_info,luna.openapi.platform.interaction,luna.openapi.platform.me_tab,luna.commerce.openapi_platform.vip_info&source=pc_auth&token=qr-token-' + sequence + '&user_ticket=' : 'https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=' + sequence };
    else if (path.endsWith('/poll')) result = await pollResult(JSON.parse(options.body).id);
    else if (path.endsWith('/playlists')) result = { playlists: [] };
    else result = {};
    return { ok: true, json: async () => result };
  };
  vm.runInNewContext(fs.readFileSync(require.resolve('../musicdl/web/static/accounts.js'), 'utf8'), {
    window, document, navigator: { userAgent, ...browser.navigator }, fetch, File: TestFile, atob: () => 'qr-bytes',
    localStorage: { getItem: () => '' }, myPlaylistsModal: new Node(),
    MutationObserver: class { observe() {} }, Date: { now: () => now },
    setTimeout: fn => { timers.set(++nextTimer, fn); return nextTimer; }, clearTimeout: id => timers.delete(id),
  });
  await panel.events.toggle();
  const all = (node = nodes.accountSyncBody) => node.hidden ? [] : [node, ...node.children.flatMap(child => all(child))];
  const find = text => all().find(node => node.textContent === text);
  return { nodes, document, window, calls, timers, find, all,
    reopen: async () => { panel.open = false; await panel.events.toggle(); panel.open = true; await panel.events.toggle(); },
    setPoll: fn => { pollResult = fn; }, advance: ms => { now += ms; },
    resume: () => { window.events.focus(); document.events.visibilitychange(); window.events.pageshow(); },
  };
}

test('手机准备后使用真实点击唤起，同次会话返回网页成功并自动读目录', async () => {
  const app = await setup();
  await app.find('手机 App 登录').onclick();
  const link = app.find('打开 QQ 音乐授权（试用）');
  assert.ok(link.href.startsWith('qqmusic://'));
  let blocked = false; link.onclick({ preventDefault: () => { blocked = true; } });
  assert.equal(blocked, false);
  assert.equal(app.calls.filter(p => p.endsWith('/start')).length, 1);
  let release;
  app.setPoll(() => new Promise(resolve => { release = resolve; }));
  app.resume();
  assert.equal(app.calls.filter(p => p.endsWith('/poll')).length, 1);
  release({ status: 'connected', profile: { id: '123', name: '测试账号' } });
  await flush();
  assert.ok(app.find('已连接：测试账号'));
  assert.ok(app.calls.includes('qq/playlists'));
  assert.equal(app.find('打开 QQ 音乐授权（试用）'), undefined);
  assert.equal(app.timers.size, 0);
});

test('切换平台撤销旧二维码，迟到授权不能写入当前面板', async () => {
  const app = await setup();
  await app.find('手机 App 登录').onclick();
  const oldLink = app.find('打开 QQ 音乐授权（试用）');
  let release;
  app.setPoll(() => new Promise(resolve => { release = resolve; }));
  app.resume();
  app.find('网易云').onclick();
  await flush();
  assert.ok(app.calls.includes('qq/cancel'));
  release({ status: 'connected', profile: { id: 'late', name: '迟到账号' } });
  await flush();
  assert.equal(app.find('已连接：迟到账号'), undefined);
  assert.equal(app.calls.includes('qq/playlists'), false);
  let blocked = false; oldLink.onclick({ preventDefault: () => { blocked = true; } });
  assert.equal(blocked, true);
  assert.equal(app.timers.size, 0);
});

test('后台超过有效期后禁止唤起，返回网页取消且不再请求平台', async () => {
  const app = await setup();
  await app.find('手机 App 登录').onclick();
  const link = app.find('打开 QQ 音乐授权（试用）');
  app.advance(181000);
  let blocked = false; link.onclick({ preventDefault: () => { blocked = true; } });
  app.resume(); await flush();
  assert.equal(blocked, true);
  assert.equal(app.calls.includes('qq/poll'), false);
  assert.ok(app.calls.includes('qq/cancel'));
  assert.equal(app.timers.size, 0);
});

test('QQ 切换扫码通道会撤销已有 App 授权入口', async () => {
  const app = await setup();
  await app.find('手机 App 登录').onclick();
  const select = app.all().find(node => node.tag === 'select');
  select.value = 'wechat'; select.onchange(); await flush();
  assert.ok(app.calls.includes('qq/cancel'));
  assert.equal(app.find('打开 QQ 音乐授权（试用）'), undefined);
  assert.equal(app.timers.size, 0);
});


test('酷狗使用本次授权入口，回前台成功后读取酷狗目录', async () => {
  const app = await setup();
  app.find('酷狗').onclick(); await flush();
  await app.find('手机 App 登录').onclick();
  const link = app.find('打开酷狗音乐授权（试用）');
  const payload = JSON.parse(decodeURIComponent(link.href.split('?')[1]));
  assert.equal(new URL(payload.jsonStr.url).searchParams.get('qrcode'), '1');
  assert.equal(app.calls.filter(p => p.endsWith('/start')).length, 1);
  app.setPoll(async () => ({ status: 'connected', profile: { id: '42', name: '酷狗测试' } }));
  app.resume(); await flush();
  assert.ok(app.calls.includes('kugou/playlists'));
  assert.ok(app.find('已连接：酷狗测试'));
  assert.equal(app.find('打开酷狗音乐授权（试用）'), undefined);
  assert.equal(app.timers.size, 0);
});


test('汽水使用同次二维码中的抖音授权入口，回前台成功后读取汽水目录', async () => {
  const app = await setup();
  app.find('汽水').onclick(); await flush();
  await app.find('手机 App 登录').onclick();
  const link = app.find('打开抖音授权汽水音乐（试用）');
  assert.ok(link.href.startsWith('intent://authorizedy?'));
  app.setPoll(async () => ({ status: 'connected', profile: { id: '42', name: '汽水测试' } }));
  app.resume(); await flush();
  assert.ok(app.calls.includes('qishui/playlists'));
  assert.ok(app.find('已连接：汽水测试'));
  assert.equal(app.timers.size, 0);
});

test('汽水 iPhone 流程先提示保存二维码，再打开抖音相册扫码', async () => {
  const app = await setup('Mozilla iPhone');
  app.find('汽水').onclick(); await flush();
  await app.find('手机 App 登录').onclick();
  const link = app.find('打开抖音 App（需相册扫码）');
  assert.equal(link.href, 'https://www.douyin.com/');
  assert.ok(app.all().some(node => node.textContent.includes('请先保存二维码，再打开抖音，在扫一扫中选择相册识别并确认；完成后返回此网页。')));
  const labels = app.all().map(node => node.textContent);
  assert.ok(labels.indexOf('存到相册') < labels.indexOf('打开抖音 App（需相册扫码）'));
});

test('iPhone 使用系统分享菜单保存二维码到照片', async () => {
  const shares = [];
  const app = await setup('Mozilla iPhone', { navigator: {
    canShare: payload => payload.files?.length === 1,
    share: payload => { shares.push(payload); return Promise.resolve(); },
  } });
  app.find('汽水').onclick(); await flush();
  await app.find('手机 App 登录').onclick();
  const save = app.find('存到相册');
  let prevented = false;
  save.onclick({ preventDefault: () => { prevented = true; } });
  assert.equal(prevented, true);
  assert.equal(shares.length, 1);
  assert.equal(shares[0].files[0].name, 'soundflow-qishui-login.png');
  assert.equal(shares[0].files[0].type, 'image/png');
  assert.match(app.nodes.accountSyncNotice.textContent, /存储图像/);
});

test('iPhone 浏览器不支持分享图片时不跳空白页并提示长按二维码', async () => {
  const app = await setup('Mozilla iPhone');
  app.find('汽水').onclick(); await flush();
  await app.find('手机 App 登录').onclick();
  const save = app.find('存到相册');
  assert.equal(save.target, undefined);
  assert.equal(save.href, undefined);
  assert.equal(save.download, undefined);
  let prevented = false;
  save.onclick({ preventDefault: () => { prevented = true; } });
  assert.equal(prevented, true);
  assert.match(app.nodes.accountSyncNotice.textContent, /长按页面中的二维码图片/);
});

test('桌面端只提供二维码登录，不显示手机 App 登录或平台唤起链接', async () => {
  const app = await setup('Mozilla Windows NT 10.0 Win64 x64');
  assert.equal(app.find('手机 App 登录'), undefined);
  await app.find('扫码连接').onclick();
  assert.equal(app.find('打开 QQ 音乐授权（试用）'), undefined);
  assert.equal(app.calls.filter(path => path.endsWith('/start')).length, 1);
});

test('使用桌面 UA 的触屏 iPad 仍显示手机 App 登录', async () => {
  const app = await setup('Mozilla Macintosh', { navigator: { platform: 'MacIntel', maxTouchPoints: 5 } });
  assert.ok(app.find('手机 App 登录'));
});

test('重新展开面板遇到失效会话时当次恢复，无须再关闭一次', async () => {
  let expired = false;
  const app = await setup('Mozilla Windows', { respond: path => {
    if (path === 'job' && expired) { expired = false; return { status: 401, body: { error: '设备会话已失效' } }; }
  } });
  expired = true;
  await app.reopen();
  assert.equal(app.calls.filter(path => path === 'session').length, 2);
  assert.ok(app.find('扫码连接'));
  assert.match(app.nodes.accountSyncNotice.textContent, /连接后自动读取目录/);
});

test('操作遇到失效会话时恢复面板，但不重放修改请求', async () => {
  let expired = true;
  const app = await setup('Mozilla Windows', { respond: path => {
    if (path === 'qq/logout' && expired) { expired = false; return { status: 401, body: { error: '设备会话已失效' } }; }
  } });
  await app.find('退出账号').onclick();
  assert.equal(app.calls.filter(path => path === 'qq/logout').length, 1);
  assert.equal(app.calls.filter(path => path === 'session').length, 2);
  assert.match(app.nodes.accountSyncNotice.textContent, /设备会话已更新/);
});

test('浏览器不保存 Cookie 时给出明确原因且不反复申请会话', async () => {
  const app = await setup('Mozilla Windows', { respond: path => path === 'state'
    ? { status: 401, body: { error: '设备会话已失效' } } : undefined });
  assert.match(app.nodes.accountSyncNotice.textContent, /浏览器未能保存账号会话/);
  assert.equal(app.calls.filter(path => path === 'session').length, 1);
  assert.equal(app.calls.filter(path => path === 'state').length, 1);
});
