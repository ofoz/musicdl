const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const source = fs.readFileSync(require.resolve('../musicdl/web/static/app.js'), 'utf8');
function section(start, end) {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from);
  assert.ok(from >= 0 && to > from, '测试片段应来自实际播放器代码');
  return source.slice(from, to);
}

function setup(unsupported = [], { platformActive = true, mediaAvailable = true, debug = false } = {}) {
  const handlers = {}, platformHandlers = {}, positions = [], played = [], timers = new Map();
  const state = { tracks: [{}, {}, {}], currentTrack: {}, currentTrackIndex: 1, playMode: 'loop', predictedNextIndex: -1 };
  const audioElement = { currentTime: 25, duration: 180, playbackRate: 1, paused: true, pause() {} };
  let timerId = 0;
  function eventTarget() {
    const events = {};
    return {
      addEventListener(name, handler) { (events[name] ||= []).push(handler); },
      dispatch(name) { (events[name] || []).forEach(handler => handler()); }
    };
  }
  function element(tag) {
    return { tag, style: {}, children: [], appendChild(child) { this.children.push(child); },
      querySelector(selector) { return this.children.find(child => child.tag === selector); } };
  }
  const document = { ...eventTarget(), hidden: false, body: element('body'), createElement: element,
    getElementById(id) { return this.body.children.find(child => child.id === id); } };
  const window = { ...eventTarget(), location: new URL(`http://172.20.10.6:5057/${debug ? '?mediaDebug=1' : ''}`),
    MediaMetadata: class { constructor(data) { Object.assign(this, data); } } };
  const mediaSession = { setActionHandler(action, handler) {
    if (unsupported.includes(action)) throw new Error('该浏览器不支持此动作');
    handlers[action] = handler;
    // 模拟 WebKit：原生监听器未创建时仅保存网页回调，系统指令暂时丢失。
    if (platformActive) platformHandlers[action] = handler;
  }, setPositionState(value) { positions.push(value); } };
  const context = vm.createContext({
    navigator: { mediaSession: mediaAvailable ? mediaSession : undefined, userAgent: 'Safari 测试' }, window, document,
    state, audioElement, URL, setTimeout(handler) { timers.set(++timerId, handler); return timerId; },
    clearTimeout(id) { timers.delete(id); },
    safePlay: async () => true, recoverPlayback() {}, markProgress() {}, syncLyric() {},
    updatePlayPauseIcon() {}, refreshTitle() {}, playerArtist: null, fsHeaderArtist: null,
    playTrack(index) { state.currentTrackIndex = index; played.push(index); }
  });
  vm.runInContext(section('const MEDIA_SESSION_BUILD =', '\n// ============================================================================\n// 播放引擎')
    + section('function resolveNextTrackIndex(', '\nlet prehealTimer')
    + section('function playNextTrack(', '\nnextBtn.onclick')
    + section('audioElement.onplaying =', '\naudioElement.onended ='), context);
  return { handlers, platformHandlers, positions, played, state, audioElement, mediaSession, context, document, window, timers,
    activatePlatform() { platformActive = true; },
    resetPlatform() { Object.keys(platformHandlers).forEach(action => delete platformHandlers[action]); },
    runTimers() { const pending = [...timers.values()]; timers.clear(); pending.forEach(handler => handler()); } };
}

test('系统切歌按钮触发队列切换，快进快退动作已注销', () => {
  const app = setup();
  assert.equal(app.handlers.seekbackward, null);
  assert.equal(app.handlers.seekforward, null);
  app.handlers.nexttrack();
  app.handlers.previoustrack();
  assert.deepEqual(app.played, [2, 1]);
  assert.equal(app.audioElement.currentTime, 25);
});

test('单曲循环中主动下一曲仍切歌，播完则继续重复当前曲目', () => {
  const app = setup();
  app.state.playMode = 'one';
  app.handlers.nexttrack();
  assert.deepEqual(app.played, [2]);
  app.context.playNextTrack();
  assert.deepEqual(app.played, [2]);
  assert.equal(app.audioElement.currentTime, 0);
  app.handlers.nexttrack();
  assert.deepEqual(app.played, [2, 0]);
});

test('仍可拖动系统进度条并限制在歌曲时长内', () => {
  const app = setup();
  app.handlers.seekto({ seekTime: 45 });
  assert.equal(app.audioElement.currentTime, 45);
  app.handlers.seekto({ seekTime: 999 });
  assert.equal(app.audioElement.currentTime, 180);
});

