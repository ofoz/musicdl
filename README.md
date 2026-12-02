<div align="center">

<img src="docs/logo.png" width="520" alt="musicdl · SoundFlow" />

# musicdl · SoundFlow

**多源并发搜索 · 在线即点即播 · 同步滚动歌词 · 平台账号歌单同步的本地音乐工作台**

一个开箱即用的本地 Web 音乐工作台：后端是 Flask，前端是零构建的原生 JS（Tailwind CDN），
`pip install` 后一条命令即可在浏览器里搜歌、试听、下载、整理歌单。

[![License](https://img.shields.io/badge/license-PolyForm--Noncommercial--1.0.0-blue.svg)](LICENSE)
[![Python](https://img.shields.io/badge/python-3.11%2B-3776AB.svg?logo=python&logoColor=white)](https://www.python.org/)
[![Flask](https://img.shields.io/badge/backend-Flask-000000.svg?logo=flask&logoColor=white)](https://flask.palletsprojects.com/)
[![Docker](https://img.shields.io/badge/docker-compose-2496ED.svg?logo=docker&logoColor=white)](docker-compose.yml)
[![WebUI](https://img.shields.io/badge/WebUI-zero--build-brightgreen.svg)](#-快速开始)

<a href="#-快速开始">快速开始</a> ·
<a href="#-功能特性">功能特性</a> ·
<a href="#-支持的音源">支持的音源</a> ·
<a href="#-平台账号歌单同步">账号歌单同步</a> ·
<a href="#-http-api">HTTP API</a> ·
<a href="#-生产部署">生产部署</a>

</div>

---

> **关于本仓库**
> 本项目基于 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) 二次开发。
> 上游提供了纯 Python 的抓取内核与 50+ 平台客户端；本分支在此之上重写了 WebUI（`musicdl/web/`），
> 并围绕「浏览器里直接听歌」重构了搜索、播放、歌单、收藏与下载的完整链路。
> 音源解析能力与版权归属仍属于上游，使用前请务必阅读 [免责声明](#-免责声明)。

## 📖 项目简介

三种使用形态，共用同一套音源内核：

| 形态 | 入口 | 适用场景 |
| :-- | :-- | :-- |
| **WebUI（推荐）** | `musicdl-web` / `python -m musicdl.web` | 浏览器内搜索、试听、拖进度、看歌词、管歌单 |
| 命令行 | `musicdl -m NeteaseMusicClient,QQMusicClient` | 终端交互式搜索与批量下载 |
| Python API | `from musicdl import musicdl` | 二次开发、数据采集、自动化脚本 |

WebUI 前端使用原生 HTML / CSS / JS，无需打包，修改静态文件后刷新即可。
平台账号登录与歌单读取由独立的 Node 24 协议进程处理，通过私有管道与 Flask 通信；
搜索、播放等既有功能仍使用 Python 音源内核。

## ✨ 功能特性

| 能力 | 说明 |
| :-- | :-- |
| **多源并发流式搜索** | 基于 SSE（Server-Sent Events）+ 线程池并发请求各音源，结果**逐源即时推送**，不必等待最慢的平台 |
| **在线即点即播** | 内置音频反向代理（`/api/stream/<token>`），统一处理防盗链（Referer / UA）与 CORS；支持 HTTP 206 Range，可任意拖动进度条 |
| **直链自愈** | 平台直链会过期，播放前按需重新解析（`/api/track/resolve`），并**坚持原平台身份**，不会把 QQ 歌单的曲目悄悄换成别的平台 |
| **同步滚动歌词** | LRC 逐行解析，当前行高亮 + 平滑居中滚动，上下渐隐遮罩，视口精准聚焦 5~6 行 |
| **歌单解析与托管** | 粘贴网易云 / QQ 歌单链接批量解析，库内原地重命名、立即播放、折叠查看，数据持久化在浏览器本地 |
| **平台账号歌单同步** | Web 扫码连接网易云、QQ 音乐、酷狗和汽水账号，读取自建、收藏、喜欢歌单；按原歌单 ID 更新名称、顺序与曲目，完整读取成功后才替换旧副本 |
| **收藏与「我的私藏」** | 列表行内一键收藏；右键（触屏长按 550ms）可收藏到指定歌单或新建歌单；默认落入「我的私藏」 |
| **跨设备歌单传递** | 六位数字同步码有效期 15 分钟，也支持 JSON 备份与离线二维码；Web / Android 按来源替换平台歌单，本地歌单继续合并；不传递平台登录凭据 |
| **下载与元数据补全** | 优先抓最高音质（无损 FLAC / 320k MP3），可转码目标格式；自动内嵌封面与 ID3v2 歌词；文件名按 RFC 5987/6266 编码，中文不乱码。**本仓库默认关闭**，需 `MUSICDL_ALLOW_DOWNLOAD=1` 启用 |
| **沉浸式播放器** | 桌面端单行同轴播放栏 + 全屏播放器（歌词 / 封面 / 音量竖排弹层），移动端纵向堆叠，播放键始终居中 |
| **明暗双主题** | `html.dark` 全量覆盖 + 首屏内联脚本防闪白，偏好写入 `localStorage` |
| **封面兜底** | 取不到封面时返回内置渐变 SVG，深/浅色下都可见，不留破图 |

## 🎧 支持的音源

WebUI 内置 12 个音源，可在页面内按「国内主流 / 聚合平台 / 海外与独立」分组勾选，默认激活 6 个：

| 分组 | 音源 | 客户端 | 默认 |
| :-- | :-- | :-- | :--: |
| 国内主流 | 网易云音乐 | `NeteaseMusicClient` | ✅ |
| 国内主流 | QQ 音乐 | `QQMusicClient` | ✅ |
| 国内主流 | 酷我音乐 | `KuwoMusicClient` | ✅ |
| 国内主流 | 酷狗音乐 | `KugouMusicClient` | ✅ |
| 国内主流 | 咪咕音乐 | `MiguMusicClient` | ✅ |
| 国内主流 | 波点音乐 | `BodianMusicClient` | ✅ |
| 国内主流 | 汽水音乐 | `SodaMusicClient` | — |
| 聚合平台 | MyFreeMP3 | `MyFreeMP3MusicClient` | — |
| 聚合平台 | 歌曲宝 | `GequbaoMusicClient` | — |
| 聚合平台 | GDStudio 聚合 | `GDStudioMusicClient` | — |
| 海外与独立 | Jamendo | `JamendoMusicClient` | — |
| 海外与独立 | SoundCloud | `SoundCloudMusicClient` | — |

> 搜索策略：**每个音源取 5 条**，单源 25 秒超时，先到的先展示。
> 命令行 / Python 侧沿用上游全部客户端（Apple Music、Spotify、TIDAL、Qobuz、YouTube Music、
> 喜马拉雅、蜻蜓 FM 等，注册表当前 57 个），完整清单见 [`musicdl/modules/`](musicdl/modules) 与[上游文档](https://musicdl.readthedocs.io/)。

## 🚀 快速开始

### 方式一：Docker Compose（推荐）

```bash
git clone https://github.com/ofoz/musicdl.git
cd musicdl
docker compose up -d --build     # 首次构建需拉取依赖，视网络情况约数分钟
docker compose ps                # 健康检查通过后即为 running (healthy)
```

打开 <http://127.0.0.1:5050> 即可。容器默认：

- 端口**只绑定宿主机 `127.0.0.1:5050`**，不直接暴露公网（需要外网访问请改端口映射或走反代）；
- 下载与缓存持久化到宿主机 `./downloads`；
- 平台账号的加密凭据、设备会话与同步快照持久化到 `./.account-state`，应整体备份，详见[账号同步部署说明](docs/account-sync.md)；镜像构建时会安装固定版本的 Node 协议依赖；
- **前端静态资源挂载自宿主机 `./musicdl/web/static`**（只读），改动页面后 `git pull` 刷新即生效，无需重建镜像；后端 Python 改动仍需 rebuilt（见[更新版本](#4-更新版本)）；
- 镜像基于 `python:3.11-slim`，音频转码走 PyAV（自带 FFmpeg 库）；若要使用 Apple Music / TIDAL 等依赖外部命令的音源，需自行在镜像内补装 `ffmpeg` 等工具（见[上游安装文档](https://musicdl.readthedocs.io/)）；
- 时区 `Asia/Shanghai`，并自带 `HEALTHCHECK`（30 秒巡检一次首页）。

仓库的 compose 配置将 `SOUNDFLOW_PUBLIC_ORIGIN` 设为 `https://music.dbas.fun`。
在本机通过 Docker 测试账号登录时，将其改为 `http://127.0.0.1:5050`；部署到其他域名时填写实际的 HTTPS 来源，包含协议和端口、不含路径，否则账号操作会被同源校验拒绝。

### 方式二：本地 Python 运行

```bash
python -m venv .venv && source .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -r requirements.txt
pip install -e .

musicdl-web                        # 等价于 python -m musicdl.web
```

需要使用平台账号同步时，先安装固定版本的协议依赖（Python 依赖中的 `nodejs-wheel` 提供 Node 24，也可自行安装 Node 24）：

```bash
node --version                    # 应为 v24.x
npm ci --prefix musicdl/web/account_gateway --omit=dev --ignore-scripts --no-audit --no-fund
```

通过 `SOUNDFLOW_NODE` 可指定 Node 24 的绝对路径。协议依赖首次安装后再进行扫码连接；前端无需执行构建命令。

不想装包也可以直接跑：

```bash
python -m musicdl.web --host 127.0.0.1 --port 5050 --work-dir ./my_music --no-browser
```

### 启动参数

| 参数 | 默认值 | 说明 |
| :-- | :-- | :-- |
| `--host` | `127.0.0.1` | 监听地址。设为 `0.0.0.0` 可让手机 / 局域网访问（二维码同步需要） |
| `--port` | `5050` | 监听端口 |
| `--work-dir` | `./musicdl_web_downloads` | 下载与缓存目录，等价于环境变量 `MUSICDL_DOWNLOAD_DIR` |
| `--no-browser` | 关闭 | 禁止启动后自动打开系统浏览器 |

其他环境变量：`MUSICDL_DIRECT_URL_TTL`（默认 `900` 秒）——平台直链的有效期判定，过期即触发重新解析。

`MUSICDL_ALLOW_DOWNLOAD`（默认 `0`，即**关闭**）：下载总开关。关闭时页面不提供任何下载入口，服务端同时拒绝 `?download=1`、`?embed_lyric=1`、指定转码格式以及 `/api/download/local`——这几种请求都会让服务器逐字节中转音频、甚至整首进内存转码，等于把自己当免费下载器。关闭后仅放行「302 直达 CDN」的纯播放请求，服务端不承担音频带宽。

> 这只是限制本站不去做转码与中转，不是内容加密：浏览器只要在播放，音频就一定到过客户端，抓包或直接录流仍可获取。

## 🧭 使用指南

1. **搜索**：顶部输入歌名 / 歌手 / 专辑，按 <kbd>Enter</kbd>。搜索按钮会实时反映全局状态（检索中 → 已找到 N 首 → 搜索完成）。
2. **筛选音源**：搜索框下方切换音源胶囊，勾选即时生效，下次搜索沿用。
3. **播放**：点击行内 ▶ 试听。播放栏进度条可拖动、键盘 <kbd>←</kbd>/<kbd>→</kbd> 微调，<kbd>Space</kbd> 播放 / 暂停；点喇叭向上弹出竖排音量滑杆。
4. **歌词与全屏**：点播放栏的曲目信息或右侧展开按钮进入全屏播放器，歌词随播放逐行高亮、平滑居中；<kbd>Esc</kbd> 退出。
5. **下载（默认关闭）**：本仓库把 `MUSICDL_ALLOW_DOWNLOAD` 默认设为 `0`，页面不出现任何下载入口，顶部「格式」按钮也隐藏。开启后行内 ⤓ 可打开下载弹窗，选「原始音质 / MP3 / FLAC / WAV / M4A」，音频经代理直下（已内嵌封面与歌词），PC 端额外另存 `.lrc`。
6. **歌单**：顶部「我的歌单」→ 粘贴歌单链接导入；空态页的胶囊按钮可直接跳到该入口。
7. **收藏**：行内 ♡ 单击收藏（默认「我的私藏」），右键 / 长按选择其他歌单或新建。
8. **跨设备同步**：「我的歌单」→「同步码」生成六位数字码，另一台 Web / Android 设备在同一服务中输入即可导入；也可使用 JSON 文件或离线二维码传递。
9. **回到主页**：点左上角 Logo 一键关闭全屏、歌词与各类弹窗并复位，不打断正在播放的歌曲。
10. **主题**：Logo 旁的月亮 / 太阳按钮切换明暗，偏好本地持久化。

## 🔗 平台账号歌单同步

打开「我的歌单 → 连接音乐账号」，通过横向选项卡选择平台，在官方 App 中扫码确认。

手机和平板网页在网易云、QQ 音乐、酷狗、汽水面板提供「手机 App 登录」：先准备当前二维码，再点击打开 App；电脑端只显示二维码登录，不显示 App 唤起入口。QQ 音乐通道打开本次官方确认页，已由用户在自己的手机上验证成功，QQ / 微信通道继续扫码。酷狗使用标准版 App 的官方确认页与唤起参数，入口标记为试用，尚待用户手机验证。汽水 Android 使用本次二维码里的抖音授权链接，通过 Android Intent 唤起，仍标记为试用并待真机验证；iPhone 通过抖音 HTTPS Universal Link 尝试打开 App，需先将二维码存入照片，再在抖音扫一扫中从相册识别并确认。iPhone 可在系统分享菜单选择「存储图像」；若未弹出分享菜单，可长按当前页面中的二维码图片存入照片。两种设备确认后都返回原网页，继续查询原登录会话并读取目录。网易云也需要保存二维码后从 App 相册扫码。二维码始终保留，详见同机授权验证记录。
连接成功后自动读取目录，勾选歌单并点击「同步所选歌单」。页面显示自建、收藏和喜欢三类歌单，以及同步进度和失败原因。

| 平台 | 扫码方式 | 当前范围 |
| :-- | :-- | :-- |
| 网易云音乐 | 网易云音乐 App | 自建、收藏、我喜欢；读取范围受账号权限影响 |
| QQ 音乐 | QQ 音乐 / QQ / 微信 | 自建、收藏、我喜欢；收藏歌单保留平台原名 |
| 酷狗音乐 | 酷狗音乐标准版 App | 自建、收藏、我喜欢；不导入收藏专辑 |
| 汽水音乐 | 抖音 App | 连接该抖音账号对应的汽水曲库，读取自建、收藏、我喜欢 |

账号同步是从音乐平台到本站的单向读取，平台歌单在本站显示为只读镜像。本地收藏与手动创建的歌单独立保存，不向平台回写。

### 几天后再次同步会怎样

| 音乐平台上的变化 | 本站的处理 |
| :-- | :-- |
| 已同步歌单增删歌曲、改名或调整顺序 | 点击「刷新已同步」，完整读取成功后更新为平台最新版本；按平台、账号和原歌单 ID 识别同一张歌单 |
| 新建歌单或收藏新的歌单 | 点击「读取目录」，勾选新歌单后同步；「刷新已同步」只更新以前已收录的歌单 |
| 删除整张歌单或取消收藏 | 保留上次成功同步的副本，并提示该歌单已不在平台目录中；不会自动删除本地副本 |
| 平台响应不完整、数量不一致、分页重复或网络中断 | 该歌单保留旧版本；同次任务中其他完整读取成功的歌单可以正常更新 |
| 退出平台账号 | 清除该设备保存的登录凭据，保留已同步歌单 |

例如平台歌单从 A、B、C 变为 B、C、D，再次同步成功后本站也会变为 B、C、D。同名本地歌单和其他来源的歌单可同时保留。
当前需要手动同步，没有定时刷新，也没有整张歌单自动新增、自动删除的完整目录镜像。

### 存储与验收范围

平台凭据与服务端快照按设备隔离并加密保存，默认目录为 `~/.local/share/soundflow/accounts`，可通过 `SOUNDFLOW_ACCOUNT_STATE` 更改；
密钥与密文应一起备份。浏览器保存歌单内容，同步码和 JSON 备份不包含平台凭据。线上账号操作应使用 HTTPS。

截至 2026-12-01，QQ 与汽水已完成真实账号扫码和目录读取；网易云与酷狗尚待真实账号验收，四个平台的完整曲目、私密歌单和顺序仍需进一步核对。
汽水已修正歌曲数量对象的解析；但实际观察到一张标记 130 首的歌单只返回 110 首，此时会明确提示数量差异并保留旧副本。
Android 原生端支持连接网易云、QQ 音乐、酷狗和汽水账号，读取并选择自建、收藏、喜欢歌单后同步到本机；波点账号同步尚未接入。

详细配置、接口边界和已验证项目见[账号同步说明](docs/account-sync.md)、[验收记录](docs/account-sync-validation.md)与[协议依赖及许可证](musicdl/web/account_gateway/NOTICE.md)。

## 🏗️ 项目结构

```text
musicdl/
├── musicdl/
│   ├── musicdl.py            # 命令行 / Python API 入口（MusicClient）
│   ├── modules/
│   │   ├── sources/          # 各平台音源客户端 + 客户端注册表
│   │   ├── audiobooks/       # 有声书 / 播客（喜马拉雅、蜻蜓 FM…）
│   │   ├── common/           # 聚合站（GDStudio、TuneHub、MyFreeMP3…）
│   │   ├── thirdpartysites/  # 第三方下载站适配
│   │   └── utils/            # 请求、加解密、元数据等工具
│   └── web/
│       ├── server.py         # Flask：SSE 搜索 / Range 代理 / 歌单 / 收藏 / 同步 / 下载
│       ├── accounts.py       # 设备会话、加密状态、账号目录与后台同步任务
│       ├── account_gateway/  # 固定版本 Node 24 协议依赖、平台适配器与私有管道
│       ├── __init__.py       # musicdl-web 入口与参数解析
│       └── static/
│           ├── index.html    # 单页骨架（Tailwind CDN）
│           ├── style.css     # 主题、播放器、进度条、音量等定制样式
│           ├── app.js        # 搜索、播放、本地歌单与备份交互
│           ├── accounts.js   # 平台选项卡、扫码、目录选择与同步进度
│           └── libs/         # qrcode.min.js · jsQR.min.js（离线）
├── tests/                    # 端到端与回归脚本（见下）
├── docs/                     # 上游文档、截图与徽标
├── Dockerfile
└── docker-compose.yml
```

## 🔌 HTTP API

WebUI 与后端之间只通过下面这组接口交互，也可以直接拿来写脚本：

| 方法 | 路径 | 说明 |
| :-- | :-- | :-- |
| `GET` | `/` | WebUI 单页 |
| `GET` | `/api/sources` | 音源清单（id / 中文名 / 分组 / 是否默认） |
| `GET` | `/api/search/stream?q=&sources=` | **SSE** 流式搜索，事件为 `source_start` / `result` / `source_done` / `source_error` |
| `GET` | `/api/stream/<token>` | 音频代理：纯播放时 **302 直达 CDN**（不占本站带宽）；`?download=1`、`?embed_lyric=1`、`?format=xxx` 会触发服务端中转，下载关闭时一律 403 |
| `GET` | `/api/cover/<token>` | 专辑封面（缺失时返回内置 SVG） |
| `GET` | `/api/lyric/<token>` | LRC 歌词文本 |
| `GET` | `/api/track/info/<token>` | 曲目详情与当前直链状态 |
| `POST` | `/api/track/resolve` | 直链自愈解析 `{song_name, singers, source, identifier, album}` |
| `POST` | `/api/playlist/parse` | 歌单链接解析 `{url, source}` |
| `POST` | `/api/playlist/activate` | 用纯元数据秒级加载歌单 `{tracks: [...]}` |
| `POST` | `/api/sync/create` | 生成跨端同步码，返回扫码地址 |
| `GET` | `/api/sync/get/<token>` | 取回同步数据 |
| `POST` | `/api/accounts/session` | 创建或恢复当前设备的账号会话，获取 CSRF 标识 |
| `GET` | `/api/accounts/state` | 获取当前设备的平台连接、目录与最近同步任务 |
| `POST` | `/api/accounts/<platform>/<operation>` | 平台操作：`start` / `poll` / `cancel` / `logout` / `playlists` / `sync` |
| `GET` | `/api/accounts/job` | 获取同步进度 |
| `POST` | `/api/accounts/job/cancel` | 取消当前设备的同步任务 |
| `GET` | `/api/accounts/job/result` | 获取本次任务中完整同步成功的歌单快照 |
| `POST` | `/api/download/local` | 服务端落盘下载 `{token}`（下载关闭时返回 403） |

账号接口的 `<platform>` 为 `netease`、`qq`、`kugou` 或 `qishui`，需要设备 Cookie；修改操作还需要同源校验和 CSRF 请求头，详见[账号同步说明](docs/account-sync.md)。

搜索接口示例：

```bash
curl -N "http://127.0.0.1:5050/api/search/stream?q=%E5%91%A8%E6%9D%B0%E4%BC%A6&sources=NeteaseMusicClient,QQMusicClient"
```

## 🐳 生产部署

推荐 **Docker + 1Panel + OpenResty**：应用只监听 `127.0.0.1:5050`，由反代负责域名与 HTTPS。

### 1. 容器编排

1Panel →【容器】→【编排】→【创建编排】，命名 `musicdl`，粘贴仓库内 [`docker-compose.yml`](docker-compose.yml) 内容；
或直接在服务器上 `docker compose up -d --build`。

### 2. 反向代理

【网站】→【创建网站】→【反向代理】→ 代理地址填 `http://127.0.0.1:5050`，随后为该站点申请 HTTPS 证书。

### 3. OpenResty / Nginx 关键参数

**这一节直接决定「边搜边出」和「拖动进度条」是否正常**，请务必在站点【配置文件】中补齐：

```nginx
proxy_http_version 1.1;
proxy_set_header Connection "";
proxy_set_header Host $host;
proxy_set_header X-Real-IP $remote_addr;
proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
proxy_set_header X-Forwarded-Proto $scheme;

# 音频拖拽 / 续播：必须透传 Range
proxy_set_header Range $http_range;
proxy_set_header If-Range $http_if_range;

# SSE 流式搜索：必须关闭缓冲
proxy_buffering off;
proxy_cache off;
chunked_transfer_encoding on;

# 大型歌单批量解析需要更长超时
proxy_read_timeout 600s;
proxy_send_timeout 600s;
```

### 4. 更新版本

`Dockerfile` 用 `COPY . .` 把代码打进镜像层，**镜像建好之后容器里的文件就是只读快照**。所以宿主机上 `git pull` 只更新了宿主机目录，跑着的容器读的仍是旧代码 —— 光 `docker compose up -d` 也不会变，它只会复用旧镜像。

分两种情况：

```bash
cd /opt/musicdl
git pull --ff-only                 # 更新当前部署分支；账号同步当前位于 feature/android-apk

# A. 只改了前端（index.html / style.css / app.js）—— compose 已挂载静态目录，直接生效
#    刷新浏览器即可，必要时 Ctrl+F5

# B. 改了后端 Python、账号协议适配器或依赖 —— 必须重建镜像
docker compose up -d --build musicdl
```

验证容器里到底是哪一版（静态文件里带 `?v=` 版本号，最直观）：

```bash
docker compose exec musicdl grep -o 'v=[0-9_]*' /app/musicdl/web/static/index.html
```

> 静态目录的只读挂载写在仓库的 `docker-compose.yml` 里。**老部署**（在 1Panel 里粘贴过编排内容的）需要重新粘贴一次编排，只 `git pull` 不会改到已生效的 compose 配置。挂载的宿主机目录若不存在，Docker 会自动建成空目录，页面会 404，确认 `./musicdl/web/static` 在仓库里存在后再启动。

账号同步首次部署还需增加 `.account-state` 挂载、配置实际的 `SOUNDFLOW_PUBLIC_ORIGIN` 并重建镜像。
当前账号任务与协议实例由单个 Flask 进程管理，支持多线程；不要直接配置多个 worker，详见[运行边界](docs/account-sync.md#运行边界)。

## 🧪 测试

`tests/` 下的脚本大多是**对着已启动服务**的端到端校验（基址写死 `http://127.0.0.1:5050`），
所以先起服务再跑：

```bash
musicdl-web --port 5050 --no-browser &

python -m pytest tests/                    # 函数式用例（需安装 pytest）
python -m unittest discover -s tests       # unittest 用例
python tests/verify_sources.py             # 逐个音源连通性体检
```

覆盖范围：流式搜索、音频代理 Range、下载格式与歌词内嵌、歌单解析与原始标题、播放器布局、歌单备份与恢复。

账号同步的以下回归用例使用临时状态目录和模拟平台响应，无需真实账号或已启动的 Web 服务（先安装上文的 Node 协议依赖）：

```bash
python -m pytest tests/test_accounts.py tests/test_sync_codes.py tests/test_charts.py -q
node --test musicdl/web/account_gateway/test/*.test.cjs tests/test_playlist_backup.cjs
node --check musicdl/web/static/app.js
node --check musicdl/web/static/accounts.js
```

2026-12-01：上述 Python 30 项、Node 26 项通过，覆盖凭据隔离、完整分页、短页、异常数量、失败保留快照和平台歌单替换。
Android APK 只通过 GitHub Actions 的 `Build Android APK` 工作流构建；不要在本机运行生成 APK 的 Gradle 任务，也不需要为本机构建安装 Android SDK。工作流会运行协议回归、Android 单元测试和 APK 构建，并上传 APK、设备测试 APK 与测试报告 Artifacts。本地 Android 编译结果以该工作流为准。本机也未构建 Docker 镜像。

## ❓ 常见问题

| 现象 | 排查方向 |
| :-- | :-- |
| 端口被占用 | 换 `--port`，或 `lsof -i :5050` 找到占用进程 |
| 手机打不开 / 扫码地址是 127.0.0.1 | 启动加 `--host 0.0.0.0`；Docker 需放开端口映射 |
| 搜索要等很久才一起出现 | 反代缺少 `proxy_buffering off`，SSE 被缓冲了 |
| 进度条拖不动、播放到一半停 | 反代未透传 `Range` / `If-Range`，或直链已过期（见 `MUSICDL_DIRECT_URL_TTL`） |
| 某个音源一直没结果 | 单个平台接口波动，切换到其他音源；可用 `python tests/verify_sources.py` 体检 |
| 下载的中文文件名乱码 | 已用 RFC 5987/6266 编码；若仍乱码请检查浏览器与反代是否改写 `Content-Disposition` |
| 找不到下载的文件 | WebUI 的下载由浏览器保存到其默认下载目录；`--work-dir` 只作用于服务端缓存与 `/api/download/local` 落盘 |
| 封面偶尔空白 | 平台封面缺失，接口会返回内置 SVG 兜底，不影响播放 |
| `git pull` 后刷新页面没变化 | 容器里是构建时的代码快照，前端需 compose 挂载静态目录（已内置），后端改动要 `docker compose up -d --build musicdl`；详见[更新版本](#4-更新版本) |
| 账号服务提示尚未安装或 Node 版本不符 | 安装 Node 24，并在 `musicdl/web/account_gateway` 执行 `npm ci --omit=dev --ignore-scripts --no-audit --no-fund`；必要时设置 `SOUNDFLOW_NODE` |
| 账号操作提示来源不匹配 | 将 `SOUNDFLOW_PUBLIC_ORIGIN` 配置为浏览器实际访问的来源，检查协议、域名、端口和反代 Host |
| 平台返回不完整或歌曲数量不一致 | 旧副本会保留；检查官方 App 中的歌单后重试。汽水目前存在接口返回数量少于标记数量的已知情况 |

## ⚠️ 免责声明

本仓库仅用于**学习、研究与个人测试**，禁止任何商业用途。

- 本项目通过平台接口读取音乐信息；账号目录仅在用户通过官方 App 授权后访问，账号同步保存歌单与曲目元数据，不复制音频文件；
- 不随仓库分发任何可执行程序；未经许可不得二次分发、转售或捆绑打包；
- 付费 / 订阅 / 受限内容请通过官方渠道获取；**严禁**用本项目绕过付费墙、DRM 或访问控制；
- 若你是版权方并认为本仓库侵犯了你的权益，请提供具体链接与权属证明，我会及时核实并处理（含删除相关内容）。

使用本项目即表示你已理解并同意上述条款，并自行承担由此产生的一切后果。

## 📄 许可证与致谢

- 许可证：[PolyForm Noncommercial License 1.0.0](LICENSE)（仅限非商业使用）。
- 音源内核与 50+ 平台客户端来自 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl)，作者 **Zhenchao Jin**，感谢上游长期的维护。
- 前端依赖：[Tailwind CSS](https://tailwindcss.com/)（CDN）、[qrcode](https://github.com/soldair/node-qrcode)、[jsQR](https://github.com/cozmo/jsQR)。
- 后端依赖：[Flask](https://flask.palletsprojects.com/)、[PyAV](https://pyav.org/)（转码）、[mutagen](https://mutagen.readthedocs.io/)（元数据）。
- 账号同步使用的固定版本协议依赖及随附 MIT 许可证见[依赖声明](musicdl/web/account_gateway/NOTICE.md)。

<div align="center">
<sub>如果这个工作台对你有帮助，欢迎点一个 ⭐ Star；有问题请提 Issue。</sub>
</div>
