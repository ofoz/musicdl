const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const source = fs.readFileSync(path.join(__dirname, '../musicdl/web/static/app.js'), 'utf8');
// 执行真实弹窗及其事件绑定，用可控时钟验证休眠和异步请求顺序。
const section = source.slice(source.indexOf("const QR_CONFIG_PREFIX = 'SF1:';"), source.indexOf('if (syncCodeInput)'));
assert.ok(section.includes('function showQrExportModal()'));

function element(hidden = false) {
  const classes = new Set(hidden ? ['hidden'] : []);
  return {
    dataset: {}, textContent: '', innerText: '', innerHTML: '', disabled: false,
    classList: { add: value => classes.add(value), remove: value => classes.delete(value), contains: value => classes.has(value) },
    querySelector: () => null,
  };
}

function response(code = '001234', expiresIn = 900) {
  return { success: true, sync_code: code, token: 'abcdef123456', sync_url: `https://example.test/#sync=${code}`, expires_in: expiresIn, env_type: 'server' };
}

function fixture() {
  let now = 1_000_000;
  let nextTimer = 0;
  const timers = new Map();
  const listeners = new Map();
  const replies = [];
  const elements = {};
  for (const name of ['qrExportModal', 'closeQrExportModalBtn', 'exportQrConfigBtn', 'qrExportCanvasWrapper',
    'qrExportSummaryText', 'qrExportSubText', 'qrExportNetBadge', 'qrExportNetBadgeText',
    'downloadQrImgBtn', 'syncCodePanel', 'syncCodeValue',
    'regenerateSyncCodeBtn', 'syncCodeCountdown']) elements[name] = element(name === 'qrExportModal' || name === 'syncCodePanel');
  function QRCode() {}
  QRCode.CorrectLevel = { M: 0, L: 1 };
  const context = vm.createContext({
    ...elements, QRCode, Date: { now: () => now },
    setInterval: callback => { timers.set(++nextTimer, callback); return nextTimer; },
    clearInterval: id => timers.delete(id), setTimeout: () => {},
    document: { addEventListener: (name, callback) => listeners.set(name, callback) },
    safeFetchJson: () => {
      const reply = replies.length ? replies.shift() : response();
      return reply instanceof Error ? Promise.reject(reply) : Promise.resolve(reply);
    },
    getMyPlaylists: () => [{ name: '测试歌单', tracks: [{ identifier: 'one', song_name: '歌曲' }] }],
    getSavedFormat: () => 'mp3', getSavedIncludeLrc: () => true, getSavedEmbedLyric: () => false,
    btoa, encodeURIComponent, console: { warn: () => {} }, showToast: () => {},
  });
  vm.runInContext(section, context);
  return {
    context, ...elements, timers, replies,
    advance: (milliseconds, tick = true) => { now += milliseconds; if (tick) [...timers.values()].forEach(callback => callback()); },
    resume: () => listeners.get('visibilitychange')(),
  };
}

test('生成后显示十五分钟倒计时，逐秒更新并保留同步码前导零', async () => {
  const ui = fixture();
  await ui.context.showQrExportModal();
  assert.equal(ui.syncCodeValue.textContent, '001234');
  assert.equal(ui.syncCodeCountdown.textContent, '剩余 15 分 0 秒');
  assert.equal(ui.syncCodePanel.classList.contains('hidden'), false);
  assert.equal(ui.timers.size, 1);
  ui.advance(1000);
  assert.equal(ui.syncCodeCountdown.textContent, '剩余 14 分 59 秒');
  assert.equal(ui.qrExportModal.dataset.syncCode, '001234');
  assert.equal(ui.qrExportSubText.innerText, '扫描二维码或输入同步码同步歌单。');
});

test('有效期采用接口数值，后台恢复后按真实时间校正并准确过期', async () => {
  const ui = fixture();
  ui.replies.push(response('000007', 60));
  await ui.context.showQrExportModal();
  assert.equal(ui.syncCodeCountdown.textContent, '剩余 1 分 0 秒');
  ui.advance(59_001, false);
  ui.resume();
  assert.equal(ui.syncCodeCountdown.textContent, '剩余 0 分 1 秒');
  ui.advance(999, false);
  ui.resume();
  assert.equal(ui.syncCodeCountdown.textContent, '同步码已过期，请重新生成');
  assert.equal(ui.syncCodeValue.textContent, '已过期');
  assert.equal(ui.timers.size, 0);
  assert.equal(ui.qrExportModal.dataset.syncCode, undefined);
  assert.equal(ui.qrExportModal.dataset.qrText, undefined);
  assert.equal(ui.downloadQrImgBtn.disabled, true);
  assert.equal(ui.regenerateSyncCodeBtn.disabled, false);
});

