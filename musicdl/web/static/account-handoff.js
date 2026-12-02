/* 同机登录链接只携带当前二维码的临时标识，不包含账号凭据。 */
(function (root) {
  'use strict';
  function build(platform, qr, channel = 'qqmusic', ua = '') {
    if (platform === 'netease') return { url: 'orpheus://', direct: false, label: '打开网易云 App', hint: '请先保存下方二维码，或截屏。在网易云 App 的扫一扫中选择相册，识别这张二维码并确认，再返回此网页。' };
    if (!['qq', 'kugou'].includes(platform) || (platform === 'qq' && channel !== 'qqmusic')) return null;
    let url;
    try { url = new URL(qr.app_authorize_url); } catch (_) { return null; }
    const kugou = platform === 'kugou', key = kugou ? 'qrcode' : 'qrcode_id';
    if (url.origin !== (kugou ? 'https://h5.kugou.com' : 'https://y.qq.com') || url.username || url.password || url.hash
      || url.pathname !== (kugou ? '/apps/loginQRCode/html/index.html' : '/m/client/qr_code_login/authorize.html')
      || [...url.searchParams.keys()].join(',') !== key
      || !url.searchParams.get(key) || url.searchParams.get(key).length > 1024) return null;
    if (kugou) {
      // 官方确认页调用 openKugouApp('303', 9, 0, {url, title})。
      const payload = { cmd: '303', jsonStr: { url: url.href, title: '扫码结果' }, type: 9, action: 0 };
      const scheme = /iPhone|iPad|iPod/i.test(ua) ? 'kugouurl' : 'kugou';
      return { url: scheme + '://start.weixin?' + encodeURIComponent(JSON.stringify(payload)), direct: true, label: '打开酷狗音乐授权（试用）', hint: '请在酷狗音乐标准版 App 内确认，再手动返回此网页。此入口仍需手机验证；若无法进入确认页，请保存二维码，在 App 的扫一扫中尝试从相册识别。' };
    }
    // 与官方 music-react SDK 的 client.open('ui', 'openUrl', {url}) 编码一致。
    const params = { url: url.href, _from_outside: '1' };
    return { url: 'qqmusic://qq.com/ui/openUrl?p=' + encodeURIComponent(JSON.stringify(params)), direct: true, label: '打开 QQ 音乐授权（试用）', hint: '请在 QQ 音乐 App 内确认，然后手动返回此网页。此入口仍需手机验证；如果只打开首页或无法确认，请保存二维码，在 App 的扫一扫中尝试从相册识别。' };
  }
  function mobile(ua) { return /Android|iPhone|iPad|iPod/i.test(ua); }
  function embedded(ua) { return /MicroMessenger/i.test(ua) || ua.includes(' QQ/'); }
  const api = { build, mobile, embedded };
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.SoundFlowAccountHandoff = api;
})(typeof window === 'object' ? window : globalThis);
