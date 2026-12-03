# SoundFlow · 听歌站

一个可以自己部署的音乐播放工作台：在浏览器里搜索歌曲、查看歌词、收藏音乐，并整理来自不同平台的歌单。

SoundFlow 基于 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) 的 Python 音源内核开发。Web 页面使用原生 HTML、CSS 和 JavaScript，由 Flask 提供搜索、播放解析、歌词和歌单接口。

[访问听歌站](https://music.dbas.fun/) · [Web + Android 分支](https://github.com/ofoz/musicdl/tree/feature/android-apk) · [反馈问题](https://github.com/ofoz/musicdl/issues)

## 先选择需要的版本

| 分支 | 包含的内容 | 使用建议 |
| --- | --- | --- |
| [`main`](https://github.com/ofoz/musicdl/tree/main)（本文） | Web 搜索、播放、歌词、本地歌单与备份 | 按本文部署主分支 Web 版本 |
| [`feature/android-apk`](https://github.com/ofoz/musicdl/tree/feature/android-apk) | Web、Kotlin 原生 Android、四平台账号同步、首页榜单与六位同步码 | 需要手机 APK 或账号歌单同步时选择此分支 |

**当前 `main` 不包含 Android 工程和平台账号登录服务。** 这些功能的安装、部署和使用方式见 [Android 分支 README](https://github.com/ofoz/musicdl/blob/feature/android-apk/README.md)。Android 客户端仍需要 SoundFlow 后端，APK 不包含可独立运行的后端服务。

## Web 版功能

- **多源搜索**：输入歌名或歌手，多个音源并发查询，结果陆续显示；可以在网页选择搜索音源。
- **在线播放**：播放队列、上一首/下一首、暂停、进度拖动和封面展示；播放前按需重新解析过期直链。
- **歌词与全屏**：显示滚动歌词与封面，支持明暗主题、桌面与移动端布局。
- **歌单管理**：导入网易云或 QQ 歌单链接，收藏歌曲，创建、重命名和删除本地歌单。
- **备份与传递**：导出、导入 JSON 歌单备份，也可通过二维码传递歌单与偏好。

歌单保存在当前浏览器的本地存储中。不同浏览器、设备或域名的数据独立，跨设备使用需要导入；清除网站数据前应先备份。

### 音源范围

| 分类 | 音源 |
| --- | --- |
| 默认启用 | 网易云音乐、QQ 音乐、酷我、酷狗、咪咕、波点 |
| 可选平台 | 汽水音乐、MyFreeMP3、歌曲宝、GDStudio、Jamendo、SoundCloud |

Web 音源清单以 [server.py](musicdl/web/server.py) 的 `SUPPORTED_SOURCES` 为准，更多 Python 客户端见 [musicdl/modules](musicdl/modules/)。搜索与播放可用性受平台接口、网络和权限影响；主分支的歌单链接导入不等同于登录账号读取所有收藏歌单。

## 快速启动

### Docker Compose

需要 Git、Docker 和 Docker Compose：

```bash
git clone --branch main https://github.com/ofoz/musicdl.git
cd musicdl
docker compose up -d --build musicdl
docker compose ps
```

打开 [http://127.0.0.1:5050](http://127.0.0.1:5050)。查看运行日志：

```bash
docker compose logs --tail=100 musicdl
```

默认配置在 [docker-compose.yml](docker-compose.yml)：

| 配置 | 默认行为 |
| --- | --- |
| 端口 | `127.0.0.1:5050:5050`，仅宿主机本地访问 |
| `downloads/` | 保存曲目注册缓存和启用下载后的音频文件 |
| `musicdl/web/static/` | 以只读目录挂载网页文件 |
| 重启策略 | `unless-stopped` |
| 服务检查 | 容器定期请求首页检查健康状态 |

修改静态页面后可刷新浏览器；Python、依赖或 Dockerfile 变更后需重新构建镜像。

### Linux 本地运行

推荐使用 Python 3.11，并在当前操作系统内创建虚拟环境：

```bash
git clone --branch main https://github.com/ofoz/musicdl.git
cd musicdl
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
python -m pip install -e .
python -m musicdl.web --host 127.0.0.1 --port 5050 --no-browser
```

`musicdl-web` 与 `python -m musicdl.web` 使用同一入口。Web 前端无需 npm 安装或打包。

### 手机访问局域网

电脑与手机连接同一局域网，从已激活的 Python 环境启动：

```bash
python -m musicdl.web --host 0.0.0.0 --port 5050 --no-browser
```

手机访问 `http://电脑局域网IP:5050`，并确保电脑防火墙允许访问 5050 端口。使用 Docker 时，将端口映射改为 `5050:5050` 后重新启动服务。

网页在线搜索、解析和播放仍需网络连接。二维码相机扫描需要浏览器权限，并可能要求 HTTPS 安全上下文；相机不可用时可改用备份文件导入。

## 公网部署与更新

通过 HTTPS 反向代理到 `127.0.0.1:5050`。Nginx / OpenResty 站点中可使用以下代理段，证书和域名在站点配置中设置：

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

关闭缓冲用于及时传递 SSE 搜索结果。二维码同步的临时数据保存在单个服务进程内存中，当前部署保持单个后端进程。

更新前先导出浏览器歌单，备份服务器上的部署配置和 `downloads/`，然后执行：

```bash
cd /opt/musicdl  # 替换为实际仓库目录
git status --short
git branch --show-current
# 确认当前是 main，且已处理服务器上的本地改动。
git pull --ff-only origin main
docker compose up -d --build musicdl
docker compose ps
docker compose logs --tail=100 musicdl
curl -fsS http://127.0.0.1:5050/api/sources
```

部署 Android 分支的服务器应使用[该分支的更新命令](https://github.com/ofoz/musicdl/blob/feature/android-apk/README.md)，不要用 `main` 覆盖其账号接口和 Android 后端功能。

## 配置与数据

| 参数或环境变量 | 默认值 / 作用 |
| --- | --- |
| `--host` | `127.0.0.1`；局域网访问使用 `0.0.0.0` |
| `--port` | `5050` |
| `--work-dir` / `MUSICDL_DOWNLOAD_DIR` | 下载与曲目缓存目录；默认 `./musicdl_web_downloads` |
| `--no-browser` | 不自动打开浏览器 |
| `MUSICDL_DIRECT_URL_TTL` | 直链过期判定时间，默认 900 秒 |
| `MUSICDL_ALLOW_DOWNLOAD` | 默认关闭；设为 `1` 可允许服务端下载接口 |

**网页下载入口默认隐藏。** 如需启用，除设置 `MUSICDL_ALLOW_DOWNLOAD=1` 外，还需把 [app.js](musicdl/web/static/app.js) 中的 `DOWNLOAD_ENABLED` 改为 `true`。默认播放通过服务端解析后跳转到音频 CDN；启用下载或转码后，相应请求会经过服务器处理。

浏览器歌单与服务端曲目缓存分别保存。仅备份服务器的 `downloads/` 不能代替导出浏览器歌单。二维码同步链接有效期为 15 分钟，服务重启会清除未使用的临时同步数据；JSON 备份适合长期保存。

## Android 与账号同步在哪里

如需在手机上安装 APK，或登录网易云、QQ 音乐、酷狗、汽水并读取自建和收藏歌单，请使用 [`feature/android-apk`](https://github.com/ofoz/musicdl/tree/feature/android-apk)。

APK 从 [Build Android APK](https://github.com/ofoz/musicdl/actions/workflows/build-apk.yml) 成功运行的 `SoundFlow-debug-apk` artifact 下载。该工程只通过 GitHub Actions 构建，禁止在本机执行生成 APK 的 Gradle 任务，也不要为本机构建安装或配置 Android SDK。

客户端需要对应分支的后端服务。账号同步是从音乐平台单向读取到当前设备，完整范围和同步规则见[账号同步文档](https://github.com/ofoz/musicdl/blob/feature/android-apk/docs/account-sync.md)。

## 开发入口

```text
musicdl/web/                Flask 服务与网页文件
musicdl/web/server.py       搜索、播放解析、歌词、歌单与同步接口
musicdl/web/static/         原生 HTML、CSS、JavaScript
musicdl/modules/            Python 音源客户端和公共工具
musicdl/musicdl.py          命令行与 Python API 入口
tests/                     功能回归脚本
docs/                      Python 内核文档与资源
Dockerfile                 容器镜像定义
docker-compose.yml         部署配置
```

Python 命令行与 API 保留音源内核的使用方式，见 [Quickstart](docs/Quickstart.md)、[API 文档](docs/API.md) 和 [客户端文档](docs/Clients.md)。

前端修改后刷新页面即可，无需构建。运行 `tests/` 中的检查前先阅读对应文件，部分脚本会连接本地服务或真实音源；不要把真实平台 Cookie、登录二维码或个人歌单写进测试用例和公开日志。反馈问题请说明分支、浏览器、平台以及复现步骤。

## 来源与许可

感谢 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) 提供音源内核。本仓库使用 [PolyForm Noncommercial 1.0.0](LICENSE) 许可；第三方依赖遵循各自许可。