test('标签页暂停计时回调时，也不能保存已经过期的二维码', async () => {
  const ui = fixture();
  await ui.context.showQrExportModal();
  ui.advance(900_000, false);
  ui.downloadQrImgBtn.onclick();
  assert.equal(ui.qrExportSummaryText.innerText, '同步码已过期，请重新生成');
  assert.equal(ui.timers.size, 0);
});

test('重新生成会更新码并从新有效期重新计时，关闭后清理计时器', async () => {
  const ui = fixture();
  await ui.context.showQrExportModal();
  ui.advance(45_000);
  ui.replies.push(response('000008'));
  await ui.regenerateSyncCodeBtn.onclick();
  assert.equal(ui.syncCodeValue.textContent, '000008');
  assert.equal(ui.syncCodeCountdown.textContent, '剩余 15 分 0 秒');
  assert.equal(ui.timers.size, 1);
  ui.context.closeQrExportModal();
  assert.equal(ui.qrExportModal.classList.contains('hidden'), true);
  assert.equal(ui.timers.size, 0);
  assert.equal(ui.syncCodeCountdown.textContent, '');
  assert.equal(ui.qrExportModal.dataset.qrText, undefined);
});

test('关闭或重新打开弹窗后，旧请求的迟到响应不会恢复旧码与计时器', async () => {
  const ui = fixture();
  let resolveOld;
  ui.replies.push(new Promise(resolve => { resolveOld = resolve; }));
  const oldRequest = ui.context.showQrExportModal();
  ui.context.closeQrExportModal();
  ui.replies.push(response('222222'));
  await ui.context.showQrExportModal();
  ui.advance(30_000);
  resolveOld(response('111111'));
  await oldRequest;
  assert.equal(ui.syncCodeValue.textContent, '222222');
  assert.equal(ui.syncCodeCountdown.textContent, '剩余 14 分 30 秒');
  assert.equal(ui.timers.size, 1);

  let resolveClosed;
  ui.replies.push(new Promise(resolve => { resolveClosed = resolve; }));
  const closedRequest = ui.context.showQrExportModal();
  ui.context.closeQrExportModal();
  resolveClosed(response());
  await closedRequest;
  assert.equal(ui.qrExportModal.classList.contains('hidden'), true);
  assert.equal(ui.timers.size, 0);
  assert.equal(ui.qrExportModal.dataset.syncCode, undefined);
});

test('在线生成失败降级离线码时，不残留在线倒计时或禁用离线分享', async () => {
  const ui = fixture();
  await ui.context.showQrExportModal();
  ui.replies.push(new Error('模拟服务不可用'));
  await ui.context.showQrExportModal();
  assert.equal(ui.timers.size, 0);
  assert.equal(ui.syncCodePanel.classList.contains('hidden'), true);
  assert.equal(ui.syncCodeCountdown.textContent, '');
  assert.match(ui.qrExportModal.dataset.qrText, /^SF1:/);
  assert.equal(ui.downloadQrImgBtn.disabled, false);
});

test('旧接口缺少有效期时默认十五分钟，零有效期立即失效', async () => {
  const ui = fixture();
  ui.replies.push(response('123456', undefined));
  // 显式删除字段，模拟旧接口。
  delete ui.replies[0].expires_in;
  await ui.context.showQrExportModal();
  assert.equal(ui.syncCodeCountdown.textContent, '剩余 15 分 0 秒');
  ui.replies.push(response('123456', 0));
  await ui.regenerateSyncCodeBtn.onclick();
  assert.equal(ui.syncCodeValue.textContent, '已过期');
  assert.equal(ui.timers.size, 0);
  await ui.regenerateSyncCodeBtn.onclick();
  assert.equal(ui.downloadQrImgBtn.disabled, false);
  assert.equal(ui.regenerateSyncCodeBtn.disabled, false);
  assert.equal(ui.syncCodeCountdown.textContent, '剩余 15 分 0 秒');
});
