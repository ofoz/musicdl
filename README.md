# SoundFlow · 听歌站

在浏览器、Android 或 iPhone 上搜索音乐、播放歌曲，并把不同平台的歌单整理到同一个地方。

SoundFlow 基于 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) 的音源内核开发，提供 Web 播放界面、平台账号歌单同步、Kotlin / Compose 原生 Android 客户端和 SwiftUI 原生 iOS 客户端。搜索、曲目解析、歌词和账号协议由服务端处理，客户端负责交互、播放和保存本地歌单。iOS 仍在与 Android 对齐，已知差异见 [iOS 说明](docs/ios.md)。

[访问听歌站](https://music.dbas.fun/) · [获取 APK](https://github.com/ofoz/musicdl/actions/workflows/build-apk.yml) · [iOS 构建与安装](#ios-ipa) · [反馈问题](https://github.com/ofoz/musicdl/issues)

## 选择分支

| 分支 | 包含的功能 | 适用场景 |
| --- | --- | --- |
| [`feature/android-apk`](https://github.com/ofoz/musicdl/tree/feature/android-apk)（本文） | Web、Android / iOS 原生客户端、四平台账号歌单同步、首页榜单 | 部署三端共用服务、开发原生客户端 |
| [`main`](https://github.com/ofoz/musicdl/tree/main) | 以该分支自己的 README 和代码为准 | 本文命令及版本说明不用于 main |

**Android 和 iOS 都需要连接 SoundFlow 后端。** APK / IPA 内没有打包 Python、Flask 或 Node 服务，也不提供完整的脱离后端运行能力。在线搜索和播放还需要访问音乐平台及其音频 CDN。本文按 2026-12-07 的代码核对；构建、真机验证和现有限制分别见[文档核对记录](docs/documentation-audit.md)。

## 可以做什么

- **找歌与播放**：多音源并发搜索，结果陆续显示；支持播放队列、上一首/下一首、进度拖动、封面与滚动歌词。
- **浏览榜单**：默认提供 QQ 音乐、网易云榜单；服务器可按网络条件启用酷狗榜单。
- **随机歌单**：三端均支持「我的歌单 / 网络歌单」，默认我的歌单，包含已同步的平台歌单；没有可播放歌单时自动使用网络公开精选。Android / iOS 使用全屏平铺翻牌，最多准备 36 张展示卡，约 3 秒后揭晓，选中的卡牌居中放大；网页保留自己的抽取界面。音频在动画期间开始准备，实际起播仍受网络影响。
- **整理歌单**：导入网易云或 QQ 歌单链接，收藏歌曲，创建和管理本地歌单。
- **连接音乐账号**：扫码读取网易云、QQ 音乐、酷狗和汽水的自建、收藏及喜欢歌单，选择后保存到当前设备。
- **跨设备传递**：使用六位同步码、同步链接、JSON 备份或 SF1 离线二维码传递歌单。iOS build 13 已修复在线生成响应解码，保留六位码前导零，并按服务器有效期倒计时；验证范围见 [iOS 说明](docs/ios.md)。
- **手机收听**：网页适配手机和平板；Android 使用 Compose 与 Media3，iOS 使用 SwiftUI 与 AVPlayer，两端均实现后台播放和系统媒体控制。

下载功能默认关闭。播放权限、曲目完整性和音源可用性受音乐平台接口及账号权限影响，导入一张歌单不代表其中每首歌都能播放。

### 搜索音源与账号同步

两者是不同的能力：能搜索某个平台，不代表已经接入该平台的账号。

| 类型 | 当前范围 |
| --- | --- |
| 默认搜索音源 | 网易云、QQ 音乐、酷我、酷狗、咪咕、波点 |
| 可选搜索音源 | 汽水、MyFreeMP3、歌曲宝、GDStudio、Jamendo、SoundCloud |
| 账号歌单同步 | 网易云、QQ 音乐、酷狗、汽水 |
| 默认首页榜单 | QQ 音乐、网易云 |

完整的 Python 客户端实现见 [musicdl/modules](musicdl/modules/)，Web 音源列表以 [server.py](musicdl/web/server.py) 中的 `SUPPORTED_SOURCES` 为准。

## 启动服务

### Docker Compose

在安装了 Git、Docker 和 Docker Compose 的主机上执行：

```bash
git clone --branch feature/android-apk https://github.com/ofoz/musicdl.git
cd musicdl
```

启动前修改 [docker-compose.yml](docker-compose.yml) 中的 `SOUNDFLOW_PUBLIC_ORIGIN`，使其与浏览器实际访问来源一致：本机测试填写 `http://127.0.0.1:5050`，部署填写自己的 HTTPS 域名。来源包含协议和端口，不包含路径。

```bash
docker compose up -d --build musicdl
docker compose ps
docker compose logs --tail=100 musicdl
```

本机打开 [http://127.0.0.1:5050](http://127.0.0.1:5050)。默认端口映射为 `127.0.0.1:5050:5050`，公网访问需配置反向代理。

容器会使用以下宿主机目录：

| 目录 | 内容 |
| --- | --- |
| `downloads/` | 曲目注册缓存及启用下载后的音频文件 |
| `.account-state/` | 平台加密凭据、设备会话、同步快照和密钥 |
| `musicdl/web/static/` | 只读挂载的网页文件，修改后可刷新页面加载 |

Docker 镜像会安装 Python 依赖及账号协议的固定版本 Node 依赖，前端不需要打包。

### Linux 本地运行

推荐使用 Python 3.11；账号同步需要 Node 24 及 npm。仓库 Python 依赖包含 `nodejs-wheel`，也可通过 `SOUNDFLOW_NODE` 指定现有 Node 24 可执行文件。

```bash
git clone --branch feature/android-apk https://github.com/ofoz/musicdl.git
cd musicdl
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
python -m pip install -e .
node --version
npm ci --prefix musicdl/web/account_gateway --omit=dev --ignore-scripts --no-audit --no-fund
export SOUNDFLOW_ACCOUNT_STATE="$PWD/.account-state"
python -m musicdl.web --host 127.0.0.1 --port 5050 --no-browser
```

`node --version` 应为 `v24.x`。`musicdl-web` 与 `python -m musicdl.web` 使用同一入口。虚拟环境应在当前操作系统创建，不能复用 Windows 的虚拟环境目录。

### 手机局域网测试

电脑和手机连接同一局域网。停止原本地服务后，从已激活的 Python 环境启动：

```bash
# 将地址替换为电脑实际的局域网 IP。
export SOUNDFLOW_PUBLIC_ORIGIN=http://192.168.1.100:5050
export SOUNDFLOW_ACCOUNT_INSECURE_COOKIE=1
python -m musicdl.web --host 0.0.0.0 --port 5050 --no-browser
```

手机打开 `http://192.168.1.100:5050`。电脑防火墙需允许局域网访问该端口。`SOUNDFLOW_ACCOUNT_INSECURE_COOKIE=1` 仅用于 HTTP 调试，线上通过 HTTPS 使用默认安全 Cookie。

Docker 局域网测试需同时调整 Compose 的端口映射为 `5050:5050`，并设置相同的访问来源和调试 Cookie 环境变量，再重建容器。

## 登录平台并同步歌单

网页进入「我的歌单 → 导入与管理 → 连接音乐账号」，Android / iOS 进入「歌单 → 导入与管理 → 平台账号同步」。选择平台，申请二维码，在对应官方 App 中确认，读取目录后勾选歌单并同步。

| 平台 | 授权使用的 App | 读取范围 |
| --- | --- | --- |
| 网易云音乐 | 网易云音乐 | 自建、收藏、我喜欢 |
| QQ 音乐 | QQ 音乐；网页另有 QQ / 微信通道 | 自建、收藏、我喜欢 |
| 酷狗音乐 | 酷狗音乐标准版 | 自建、收藏、我喜欢；过滤收藏专辑 |
| 汽水音乐 | 抖音 | 该抖音账号对应汽水曲库的自建、收藏、我喜欢 |

电脑网页提供二维码登录；手机、平板网页及 Android / iOS 客户端按平台提供 App 唤起入口。部分通道需要从官方 App 的扫一扫中选择二维码图片；完成后返回 SoundFlow 继续查询当前登录会话。iOS 登录面板不提供「保存二维码」按钮，汽水明确提示截图后到抖音扫码。App 唤起能力受系统、浏览器及官方 App 版本影响，二维码登录仍然保留。

QQ 音乐的手机 App 授权已有用户实测成功记录；QQ、汽水有真实账号目录读取记录。其他平台、私密歌单和完整曲目数量仍需结合实际账号验收。测试详情见[账号同步验收记录](docs/account-sync-validation.md)与[手机授权说明](docs/mobile-account-auth-evaluation.md)。

### 再次同步如何处理变化

平台账号同步是单向读取。同一张平台歌单按“平台 + 账号 + 原歌单 ID”识别，网页中的平台歌单作为只读镜像保存，本地收藏独立管理。

| 音乐平台上的变化 | SoundFlow 的处理 |
| --- | --- |
| 歌单改名、增删歌曲、调整顺序 | 服务端、网页及 Android 用最新完整结果替换；iOS 目前保留旧曲目并合并新增，尚未对齐删除和重排 |
| 新建或新收藏歌单 | 重新读取目录，选择新增歌单后同步 |
| 删除整张歌单或取消收藏 | 保留上次保存的副本，不自动删除本地歌单 |
| 网络中断、分页异常或数据不完整 | 失败的歌单保留旧副本，其他成功读取的歌单可更新 |
| 退出平台账号 | 清除对应登录凭据，保留已同步歌单 |

网页和 Android 的「刷新已同步」更新已收录歌单，新歌单需重新勾选；iOS 不展示该按钮，也不展示「恢复服务端快照」，需读取目录后重新选择同步。当前没有定时自动同步，也不会将本地修改写回音乐平台。详细规则见[账号同步说明](docs/account-sync.md)。

## Android APK

Android 工程位于 [android/](android/)，使用 Kotlin、Jetpack Compose、Media3 和 OkHttp，最低系统版本为 Android 7.0（API 24）。当前版本号以 [app/build.gradle](android/app/build.gradle) 为准。

当前配置为 **2.7.0 / versionCode 23**。支持随机歌单抽卡与音效、收藏及本地歌单管理、后台导入、双向同步码和 JSON 备份、扫码及图片识别、播放模式和队列、音量、日夜主题及受服务器配置控制的原始音频下载。完整入口见 [网页与安卓功能对照](docs/android-web-parity.md)。

**APK 只在 GitHub Actions 构建。禁止在本机运行生成 APK 的 Gradle 任务，也不要为本机构建安装或配置 Android SDK。**

1. 打开 [Build Android APK](https://github.com/ofoz/musicdl/actions/workflows/build-apk.yml)。
2. 选择 `feature/android-apk` 分支对应的运行，分别检查 `build` 和 `device-tests`；`build` 成功才有 APK，不能据此认定设备测试也通过。需要重新构建时，通过 **Run workflow** 选择该分支。
3. 下载 `SoundFlow-debug-apk` artifact，解压得到 `app-debug.apk`。
4. 在手机安装；已连接 ADB 时可执行：

```bash
adb devices -l
adb install -r /实际下载目录/app-debug.apk
adb shell am start -n com.dbas.soundflow/.MainActivity
```

CI 使用固定调试签名，相同包名与签名的版本可覆盖安装并保留应用数据。构建产物为 `SoundFlow-debug-apk`、`SoundFlow-device-tests`、`SoundFlow-test-reports`，设备检查另按 API 版本保存截图与报告。工作流会在 Android API 29 / 34 模拟器执行原生界面、歌单持久化和系统媒体控制测试；模拟器结果不替代手机扫码、音效和厂商后台管理的真机验收。

客户端后端地址定义在 [Api.kt](android/app/src/main/java/com/dbas/soundflow/data/Api.kt) 的 `BASE_URL`，默认指向 `https://music.dbas.fun`。如需连接自建服务，应修改该地址后提交，并通过 GitHub Actions 重新构建；当前没有界面内修改服务器地址的设置。

Android 歌单保存在应用本地，本站设备会话由 Android Keystore 加密保存；音乐平台原始登录凭据由后端管理。

## iOS IPA

iOS 工程位于 [ios/](ios/)，使用 SwiftUI、AVPlayer 和系统媒体控制，最低版本 **iOS 17**。当前为 **1.1.0 / build 13**，包名 `fun.dbas.soundflow`。本轮修复将 QQ、汽水等已同步歌单纳入「我的歌单」抽取池，并对齐在线同步码的后端响应字段；这两项客户端修复不需要更新服务器。

已配置 Swift、xtool 和 iOS SDK 的开发环境可在仓库根目录执行：

```bash
SOUNDFLOW_IOS_OUTPUT_DIR="$PWD/ios/xtool" bash ios/build-ipa.sh
```

产物为 `ios/xtool/SoundFlow-unsigned.ipa`，需要自行签名后安装；本仓库当前没有 iOS GitHub Actions 构建或自动发布 IPA 的流程。构建脚本会补入并校验桌面图标。工具链准备、回归命令、存储位置和当前未对齐项见 [iOS 开发与安装说明](docs/ios.md)。

## 服务器部署与更新

公网部署使用 HTTPS 反向代理到 `127.0.0.1:5050`。Nginx / OpenResty 的站点 HTTPS 配置中，可使用以下代理段：

```nginx
location / {
    proxy_pass http://127.0.0.1:5050;
    proxy_http_version 1.1;
    proxy_set_header Host $http_host;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_buffering off;
    proxy_cache off;
    proxy_read_timeout 300s;
}
```

关闭缓冲用于及时传递 SSE 搜索结果。`SOUNDFLOW_PUBLIC_ORIGIN` 应与站点 HTTPS 来源一致。当前账号任务和临时同步码按单个后端进程设计，部署保持一个实例，避免直接增加独立 worker 或副本。

更新已有服务器前，先备份部署配置、`downloads/` 和完整 `.account-state/`，并导出需要保留的客户端歌单。然后在实际仓库目录执行：

```bash
cd /opt/musicdl  # 替换为服务器上的实际仓库目录
git status --short
git branch --show-current
# 确认在 feature/android-apk，且已处理服务器上的本地改动。
git pull --ff-only origin feature/android-apk
docker compose up -d --build musicdl
docker compose ps
docker compose logs --tail=100 musicdl
curl -fsS http://127.0.0.1:5050/api/charts
```

Python、依赖或协议代码更新后需要重建容器。静态文件已挂载到容器，但浏览器可能仍需强制刷新。服务重启会让未使用的临时同步码失效，需要重新生成。

### 内存与缓存

服务把曲目元数据写入工作目录的 `.track_registry.sqlite3`，内存最多保留最近使用的 2,000 条。首次建库时自动导入同目录的 `.track_registry.json`，保留旧文件。连续 30 天没有访问的记录会在后续请求中按小时清理。播放直链有独立的有效期。旧版 Docker 可能把缓存写在容器内的 `/app/musicdl_web_downloads/`，若需保留旧链接，请在重建前将该目录下的旧缓存备份到挂载的 `downloads/`，避免覆盖已有文件。备份 SQLite 时应停服或使用 SQLite 在线备份，不能只复制正在写入的主文件。

账号协议进程空闲 10 分钟后自动退出，下次操作自动启动。扫码有效期内、请求处理中或正在同步歌单时会延后退出。搜索最多同时运行 12 个音源任务，另外可排队 24 个。转码、写入歌词和服务器本地下载共用 2 个名额。普通在线收听仍使用 302 跳转。

### 常用配置

| 配置 | 默认值 / 用途 |
| --- | --- |
| `--host` / `--port` | `127.0.0.1` / `5050` |
| `--work-dir` / `MUSICDL_DOWNLOAD_DIR` | 下载和曲目缓存目录；未指定时为当前目录下的 `musicdl_web_downloads` |
| `--no-browser` | 启动时不自动打开浏览器 |
| `SOUNDFLOW_ACCOUNT_STATE` | 账号状态目录；本地默认 `~/.local/share/soundflow/accounts` |
| `SOUNDFLOW_PUBLIC_ORIGIN` | 浏览器实际访问来源；Compose 中预设为 `https://music.dbas.fun`，自行部署时需要修改 |
| `SOUNDFLOW_NODE` | 指定 Node 24 的可执行文件路径 |
| `SOUNDFLOW_CHART_PLATFORMS` | 默认 `qq,netease`；可添加 `kugou`，详见[榜单说明](docs/charts.md) |
| `MUSICDL_DIRECT_URL_TTL` | 直链过期判定时间，默认 900 秒 |
| `config/runtime.json` | 下载运行配置文件，`allow_download` 默认 `false`；保存后生效，无需重启 |
| `MUSICDL_RUNTIME_CONFIG` | 可选：自定义运行配置路径；默认仓库下的 `config/runtime.json`，Compose 中为 `/app/config/runtime.json` |

### 下载开关：修改配置文件，无需重启

首次部署本功能时，在仓库根目录创建独立配置，再正常启动或更新服务：

```bash
if [ ! -e config/runtime.json ]; then
  cp config/runtime.example.json config/runtime.json
fi
docker compose up -d --build musicdl
```

以后只需编辑服务器仓库中的 `config/runtime.json`。开启下载：

```json
{
  "allow_download": true
}
```

改为 `false` 即关闭。后端在下一次请求时读取最新配置，已打开的网页约 5 秒内自动更新下载入口，后台标签页切回时立即检查；无需重启服务、重建容器或刷新网页。关闭后会关闭尚未确认的下载弹窗，不重置正在播放的歌曲；已开始的下载不强制中断。

只接受 JSON 布尔值 `true` / `false`。文件缺失、不可读或格式错误时默认关闭，修复文件后自动恢复。旧的 `MUSICDL_ALLOW_DOWNLOAD` 环境变量不再控制下载，以该文件为准。

Compose 挂载整个 `config/` 目录，兼容编辑器通过替换文件保存。实际 `config/runtime.json` 不提交 Git、不打进镜像，后续更新代码不会覆盖服务器设置；仓库只提供默认关闭的 `config/runtime.example.json`。直接用 Python 启动也读取同一文件，只有自定义文件路径时才需在启动前设置 `MUSICDL_RUNTIME_CONFIG`。

网页保留歌单载入曲目仅支持在线收听的限制。Android 2.6.0 起支持单曲及歌单多选批量下载，共用本配置：手机从独立 HTTPS 音源 CDN 下载原始文件，保存到 Download/SoundFlow；服务器只解析直链，不中转音频。下载记录可查看进度、取消、重试；已下载且文件仍在的歌曲不重复下载。首次使用前须先更新服务器，以提供 /api/download/prepare 接口。

## 歌单、账号与备份

- **浏览器歌单**保存在当前浏览器的本地存储中。不同设备、浏览器或域名的数据独立，清除网站数据前先导出 JSON 备份。
- **Android 歌单**保存在应用私有存储中。覆盖安装通常保留数据，卸载或清除应用数据会删除本地歌单。
- **iOS 歌单及偏好**保存在应用沙盒的 UserDefaults，下载文件在应用 Documents/SoundFlow 中；重新签名时保持应用身份和数据容器，卸载前导出备份。具体保留行为取决于签名和安装方式。
- **平台账号状态**按设备隔离保存在服务端。备份 `.account-state/` 时应一并保存数据库、密文和密钥，并放在私有目录。
- **六位同步码**用于临时传递歌单，15 分钟内有效；它依赖生成该码的服务器，服务重启后需要重新生成。歌单备份和同步码不传递平台登录凭据。

常见问题：账号请求提示来源不匹配时检查 `SOUNDFLOW_PUBLIC_ORIGIN` 与反代 Host；局域网 IP 通过 HTTP 访问时自动使用兼容的会话 Cookie，自定义 HTTP 调试域名的设置参见[账号同步说明](docs/account-sync.md)；同步码导入失败时确认服务器相同且码未过期。某首歌无法播放时，应核对平台权限、音源响应和网络情况，歌单元数据与音频可用性分别处理。

## 代码与开发

```text
musicdl/web/server.py        Web API、流式搜索、播放解析、歌单链接导入
musicdl/web/accounts.py      设备会话、平台账号状态与后台同步任务
musicdl/web/account_gateway/ Node 24 平台协议适配器，使用私有进程管道
musicdl/web/static/          HTML、CSS、原生 JavaScript
musicdl/modules/             Python 音源客户端与公共工具
android/                    Kotlin 原生客户端
ios/                        SwiftUI 原生客户端、xtool 打包及图标处理
ios/Tests/                  Swift 歌单筛选与同步码解码回归
.github/workflows/           云端测试与 APK 构建
tests/                     Web 和后端回归测试
docs/                      功能说明与验收记录
```

前端无需构建；修改 HTML、CSS、JS 后刷新页面即可。账号协议依赖由 `package-lock.json` 固定。Python 命令行和 API 继续保留，入口见 [Quickstart](docs/Quickstart.md) 与 [API 文档](docs/API.md)。

在已安装开发依赖的环境中，可执行不产出 APK 的检查：

```bash
python -m unittest discover -s tests -p test_sync_codes.py -v
python -m unittest discover -s tests -p test_charts.py -v
python -m unittest discover -s tests -p test_accounts.py -v
node --check musicdl/web/static/app.js
node --check musicdl/web/static/accounts.js
node --test tests/test_playlist_backup.cjs tests/test_media_session.cjs
node --test tests/test_account_handoff.cjs tests/test_account_login_ui.cjs
npm test --prefix musicdl/web/account_gateway
```

Android 编译、单元测试与测试 APK 生成统一通过 [build-apk.yml](.github/workflows/build-apk.yml) 执行。提交问题时注明分支、版本、设备、平台和复现步骤，日志中移除 Cookie、登录令牌和二维码等私有信息。

iOS 在线同步码契约可用 `python -m unittest discover -s tests -p test_ios_sync_contract.py -v` 检查，需要 Swift 6 编译器；未安装时该项会跳过。歌单抽取回归和 IPA 构建见 [iOS 说明](docs/ios.md)。

## 相关文档与来源

[账号同步](docs/account-sync.md) · [历史账号验收记录](docs/account-sync-validation.md) · [手机 App 授权](docs/mobile-account-auth-evaluation.md) · [榜单](docs/charts.md) · [同步码](docs/sync-codes.md) · [Android 歌词](docs/android-lyrics.md) · [iOS](docs/ios.md) · [文档核对与验证边界](docs/documentation-audit.md)

本仓库的音源内核来源于 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl)。项目许可为 [PolyForm Noncommercial 1.0.0](LICENSE)；账号协议依赖的来源及许可见 [NOTICE.md](musicdl/web/account_gateway/NOTICE.md)。
