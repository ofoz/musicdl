'use strict';
const { PNG } = require('pngjs');
const jsQR = require('../static/libs/jsQR.min.js');
const { qishuiAuthorize } = require('../static/account-handoff.js');

// 只解码本次上游返回的二维码，失败时保留扫码流程，不另建授权请求。
function qishuiQrAuthorize(image) {
  try {
    if (typeof image !== 'string' || image.length > 1400000 || !image.startsWith('data:image/png;base64,')) return null;
    const bytes = Buffer.from(image.slice('data:image/png;base64,'.length), 'base64');
    if (bytes.length < 24 || bytes.subarray(0, 8).toString('hex') !== '89504e470d0a1a0a') return null;
    const width = bytes.readUInt32BE(16), height = bytes.readUInt32BE(20);
    if (!width || !height || width > 2048 || height > 2048 || width * height > 1048576) return null;
    const png = PNG.sync.read(bytes);
    const result = jsQR(new Uint8ClampedArray(png.data), png.width, png.height);
    return qishuiAuthorize(result?.data);
  } catch (_) { return null; }
}
module.exports = { qishuiQrAuthorize };
