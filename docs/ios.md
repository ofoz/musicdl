# iOS 开发、安装与现有限制

核对日期：2026-12-07；适用分支：`feature/android-apk`。本文区分代码已实现、构建通过和真机验收，不表示 iOS 已与 Android 完全一致。

## 工程与构建

- 原生工程：[ios/Package.swift](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/Package.swift)，SwiftUI + AVPlayer，最低 iOS 17。
- 版本：[Info.plist](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/Info.plist) 为 `1.1.0`、构建号 `13`；[xtool.yml](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/xtool.yml) 的包名为 `fun.dbas.soundflow`。
- 服务地址：[SoundFlowAPI.swift](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/Sources/SoundFlow/SoundFlowAPI.swift) 的 `baseURL`，当前为 `https://music.dbas.fun`；界面没有服务器地址设置。
- 已在本机使用 Swift 6.4.3、xtool 1.24.0 和已导入的 iOS SDK 成功构建。仓库不分发 Xcode 或 SDK；新环境须自行准备工具链并导入 SDK，脚本不会自动安装这些依赖。

在仓库根目录执行：

```bash
SOUNDFLOW_IOS_OUTPUT_DIR="$PWD/ios/xtool" bash ios/build-ipa.sh
```

[build-ipa.sh](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/build-ipa.sh) 先调用 `xtool dev build --configuration release --ipa`，再用 [package_ipa.py](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/package_ipa.py) 补入并检查 16 个图标。以上命令得到 `ios/xtool/SoundFlow-unsigned.ipa`；未设置 `SOUNDFLOW_IOS_OUTPUT_DIR` 时，脚本默认写入 `/data/soundflow-ios/build/SoundFlow-unsigned.ipa`。

IPA 需要另行签名后安装。当前没有 iOS CI 或 GitHub Release 自动发布流程。签名工具能否保留现有数据取决于应用身份、签名和安装方式，不能保证换签名覆盖安装始终保留数据；卸载前导出 JSON 备份。

## 代码已实现的能力

| 功能 | 当前入口与行为 |
| --- | --- |
| 搜索与榜单 | 多音源 SSE 搜索、榜单平台选择与刷新、曲目播放 |
| 本地歌单 | 「歌单 → 导入与管理」内导入链接、平台账号、同步及 JSON 备份；空歌单库仅保留管理入口和空状态提示 |
| 账号同步 | 网易云、QQ、酷狗、汽水共用后端账号接口，勾选目录后同步到本机；登录面板不显示保存二维码、刷新已同步、恢复服务端快照按钮 |
| 同机授权 | 按平台打开授权链接或 App 入口，回前台继续原会话；汽水提示截图后在抖音扫一扫登录，打开 App 本身不等于授权成功 |
| 随机歌单 | 全屏，默认我的歌单；本地创建、链接导入及平台同步歌单都可抽取，仅无可用歌单时回退网络 |
| 抽取与播放 | 先从完整来源池选定结果，再准备最多 36 张展示卡；约 3 秒翻牌后居中放大，动画期间激活曲目并解析首曲，网络较慢时仍需等待 |
| 播放器 | 队列、切歌、模式、音量、进度、歌词、后台音频、控制中心及锁屏元数据和封面 |
| 数据传递 | 在线生成六位码及同步链接二维码、倒计时、六位码 / 链接导入、相机及图片识码、JSON 导入导出、SF1 离线二维码 |
| 下载 | 由 `/api/config` 控制显隐，向 `/api/download/prepare` 申请 HTTPS 直链，客户端直接下载至应用 Documents/SoundFlow |

## 已知差异与待修复项

1. **重复同步采用合并。** [AppModel.addPlaylist](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/Sources/SoundFlow/AppModel.swift) 保留原有曲目，再按曲目 ID 合并新增曲目；平台镜像的名称等元数据更新，但不会按最新快照删除旧曲目或完全恢复新顺序。服务端、网页及 Android 的平台镜像整体替换规则不能直接套用于 iOS。
2. **设备会话实现不同。** iOS 使用 URLSession Cookie 存储设备会话，并把 CSRF 值保存到 UserDefaults；没有实现 Android 的 Keystore 会话封装，也未实现 Keychain 方案。音乐平台原始凭据仍由服务端保存，不传进歌单备份。
3. **下载恢复与 Android 不同。** 当前使用 `URLSession.shared`，重开应用会把未完成记录重新排队；不是 Android 的系统下载管理器 / WorkManager，也不是 iOS 后台 URLSession，不能承诺应用被系统挂起或结束后仍持续下载。
4. **跨端视觉及全部功能尚未完成统一验收。** 构建成功不代表控制中心封面、相机速度、各平台授权或所有设备外观都通过真机测试。

## build 13 在线同步码修复及验证

[后端 sync.py](https://github.com/ofoz/musicdl/blob/feature/android-apk/musicdl/web/sync.py) 返回 `sync_code`、`sync_url` 和 `expires_in`，旧版 iOS 重复定义的响应类型按 `code`、`url` 解码，导致生成失败。现在 `SoundFlowAPI.createSync` 直接使用生产模型 `SyncCreateResponse`，通过 `CodingKeys` 映射真实字段，界面继续使用原有同步码、二维码及截止时间逻辑；无需改动后端。

在已安装项目 Python 依赖、Swift 6 编译器的仓库根目录运行：

```bash
python -m unittest discover -s tests -p test_ios_sync_contract.py -v
```

该检查通过 Flask 测试客户端生成真实响应，再编译生产 `Models.swift` 和 `ios/Tests/SyncCreateRegression.swift` 解码；覆盖前导零 `000007`、完整链接、900 / 137 秒有效期及缺失必填字段。无 Swift 编译器时会明确跳过，不能算作验证通过。测试不访问网络、平台账号或真实歌单。

build 13 的 release IPA 已通过构建、ZIP 完整性、包名、版本、Mach-O 可执行文件及 16 个图标检查；尚未完成 iPhone 签名安装验收。安装后应实际生成码，核对显示、倒计时和另一设备导入。

## build 12 修复及验证

此前抽取池要求 `sourceKey` 为空，错误排除了 QQ、汽水等平台镜像。现在使用 [Playlist.isPlayableForDraw](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/Sources/SoundFlow/Models.swift)：状态为 `ready` 或旧版空状态，且至少有一首非空白曲名；不再按平台来源排除。抽取开始时固定一次本机歌单池，保证来源判断和实际抽签使用同一份数据。此修复只涉及客户端，无需更新服务器。

回归命令使用生产模型，测试中只替代不参与测试的网络 URL 类型依赖；不会发起平台账号请求：

```bash
test_dir="$(mktemp -d)"
swiftc -swift-version 6 ios/Sources/SoundFlow/Models.swift \
  ios/Tests/PlaylistDrawRegression.swift -o "$test_dir/playlist-draw-regression"
"$test_dir/playlist-draw-regression"
```

本轮已通过 QQ / 汽水镜像、本地与同步混合、旧状态、空歌单、解析中、失败状态、空白及混合曲目的筛选回归；release IPA 构建、ZIP 完整性、包名、版本、可执行文件及图标检查通过。build 12 尚未完成 iPhone 签名安装后的真机验收。