test('当前歌曲和后补封面以绝对地址写入媒体中心', () => {
  const app = setup();
  const track = { song_name: '测试歌曲', singers: '测试歌手', album: '测试专辑', token: 'abc' };
  app.context.updateMediaSessionMetadata(track);
  assert.equal(app.mediaSession.metadata.title, '测试歌曲');
  assert.equal(app.mediaSession.metadata.artist, '测试歌手');
  assert.equal(app.mediaSession.metadata.album, '测试专辑');
  assert.equal(app.mediaSession.metadata.artwork[0].src, 'http://172.20.10.6:5057/api/cover/abc');
  app.context.updateMediaSessionMetadata(track, '/static/new-cover.jpg');
  assert.equal(app.mediaSession.metadata.artwork[0].src, 'http://172.20.10.6:5057/static/new-cover.jpg');
});

test('未知时长不提交无效进度，暂停状态可同步', () => {
  const app = setup();
  app.audioElement.duration = NaN;
  app.context.updateMediaSessionPositionState(true);
  assert.equal(app.positions.length, 0);
  app.context.updateMediaSessionPlaybackState('paused');
  assert.equal(app.mediaSession.playbackState, 'paused');
});

test('浏览器不支持部分动作时仍注册其他控制', () => {
  const app = setup(['stop', 'seekto', 'seekbackward', 'seekforward']);
  app.handlers.nexttrack();
  assert.deepEqual(app.played, [2]);
});

test('网页加载时系统监听器尚未激活，实际播放后重新发布切歌指令', () => {
  const app = setup([], { platformActive: false });
  assert.equal(typeof app.handlers.nexttrack, 'function');
  assert.deepEqual(app.platformHandlers, {});
  app.activatePlatform();
  app.audioElement.paused = false;
  app.audioElement.onplay();
  app.audioElement.onplaying();
  app.platformHandlers.nexttrack();
  app.platformHandlers.previoustrack();
  assert.deepEqual(app.played, [2, 1]);
  assert.equal(app.platformHandlers.seekbackward, null);
  assert.equal(app.platformHandlers.seekforward, null);
  assert.equal(typeof app.platformHandlers.seekto, 'function');
});

test('系统监听器晚于 playing 事件建立时，延迟同步补齐控制', () => {
  const app = setup([], { platformActive: false });
  app.audioElement.paused = false;
  app.audioElement.onplaying();
  assert.deepEqual(app.platformHandlers, {});
  app.activatePlatform();
  app.runTimers();
  app.platformHandlers.nexttrack();
  assert.deepEqual(app.played, [2]);
  assert.equal(app.timers.size, 0);
});

test('切歌、进入后台、恢复页面后系统控制仍可用，暂停不被延迟任务改回播放', () => {
  const app = setup();
  app.audioElement.paused = false;
  app.audioElement.onplaying();
  app.resetPlatform();
  app.state.currentTrack = { song_name: '下一首' };
  app.audioElement.onplaying();
  assert.equal(typeof app.platformHandlers.nexttrack, 'function');
  app.resetPlatform();
  app.document.hidden = true;
  app.document.dispatch('visibilitychange');
  assert.equal(typeof app.platformHandlers.nexttrack, 'function');
  app.resetPlatform();
  app.document.hidden = false;
  app.document.dispatch('visibilitychange');
  assert.equal(typeof app.platformHandlers.nexttrack, 'function');
  app.resetPlatform();
  app.window.dispatch('pageshow');
  assert.equal(typeof app.platformHandlers.previoustrack, 'function');
  assert.equal(app.timers.size, 1);
  app.audioElement.paused = true;
  app.audioElement.onpause();
  app.runTimers();
  assert.equal(app.mediaSession.playbackState, 'paused');
  assert.equal(app.timers.size, 0);
});

test('诊断仅在测试链接显示，区分注册失败、未支持和实际收到的系统指令', () => {
  assert.equal(setup().document.body.children.length, 0);
  const app = setup(['stop'], { debug: true });
  const output = app.document.getElementById('mediaSessionDiagnostics').querySelector('pre');
  assert.match(output.textContent, /下一曲：已注册/);
  assert.match(output.textContent, /快进：已关闭/);
  assert.match(output.textContent, /停止：失败/);
  assert.match(output.textContent, /最近系统指令：尚未收到/);
  app.handlers.nexttrack();
  assert.match(output.textContent, /最近系统指令：nexttrack/);
  const unavailable = setup([], { mediaAvailable: false, debug: true });
  assert.match(unavailable.document.getElementById('mediaSessionDiagnostics').querySelector('pre').textContent, /系统媒体接口：不可用/);
  assert.doesNotThrow(() => unavailable.audioElement.onplaying());
});
