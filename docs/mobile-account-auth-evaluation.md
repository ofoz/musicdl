# 手机网页同机授权验证

> 日期与范围说明：下文 2026-12-01 / 02 的评估、外部链接及测试数属于历史证据，主要描述手机网页；不作为当前外部 App 或接口可用性保证。2026-12-07 已有独立 SwiftUI iOS 客户端，其登录面板不提供保存二维码、刷新已同步或恢复快照按钮，详见 [iOS 说明](ios.md)。当前构建及待验收项见[文档核对记录](documentation-audit.md)。

手机与平板网页显示「手机 App 登录」；电脑网页只提供二维码登录。Android 原生客户端另有平台账号同步入口，本文记录的是网页在 Android 手机/平板或 iPhone/iPad 浏览器中的同机授权流程。

日期：2026-12-01。范围：网易云音乐、QQ 音乐；先验证入口，不修改现有登录协议及用户账号状态。

## 结论

尚未验证出可以交付的“普通手机浏览器 → 音乐 App 确认 → 原网页取得登录凭据”完整链路。QQ 音乐已找到与当前二维码对应的官方授权页面，是下一步真机验证的优先方向。网易云已确认二维码内容，但未确认对应的 App 授权路由。当前继续保留扫码入口，不把打开 App 首页或打开普通登录网页视为授权成功。

上述为 2026-12-01 初次评估结论。2026-12-02 按用户要求增加试用入口，实现在下文记录；QQ 音乐随后由用户反馈在自己的手机上通过 App 授权成功，其他平台及设备仍需验证。

这不是平台明确禁止同机授权的结论；缺少的是可确认的唤起路由和安装官方 App 后的端到端验证。

## 已执行的检查

| 平台 | 已确认的事实 | 尚未确认的部分 |
| --- | --- | --- |
| 网易云 | 当前固定依赖 `@neteasecloudmusicapienhanced/api` 4.41.1 的 `module/login_qr_create.js` 生成 `https://music.163.com/login?codekey=<临时键>`；现有适配器使用同一临时键轮询登录结果 | 访问该 HTTPS 地址能否从普通手机浏览器进入 App 的本次登录确认；支持的自定义协议或 Universal Link；确认后是否可由本站原会话领取凭据 |
| QQ 音乐 | 使用当前固定依赖 `@yakult-green-tea/qq-music-api` 3.3.5，在独立临时内存实例申请并解码真实 `qqmusic` 通道二维码：内容为 `https://c6.y.qq.com/base/fcgi-bin/u?__=<临时值>`，HTTP 跳转到 `https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=<临时值>`，返回 200 | 从浏览器携带同一授权页进入 QQ 音乐 App 的可靠方式；App 内确认后本站 MQTT/轮询能否收到授权；Android/iOS 与内置浏览器差异 |

QQ 探测实例未使用状态库，不使用现有用户账号凭据。探测结束调用取消并结束独立进程；未扫码、未生成已登录会话，未保存歌单。报告仅记录域名、路径和参数名，不记录可使用的二维码或临时登录值。

另外读取了上述 QQ 官方授权页实际引用的页面脚本及 `music-react-2.3.0.min.js`。授权页依据 QQ 音乐、QQ、微信等运行环境选择处理方式；SDK 存在打开 App 和打开 App 内网页的能力。存在这些能力，仍不能证明从本站传递二维码授权页即可完成登录，也不能用官方 SDK 中的通用 scheme 拼一个未经验证的登录按钮。

读取网易云 `/login`、`/m/login` 页面及移动页面实际引用的脚本，未据此确认携带 `codekey` 的同机授权路由。移动站的普通登录页和播放、歌手等资源唤起能力不能代替账号授权协议。

通过 ADB 确认连接的测试手机为 Android 10；包管理器未发现 `com.tencent.qqmusic`、`com.netease.cloudmusic`。因此尚未进行安装这两个 App 后的唤起、确认与返回网页验证，不将源码检查或 HTTP 200 标记为真机登录成功。

