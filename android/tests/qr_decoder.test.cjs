const { test } = require('node:test');
const assert = require('node:assert/strict');
globalThis.jsQR = require('../app/src/main/assets/jsQR.min.js');
const { decodeLuminance } = require('../app/src/main/assets/qr_decoder.js');
const fixture = require('./sync-qr.json');

test('网页同款解码器识别旋转、反色及带行外背景的二维码', () => {
  const width = 640, height = 480, scale = 7, size = fixture.rows.length;
  for (const inverted of [false, true]) {
    for (let angle = 0; angle < 4; angle++) {
      const y = Buffer.alloc(width * height, inverted ? 0 : 255);
      for (let row = 0; row < size; row++) for (let col = 0; col < size; col++) {
        let x = col, v = row;
        for (let i = 0; i < angle; i++) [x, v] = [size - 1 - v, x];
        const black = fixture.rows[row][col] === '1';
        const value = black !== inverted ? 0 : 255;
        for (let dy = 0; dy < scale; dy++) {
          const start = (60 + v * scale + dy) * width + 100 + x * scale;
          y.fill(value, start, start + scale);
        }
      }
      assert.equal(decodeLuminance(y.toString('base64'), width, height), fixture.text);
    }
  }
});

test('空帧无结果且错误尺寸不能进入解码器', () => {
  assert.equal(decodeLuminance(Buffer.alloc(100 * 100).toString('base64'), 100, 100), null);
  assert.throws(() => decodeLuminance('', 1280, 720));
  assert.throws(() => decodeLuminance('', -1, 0));
});
