const { test } = require('node:test');
const assert = require('node:assert/strict');
const { playablePlaylists, randomIndex, resolveSource, displayDeck } = require('../musicdl/web/static/random-playlist.js');

const ready = { id: 'mine', status: 'ready', tracks: [{ song_name: '歌名' }] };

test('默认选我的歌单；空、解析中、失败歌单自动回退平台，主动选平台始终独立', () => {
  assert.equal(resolveSource(undefined, [ready]), 'mine');
  assert.equal(resolveSource('mine', [ready]), 'mine');
  assert.equal(resolveSource('platform', [ready]), 'platform');
  for (const list of [[], null, {}, [null], [{ tracks: [] }], [{ tracks: [null] }],
    [{ ...ready, status: 'parsing' }], [{ ...ready, status: 'error' }]]) {
    assert.equal(resolveSource('mine', list), 'platform');
  }
  assert.deepEqual(playablePlaylists([null, ready, { ...ready, status: 'error' }]), [ready]);
});

test('随机取值拒绝取模偏差，边界合法，单歌单始终抽中', () => {
  const values = [0xffffffff, 2];
  const crypto = { getRandomValues: array => { array[0] = values.shift(); } };
  assert.equal(randomIndex(3, crypto), 2);
  assert.equal(values.length, 0);
  assert.equal(randomIndex(1, { getRandomValues: a => { a[0] = 100; } }), 0);
  assert.throws(() => randomIndex(0));
});

test('展示数量受控，完整池尾部的中奖歌单也能展示，输入不被改动', () => {
  const pool = Array.from({ length: 100 }, (_, id) => ({ id }));
  const before = pool.slice();
  const winner = pool[99];
  const deck = displayDeck(pool, winner, 18, () => 0);
  assert.equal(deck.length, 18);
  assert.equal(new Set(deck).size, 18);
  assert.ok(deck.includes(winner));
  assert.deepEqual(pool, before);
  assert.deepEqual(displayDeck([winner], winner, 18, () => 0), [winner]);
});