## 后续接入的验收条件

1. 优先在已安装 QQ 音乐且已登录的手机中，验证官方授权页能否通过有依据的 App 路由打开；保留本站同一次二维码会话。网易云需要先确认对应路由。
2. 确认 App 展示的是本次登录确认页，并且使用用户选择的账号。只有本站原会话轮询取得 `connected`、随后读取目录成功，才判定登录完成。
3. 手机浏览器切到后台再回来时，继续原会话，检查过期时间并立即查询；避免重复创建二维码、并发轮询及后台任务丢失。成功后自动读取目录，用户无需再扫码。
4. 分别测试 Android Chrome、iOS Safari；微信/QQ 内置浏览器受限时提供系统浏览器提示。App 未安装、用户取消、二维码过期和平台拒绝时保留二维码及清晰提示，不将网页失去焦点当作成功。
5. 测试切换平台、取消后确认、重复点击与更换账号，确保迟到授权不能覆盖当前账号；唤起链接不得包含已登录 Cookie 或长期凭据。

官方 OAuth/SSO 是另一条接入路线，需要另行确认应用申请资格和自建、收藏歌单的读取权限；不能将 QQ 通用身份登录直接等同于 QQ 音乐曲库授权。

## 主要证据入口

- 当前适配器：`musicdl/web/account_gateway/providers.cjs` 的 `Netease.start()`、`QQ.start()` 与 `poll()`。
- 网易云固定依赖：`@neteasecloudmusicapienhanced/api/module/login_qr_create.js`。
- QQ 固定依赖：`@yakult-green-tea/qq-music-api/dist/src/services/auth/bootstrap.js`、`qrService.js`、`qrDrivers.js`。
- QQ 上游文档：<https://github.com/yakult-green-tea/qq-music-api/blob/main/docs/README.md>（上游当前文档仅供对照，运行行为以固定依赖为准）。
- QQ 官方授权页：<https://y.qq.com/m/client/qr_code_login/authorize.html>（实际请求携带探测二维码的临时参数，此处省略）。
- 网易云二维码目标：<https://music.163.com/login>（实际二维码携带临时 `codekey`，此处省略）。

## 2026-12-02：已实现的手机登录入口

- QQ 官方授权页引用的 `https://y.qq.com/lib/commercial/h5/music-react-2.3.0.min.js` 中，`client.open('ui', 'openUrl', {url})` 的外部唤起格式为 `qqmusic://qq.com/ui/openUrl?p=<编码后的 JSON>`，参数含 `url` 和 `_from_outside: '1'`。项目独立实现该链接编码，不加载或复制官方完整 SDK。
- QQ 适配器在同一次 `createQr` 后，从固定库会话的 `qrcodeId` 构造官方确认页。只对 `qqmusic` 通道返回该临时地址；不返回完整内部会话、不创建第二张二维码。前端严格校验 HTTPS 来源、路径和唯一 `qrcode_id`，不接受任意外部网页或额外跳转参数。
- 新增「手机 App 登录」准备入口，生成二维码后显示真实链接「打开 QQ 音乐授权（试用）」。使用第二次明确点击唤起，避免网络请求后丢失浏览器用户激活。打开 App 不代表已授权，只有原轮询返回 `connected` 才读取目录。
- 网易云按钮只打开 `orpheus://`，文案明确要求保存二维码后从 App 相册扫码，不构造未经确认的登录 scheme。保存使用浏览器下载链接，未成功存入相册时提示长按保存或截屏。QQ 同样保留保存入口。
- 网页重新可见、聚焦、从历史恢复时立即检查当前二维码；查询中禁止重入，成功、过期或取消后停止。切换平台、切换 QQ 登录通道撤销旧入口，迟到授权不能更新面板。
- 未安装目标 App 的测试设备限制仍然存在，初次开发时未验证 App 内确认；随后用户已反馈 QQ 音乐在其手机成功，其他设备仍需验证。网易云相册识别亦需实测。
- 自动化：Python 30 项、Node 34 项通过（含新增 8 项：后端会话标识契约 1 项、链接校验 3 项、真实界面脚本生命周期 4 项）；JS 语法及差异检查通过。


