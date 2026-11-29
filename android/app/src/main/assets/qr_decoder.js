/* 与网页端共用 jsQR，直接使用相机亮度数据，避免 JPEG 再压缩破坏码点。 */
(function (root) {
  'use strict';
  function decodeLuminance(base64, width, height) {
    if (!Number.isInteger(width) || !Number.isInteger(height) || width <= 0 || height <= 0 || width * height > 4000000) {
      throw new Error('无效的图像尺寸');
    }
    var bytes = atob(base64);
    if (bytes.length !== width * height) throw new Error('亮度数据长度不匹配');
    var rgba = new Uint8ClampedArray(width * height * 4);
    for (var i = 0; i < bytes.length; i++) {
      var value = bytes.charCodeAt(i);
      rgba[i * 4] = value;
      rgba[i * 4 + 1] = value;
      rgba[i * 4 + 2] = value;
      rgba[i * 4 + 3] = 255;
    }
    // 网页原先 dontInvert 只扫黑码白底；客户端同时兼容深色反色二维码。
    var result = root.jsQR(rgba, width, height, { inversionAttempts: 'attemptBoth' });
    return result && result.data ? result.data : null;
  }
  root.decodeLuminance = decodeLuminance;
  if (typeof module === 'object' && module.exports) module.exports = { decodeLuminance: decodeLuminance };
})(typeof globalThis !== 'undefined' ? globalThis : window);
