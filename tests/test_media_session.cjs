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

function setup(unsupported = []) {
  const handlers = {}, positions = [], played = [];
  const state = { tracks: [{}, {}, {}], currentTrackIndex: 1, playMode: 'loop', predictedNextIndex: -1 };
  const audioElement = { currentTime: 25, duration: 180, playbackRate: 1, pause() {} };
  const mediaSession = { setActionHandler(action, handler) {
    if (unsupported.includes(action)) throw new Error('该浏览器不支持此动作');
    handlers[action] = handler;
  }, setPositionState(value) { positions.push(value); } };
  const context = vm.createContext({
    navigator: { mediaSession }, window: { location: { href: 'http://172.20.10.6:5057/' },
      MediaMetadata: class { constructor(data) { Object.assign(this, data); } } },
    state, audioElement, URL,
    safePlay: async () => true, recoverPlayback() {},
    playTrack(index) { state.currentTrackIndex = index; played.push(index); }
  });
  vm.runInContext(section('function toMediaSessionUrl(', '\nsetupMediaSession();')
    + section('function resolveNextTrackIndex(', '\nlet prehealTimer')
    + section('function playNextTrack(', '\nnextBtn.onclick')
    + '\nsetupMediaSession();', context);
  return { handlers, positions, played, state, audioElement, mediaSession, context };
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
