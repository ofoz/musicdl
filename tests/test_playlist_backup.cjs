const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const source = fs.readFileSync(path.join(__dirname, '../musicdl/web/static/app.js'), 'utf8');
// 直接执行前端的纯合并函数，不依赖 DOM，也不复制实现。
function productionFunction(name) {
  const start = source.indexOf(`function ${name}(`);
  assert.ok(start >= 0);
  return source.slice(start, source.indexOf('\n}', start) + 2);
}
const context = vm.createContext({});
vm.runInContext(productionFunction('trackFavKey') + '\n' + productionFunction('mergePlaylistBackup'), context);
const merge = context.mergePlaylistBackup;

test('同名平台与本地歌单并存、刷新跟随来源改名和删歌', () => {
  const lists = [{ name: '同名', tracks: [{ identifier: 'local' }] }];
  assert.equal(merge(lists, [{ name: '同名', source_key: 'one', tracks: [{ identifier: 'a' }] }, { name: '同名', source_key: 'two', tracks: [] }]), 2);
  assert.equal(lists.length, 3);
  assert.equal(merge(lists, [{ name: '平台新名字', source_key: 'one', tracks: [] }]), 0);
  assert.equal(lists.length, 3);
  assert.equal(lists[1].name, '平台新名字');
  assert.deepEqual(lists[1].tracks, []);
  assert.equal(lists[0].tracks[0].identifier, 'local');
});

test('旧本地备份继续合并，曲目按平台 ID 去重并保持顺序', () => {
  const lists = [{ name: '本地', tracks: [{ identifier: 'a', source: 'qq', song_name: '同名' }] }];
  merge(lists, [{ name: '本地', tracks: [{ identifier: 'a', source: 'qq' }, { identifier: 'b', source: 'qq', song_name: '同名' }, { identifier: 'b', source: 'qq' }] }]);
  assert.equal(lists[0].tracks.length, 2);
  assert.equal(lists[0].tracks[0].identifier, 'a');
  assert.equal(lists[0].tracks[1].identifier, 'b');
});

test('同一导入批次的重复来源不会新建重复卡片', () => {
  const lists = [];
  merge(lists, [{ name: '甲', source_key: 'same', tracks: [] }, { name: '乙', source_key: 'same', tracks: [] }, null, {}]);
  assert.equal(lists.length, 1);
  assert.equal(lists[0].name, '乙');
});
