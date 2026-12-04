const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');

const root = path.resolve(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'musicdl/web/static/index.html'), 'utf8');
const app = fs.readFileSync(path.join(root, 'musicdl/web/static/app.js'), 'utf8');

function loadPlaylistManagement() {
  const start = app.indexOf("const PLAYLIST_SORT_KEY = 'soundflow_my_playlists_sort';");
  const end = app.indexOf('function renderMyPlaylistsCards()', start);
  assert.notEqual(start, -1, '找不到歌单管理控制器');
  assert.notEqual(end, -1, '找不到歌单列表渲染器');
  const storage = new Map();
  const sortSelect = { value: '', addEventListener(name, callback) { this[name] = callback; } };
  const clearButton = { addEventListener(name, callback) { this[name] = callback; } };
  const saved = [], events = [], messages = [];
  let confirmResult = false;
  const context = {
    document: { getElementById: id => id === 'myPlaylistsSortSelect' ? sortSelect : clearButton },
    localStorage: {
      getItem: key => storage.get(key) ?? null,
      setItem: (key, value) => storage.set(key, String(value)),
    },
    Intl, Set,
    confirm: () => confirmResult,
    getMyPlaylists: () => [
      { id: 'b', name: '歌单10', source: 'A 平台', tracks: [{}, {}] },
      { id: 'a', name: '歌单2', source: 'B 平台', tracks: [{}, {}, {}] },
      { id: 'c', name: '歌单1', source: 'A 平台', tracks: [{}] },
    ],
    saveMyPlaylists: list => { saved.push(list); return true; },
    showToast: message => messages.push(message),
    renderMyPlaylistsCards: () => events.push('render'),
    window: { dispatchEvent: event => events.push(event) },
    CustomEvent: class { constructor(type, options) { this.type = type; this.detail = options.detail; } },
  };
  vm.createContext(context);
  vm.runInContext(app.slice(start, end), context);
  return { context, storage, sortSelect, clearButton, saved, events, messages, setConfirm: value => { confirmResult = value; } };
}

test('歌单排序按选择生效、稳定排序且不改动原数组', () => {
  assert.match(html, /id="myPlaylistsSortSelect"/);
  const ui = loadPlaylistManagement();
  const playlists = ui.context.getMyPlaylists();
  ui.storage.set('soundflow_my_playlists_sort', 'name');
  assert.deepEqual(Array.from(ui.context.sortedMyPlaylists(playlists), playlist => playlist.id), ['c', 'a', 'b']);
  ui.storage.set('soundflow_my_playlists_sort', 'tracks');
  assert.deepEqual(Array.from(ui.context.sortedMyPlaylists(playlists), playlist => playlist.id), ['a', 'b', 'c']);
  ui.storage.set('soundflow_my_playlists_sort', 'source');
  assert.deepEqual(Array.from(ui.context.sortedMyPlaylists(playlists), playlist => playlist.id), ['b', 'c', 'a']);
  ui.storage.set('soundflow_my_playlists_sort', 'default');
  assert.deepEqual(Array.from(ui.context.sortedMyPlaylists(playlists), playlist => playlist.id), ['b', 'a', 'c']);
  assert.deepEqual(playlists.map(playlist => playlist.id), ['b', 'a', 'c']);
});

test('清除全部必须确认，确认后清空本地列表并刷新视图', () => {
  assert.match(html, /id="clearAllPlaylistsBtn"/);
  const ui = loadPlaylistManagement();
  ui.context.clearAllMyPlaylists();
  assert.equal(ui.saved.length, 0, '取消确认时不能删除');
  ui.setConfirm(true);
  ui.context.clearAllMyPlaylists();
  assert.deepEqual(Array.from(ui.saved[0]), []);
  assert.equal(ui.events.filter(event => event === 'render').length, 1);
  const event = ui.events.find(value => value && value.type === 'soundflow:playlists-cleared');
  assert.ok(event);
  assert.equal(typeof event.detail.clearedAt, 'number');
  assert.match(ui.messages.at(-1), /3 张歌单/);
});
