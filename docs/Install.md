# Musicdl Installation

本文区分 SoundFlow 分支安装与上游 Python 内核资料，核对日期为 2026-12-07。Web / Android / iOS 的运行和打包入口见[主 README](https://github.com/ofoz/musicdl/blob/feature/android-apk/README.md)；下方可选工具只用于指定 Python 音源，不是安装手机 App 的通用前提。

#### Environment Requirements

- Operating system: Linux, macOS, or Windows.
- Python：推荐与 Docker 一致的 3.11；安装[本仓库 requirements.txt](https://github.com/ofoz/musicdl/blob/feature/android-apk/requirements.txt)。依赖包含本地扩展，其他 Python / 系统组合是否有可安装的轮子需实际验证。
- SoundFlow 账号服务需要 Node 24 及 npm；`requirements.txt` 包含 `nodejs-wheel`，现有 Node 可通过 `SOUNDFLOW_NODE` 指定。

#### Installation Instructions

安装当前 SoundFlow 分支：

```bash
git clone --branch feature/android-apk https://github.com/ofoz/musicdl.git
cd musicdl
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
python -m pip install -e .
npm ci --prefix musicdl/web/account_gateway --omit=dev --ignore-scripts --no-audit --no-fund
python -m musicdl.web --host 127.0.0.1 --port 5050 --no-browser
```

以上虚拟环境激活命令用于 Linux / macOS；Windows 使用 `.venv\Scripts\Activate.ps1` 或对应终端命令。不能跨系统复用虚拟环境。`pip install musicdl` 或安装 CharlesPikachu 上游仓库取得的是上游包，不等于本分支，也不包含这里新增的 Android / iOS 工程及账号服务改动。Docker 方式见[主 README](https://github.com/ofoz/musicdl/blob/feature/android-apk/README.md)。

#### 上游 Python 音源的可选工具

以下保留工具用途和安装参考；外部下载页、包管理器和第三方音源未在本轮逐一重新验证。是否需要及具体调用参数以选用的客户端源码为准，不表示安装工具后即可取得受限内容。

Certain music clients supported by musicdl require extra CLI tools to function correctly, mainly to decrypt encrypted search and download requests, as well as protected audio files. These tools include:

- [FFmpeg](https://www.ffmpeg.org/) is a cross-platform command-line tool for processing audio and video. The official FFmpeg site provides source code and links to ready-to-use builds for different platforms.
  
  Required By:

  - [AppleMusicClient](https://music.apple.com/)
  - [MOOVMusicClient](https://moov.hk/)
  - [SoundCloudMusicClient](https://soundcloud.com/discover)
  - [StreetVoiceMusicClient](https://www.streetvoice.cn/)
  - [TIDALMusicClient](https://tidal.com/)
  
  Install Guidance:
  
  - Windows: Download a build from the [official site](https://ffmpeg.org/download.html), extract it, and add the "bin" directory to your `PATH`.
  - macOS: `brew install ffmpeg`
  - Ubuntu / Debian: `sudo apt install ffmpeg`
  
  Verify that the installation was successful:
  
  ```bash
  ffmpeg -version
  ```
  
  If version information is shown, FFmpeg was installed successfully.

- [Node.js](https://nodejs.org/en) is a cross-platform JavaScript runtime used to run JavaScript outside the browser.

  Required By:
  
  - [YouTubeMusicClient](https://music.youtube.com/)
  
  Install Guidance:
  
  - Windows: Download and install it from the [official Node.js site](https://nodejs.org/en/download).
  - macOS: Download and install it from the [official Node.js site](https://nodejs.org/en/download).
  - Linux: Follow the installation guidance on the [official Node.js site](https://nodejs.org/en/download).
  
  Verify that the installation was successful:
  
  ```bash
  node -v
  npm -v
  ```
  
  If both commands print version information, Node.js was installed successfully.

- [N_m3u8DL-RE](https://github.com/nilaoda/N_m3u8DL-RE) is a cross-platform stream downloader for MPD, M3U8, and ISM.

  Required By:
  
  - [AppleMusicClient](https://music.apple.com/)
  - [MOOVMusicClient](https://moov.hk/)
  - [SoundCloudMusicClient](https://soundcloud.com/discover)
  - [TIDALMusicClient](https://tidal.com/)
  
  Install Guidance:
  
  - Windows: Download a prebuilt binary from the [official Releases page](https://github.com/nilaoda/N_m3u8DL-RE/releases).
  - macOS: Download a prebuilt binary from the [official Releases page](https://github.com/nilaoda/N_m3u8DL-RE/releases).
  - Linux: Download a prebuilt binary from the [official Releases page](https://github.com/nilaoda/N_m3u8DL-RE/releases).
  - Arch Linux: `yay -Syu n-m3u8dl-re-bin` or `yay -Syu n-m3u8dl-re-git`
  
  Verify that the installation was successful:
  
  ```bash
  N_m3u8DL-RE --version
  ```
  
  If version information is shown, N_m3u8DL-RE was installed successfully.

- [Bento4](https://www.bento4.com/downloads/) is a full-featured MP4 and MPEG-DASH toolkit. In this setup, its mp4decrypt tool is required by amdecrypt and N_m3u8DL-RE.

  Required By:
  
  - [AppleMusicClient](https://music.apple.com/)
  - [MOOVMusicClient](https://moov.hk/)
  - [SoundCloudMusicClient](https://soundcloud.com/discover)
  - [TIDALMusicClient](https://tidal.com/)
  
  Install Guidance:

  - Windows: Download the binaries from the [official Bento4 downloads page](https://www.bento4.com/downloads/).
  - macOS: Download the binaries from the [official Bento4 downloads page](https://www.bento4.com/downloads/), or install with `brew install bento4`.
  - Linux: Download the binaries from the [official Bento4 downloads page](https://www.bento4.com/downloads/).
  
  Verify that the installation was successful:
  
  ```bash
  mp4decrypt
  ```
  
  If usage or version information is shown, Bento4 was installed successfully.

- [amdecrypt](https://github.com/CharlesPikachu/musicdl/releases/tag/clitools) is a command-line tool for decrypting Apple Music songs in conjunction with a wrapper server.
  
  Required By:
  
  - [AppleMusicClient](https://music.apple.com/)
  
  Install Guidance:

  - Prerequisite: Make sure [Bento4](https://www.bento4.com/downloads/) is installed first, and mp4decrypt is available in your `PATH`.
  - Windows: Download the binary from the [musicdl clitools release](https://github.com/CharlesPikachu/musicdl/releases/tag/clitools), extract it, and add it to your `PATH`.
  - macOS: Download the binary from the [musicdl clitools release](https://github.com/CharlesPikachu/musicdl/releases/tag/clitools), extract it, and add it to your `PATH`.
  - Linux: Download the binary from the [musicdl clitools release](https://github.com/CharlesPikachu/musicdl/releases/tag/clitools), extract it, and add it to your `PATH`.

  Verify that the installation was successful:

  ```bash
  python -c "import shutil; path = shutil.which('amdecrypt'); print(path or 'amdecrypt not found'); raise SystemExit(0 if path else 1)"
  ```

  If the command prints the full path of `amdecrypt` without an error, amdecrypt was installed successfully.

