const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const source = fs.readFileSync(path.join(__dirname, '../musicdl/web/static/app.js'), 'utf8');
const section = source.slice(source.indexOf('let downloadConfigLoading = false;'), source.indexOf('formatPrefBadge.onclick ='));

function element() {
  const classes = new Set();
  return {
    dataset: {},
    classList: {
      add: value => classes.add(value),
      contains: value => classes.has(value),
      toggle: (value, enabled) => enabled ? classes.add(value) : classes.delete(value),
    },
  };
}

function fixture() {
  const rows = [];
  const header = element();
  const formatPrefBadge = element();
  const footer = element();
  const fullscreen = element();
  const state = { tracks: [], playlistTracks: [], currentTrack: null, currentTrackIndex: -1, tracksSource: 'search' };
  let modalOpen = false;
  let fetcher = async () => ({ ok: true, json: async () => ({ allow_download: true }) });
  const context = vm.createContext({
    state, formatPrefBadge, downloadDirectBtn: footer, fsDownloadBtn: fullscreen,
    document: { documentElement: { dataset: {} }, getElementById: () => header },
    resultsTableBody: {
      replaceChildren: () => { rows.length = 0; },
      querySelectorAll: () => rows.filter(row => row.classList.contains('playing')),
      querySelector: query => rows.find(row => row.dataset.index === query.split('"')[1]),
    },
    appendTrackRow: (_, index) => { const row = element(); row.dataset.index = String(index); rows.push(row); },
    closeFormatModal: () => { modalOpen = false; },
    renderPlaylistTable: () => {},
    fetch: (...args) => fetcher(...args),
    AbortController, setTimeout, clearTimeout,
  });
  vm.runInContext('let DOWNLOAD_ENABLED = false;' + section, context);
  return {
    context, state, rows, header, formatPrefBadge, footer, fullscreen,
    setFetcher: value => { fetcher = value; },
    openModal: () => { modalOpen = true; },
    modalOpen: () => modalOpen,
  };
}

test('运行开关同步入口与列宽，关闭下载弹窗并保留当前曲目和原有高亮', () => {
  const ui = fixture();
  const track = { token: 'current' };
  ui.state.tracks = [track];
  ui.state.currentTrack = track;
  ui.state.currentTrackIndex = 0;
  ui.context.appendTrackRow(track, 0);
  ui.rows[0].classList.add('playing');
  ui.context.applyDownloadConfig(true);
  assert.equal(ui.formatPrefBadge.classList.contains('hidden'), false);
  assert.equal(ui.header.classList.contains('w-28'), true);
  assert.equal(ui.rows[0].classList.contains('playing'), true);
  const unchangedRow = ui.rows[0];
  ui.context.applyDownloadConfig(true);
  assert.equal(ui.rows[0], unchangedRow);
  ui.openModal();
  ui.context.applyDownloadConfig(false);
  assert.equal(ui.modalOpen(), false);
  assert.equal(ui.formatPrefBadge.classList.contains('hidden'), true);
  assert.equal(ui.header.classList.contains('w-20'), true);
  assert.equal(ui.rows[0].classList.contains('playing'), true);
  assert.equal(ui.state.currentTrack, track);
});

test('播放上一轮搜索歌曲时，配置变化不会误高亮新搜索结果的相同索引', () => {
  const ui = fixture();
  ui.state.tracks = [{ token: 'new-result' }];
  ui.state.currentTrack = { token: 'older-search' };
  ui.state.currentTrackIndex = 0;
  ui.context.appendTrackRow(ui.state.tracks[0], 0);
  ui.context.applyDownloadConfig(true);
  assert.equal(ui.rows[0].classList.contains('playing'), false);
});

test('播放器入口继续遵循歌单限制，异常配置请求会关闭下载', async () => {
  const ui = fixture();
  ui.state.currentTrack = { token: 'playlist', from_playlist: true };
  await ui.context.refreshDownloadConfig();
  assert.equal(ui.footer.classList.contains('hidden'), true);
  assert.equal(ui.fullscreen.classList.contains('hidden'), true);
  assert.equal(ui.formatPrefBadge.classList.contains('hidden'), false);
  ui.setFetcher(async () => { throw new Error('模拟断网'); });
  await ui.context.refreshDownloadConfig();
  assert.equal(ui.formatPrefBadge.classList.contains('hidden'), true);
});

test('配置请求尚未返回时不会堆叠轮询，后续请求能继续恢复入口', async () => {
  const ui = fixture();
  let resolve;
  let calls = 0;
  ui.setFetcher(() => { calls++; return new Promise(value => { resolve = value; }); });
  const first = ui.context.refreshDownloadConfig();
  await ui.context.refreshDownloadConfig();
  assert.equal(calls, 1);
  resolve({ ok: false });
  await first;
  assert.equal(ui.formatPrefBadge.classList.contains('hidden'), true);
  ui.setFetcher(async () => ({ ok: true, json: async () => ({ allow_download: true }) }));
  await ui.context.refreshDownloadConfig();
  assert.equal(ui.formatPrefBadge.classList.contains('hidden'), false);
});