## 2026-12-02：酷狗试用入口与 QQ 手机反馈

QQ 音乐已由用户在自己的手机上验证 App 授权登录成功。此结果限于该设备及当时的 App 版本，其他 Android/iOS 版本与内置浏览器仍需验证。

酷狗标准版二维码对应的官方确认页为 https://h5.kugou.com/apps/loginQRCode/html/index.html ，参数 qrcode 携带本次临时键。读取实际页面脚本，确认其调用 openKugouApp，参数依次为字符串 303、数字 9、数字 0、包含 url 与 title 的对象。引用的官方脚本 https://staticssl.kugou.com/common/js/min/npm/openKugouApp.min.0.9.24.js 将参数组织为 cmd、jsonStr、type、action，其中 jsonStr 是对象；整体 JSON 经 URI 编码后拼到 Android 的 kugou://start.weixin? 或 iOS 的 kugouurl://start.weixin?。项目仅独立实现对应编码。

后端用本次生成二维码的同一个临时键构造确认页；前端限制官方 HTTPS 来源、路径及唯一非空参数。手机端增加「打开酷狗音乐授权（试用）」，保留保存二维码与相册识别说明，返回网页继续原会话。切换平台、取消及过期沿用已有撤销规则。实际 App 内确认和完整歌单同步尚待用户手机验收。

汽水已增加抖音 App 直接授权试用入口；网易云继续提供保存二维码后打开 App 从相册识别的流程。


## 2026-12-02：汽水抖音 App 授权试用入口

汽水上游二维码接口返回的 PNG 中包含 `aweme://authorizedy` 链接。项目只解码当前二维码，严格校验固定抖音协议、主机 `authorizedy`、固定 `client_key`、`source=pc_auth`、`not_skip_confirm=true`、`qr_source_aid=0`、汽水所需授权范围，以及本次二维码的临时 `token`。校验失败时不生成 App 按钮，继续保留普通扫码流程。

Android 使用 Intent 将同一二维码的 `aweme://authorizedy` 链接交给抖音，入口标记为试用，仍需 Android 真机确认；确认后回原网页继续原轮询会话。当时的 iPhone 网页入口先尝试将同一二维码的 `aweme://authorizedy` 授权链接交给抖音，未能唤起时回退到 `https://www.douyin.com/` Universal Link；原生唤起和授权结果仍需真机确认，因此保留保存二维码后在抖音扫一扫中从相册识别的备用方式。两端均保留二维码，取消、切换、过期及回前台防重入规则不变。来源：<https://www.douyin.com/.well-known/apple-app-site-association>（2026-12-02 核查）。

已覆盖二维码解码、恶意或非汽水链接拒绝、Android Intent 链接、iPhone 相册扫码提示和 UI 回前台读取目录测试。实际 Android App 内确认及两端完整歌单同步仍待用户手机验收。

## Android 原生客户端

原生账号面板复用 `/api/accounts` 会话、二维码轮询、歌单目录及同步任务接口，支持网易云、QQ 音乐、酷狗和汽水。登录后自动读取目录，默认勾选当前平台目录中的歌单，用户可调整选择并查看同步进度；平台歌单按来源键写入本机。本站设备会话由 Android Keystore 加密保存。原生端 QQ、酷狗和汽水链接经过平台来源及参数校验后再交给 Android Intent；打开 App 不代表登录成功，仍以原二维码会话返回 `connected` 并成功读取目录为准。

本机未安装完整 Android SDK，APK 构建和 Kotlin 编译由仓库 GitHub Actions 负责；实际 App 唤起、扫码和完整歌单同步仍需真机验收。
