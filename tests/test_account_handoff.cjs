const { test } = require('node:test');
const assert = require('node:assert/strict');
const { build, mobile, embedded } = require('../musicdl/web/static/account-handoff.js');

test('汽水使用二维码中的同次抖音授权链接', () => {
  const target = 'aweme://authorizedy?certification_scope=&client_key=aw4bbxfujo741d09&not_skip_confirm=true&openid=&optional_scope_check=&optional_scope_uncheck=&qr_source_aid=0&scopes=user_info%2Cluna.openapi.platform.interaction%2Cluna.openapi.platform.me_tab%2Cluna.commerce.openapi_platform.vip_info&source=pc_auth&token=qr-token-123&user_ticket=';
  const android = build('qishui', { app_authorize_url: target }, 'qqmusic', 'Android 10');
  assert.ok(android.url.startsWith('intent://authorizedy?'));
  assert.match(android.url, /#Intent;scheme=aweme;package=com.ss.android.ugc.aweme;end$/);
  assert.equal(android.direct, true);
  const iphone = build('qishui', { app_authorize_url: target }, 'qqmusic', 'iPhone');
  assert.equal(iphone.url, 'https://www.douyin.com/');
  assert.equal(iphone.direct, false);
  assert.match(iphone.label, /相册扫码/);
  assert.match(iphone.hint, /保存二维码/);
  const invalid = [
    'https://evil.test/?token=bad',
    target.replace('authorizedy', 'evil'),
    target.replace('aw4bbxfujo741d09', 'untrusted-client'),
    target.replace('source=pc_auth', 'source=other'),
    target.replace('token=qr-token-123', 'token='),
    target + '&token=attacker',
    target.replace('luna.openapi.platform.me_tab', 'other.scope'),
  ];
  for (const value of invalid) assert.equal(build('qishui', { app_authorize_url: value }), null);
});

test('酷狗 Android 与 iOS 使用同次二维码及官方参数结构', () => {
  const target = 'https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=qr%2B%26%3D%3F';
  for (const [ua, scheme] of [['Android 10', 'kugou'], ['iPhone', 'kugouurl'], ['iPad', 'kugouurl']]) {
    const launch = build('kugou', { app_authorize_url: target }, 'qqmusic', ua);
    assert.ok(launch.url.startsWith(scheme + '://start.weixin?'));
    assert.deepEqual(JSON.parse(decodeURIComponent(launch.url.split('?')[1])), {
      cmd: '303', jsonStr: { url: target, title: '扫码结果' }, type: 9, action: 0,
    });
    assert.equal(launch.direct, true);
  }
});

test('酷狗授权只接受官方路径和唯一临时键', () => {
  const base = 'https://h5.kugou.com/apps/loginQRCode/html/index.html';
  for (const value of [base, base + '?qrcode=', base + '?qrcode=a&qrcode=b',
    base + '?qrcode=a&redirect=evil', base + '?qrcode=a#fragment',
    base.replace('https:', 'http:') + '?qrcode=a',
    base.replace('h5.kugou.com', 'evil.test') + '?qrcode=a',
    base.replace('h5.kugou.com', 'user:pass@h5.kugou.com') + '?qrcode=a',
    base.replace('h5.kugou.com', 'h5.kugou.com:444') + '?qrcode=a',
    base.replace('/html/', '/other/') + '?qrcode=a', base + '?qrcode=' + 'a'.repeat(1025),
    'https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=a']) {
    assert.equal(build('kugou', { app_authorize_url: value }), null);
  }
  assert.equal(build('qq', { app_authorize_url: base + '?qrcode=a' }), null);
});

test('QQ 授权携带当前二维码标识，编码后只打开官方确认页', () => {
  const target = 'https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=qr%2B%26%3D%3F';
  const launch = build('qq', { app_authorize_url: target });
  const url = new URL(launch.url);
  assert.equal(url.protocol, 'qqmusic:');
  assert.equal(url.host, 'qq.com');
  assert.equal(url.pathname, '/ui/openUrl');
  assert.deepEqual(JSON.parse(url.searchParams.get('p')), { url: target, _from_outside: '1' });
  assert.equal(launch.direct, true);
});

test('未知域名、路径、重复参数及其他登录通道不能生成授权链接', () => {
  const path = '/m/client/qr_code_login/authorize.html?qrcode_id=qr';
  for (const value of [undefined, 'javascript:alert(1)', 'https://evil.test' + path,
    'https://y.qq.com.evil.test' + path, 'http://y.qq.com' + path,
    'https://user:secret@y.qq.com' + path, 'https://y.qq.com:444' + path,
    'https://y.qq.com/other?qrcode_id=qr', 'https://y.qq.com' + path + '#fragment',
    'https://y.qq.com' + path + '&qrcode_id=other', 'https://y.qq.com' + path + '&redirect=evil',
    'https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=']) {
    assert.equal(build('qq', { app_authorize_url: value }), null);
  }
  for (const channel of ['qq', 'wechat']) assert.equal(build('qq', { app_authorize_url: 'https://y.qq.com' + path }, channel), null);
  assert.equal(build('qishui', {}), null);
  assert.equal(build('kugou', {}), null);
});

test('网易云打开 App 的入口明确要求相册扫码，不伪装成直接授权', () => {
  const launch = build('netease', {});
  assert.equal(launch.direct, false);
  assert.equal(launch.url, 'orpheus://');
  assert.match(launch.hint, /相册/);
  assert.equal(mobile('Mozilla Android 10'), true);
  assert.equal(mobile('Mozilla iPhone'), true);
  assert.equal(mobile('Mozilla iPad'), true);
  assert.equal(mobile('Mozilla Macintosh', { platform: 'MacIntel', maxTouchPoints: 5 }), true);
  assert.equal(mobile('Mozilla Android WebView; wv'), true);
  assert.equal(mobile('Mozilla Linux x86_64'), false);
  assert.equal(mobile('Mozilla Windows NT 10.0'), false);
  assert.equal(embedded('Mozilla MicroMessenger/8.0'), true);
  assert.equal(embedded('Mozilla QQ/8.0'), true);
  assert.equal(embedded('Mozilla Chrome/130'), false);
});
