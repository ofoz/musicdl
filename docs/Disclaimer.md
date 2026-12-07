# 使用说明与声明

SoundFlow 基于 CharlesPikachu/musicdl 的 Python 音源内核开发。本仓库的使用、修改和分发以根目录 [LICENSE](https://github.com/ofoz/musicdl/blob/feature/android-apk/LICENSE) 的 PolyForm Noncommercial 1.0.0 条文为准；账号协议依赖各自的来源及许可证见 [NOTICE](https://github.com/ofoz/musicdl/blob/feature/android-apk/musicdl/web/account_gateway/NOTICE.md)。保留上游版权和许可声明，本文不另行改写许可条件。

本分支包含 Web 服务、Android 与 iOS 源码，能够生成 APK / IPA，不能描述为「不分发可执行程序」。Android 构建产物由 GitHub Actions 提供，iOS 当前通过 xtool 构建后另行签名安装。

程序会按使用方式保存数据：服务端可保存曲目缓存、启用下载后的音频、加密的平台凭据与歌单快照；客户端保存歌单和设置，启用下载时可保存音频。播放还可能通过后端流接口转发，所以不能承诺「不存储、不转发任何内容」。存储位置、下载开关及备份边界见[主 README](https://github.com/ofoz/musicdl/blob/feature/android-apk/README.md)。

平台登录由用户在官方 App 内确认，服务端读取当前账号可访问的歌单。音乐及歌词等内容的权利属于相应权利人，平台接口、账号权限、会员、版权、地区和网络限制可能影响读取或播放。请通过授权方式访问内容，遵守适用的法律、许可及平台条款。

发现版权、隐私或安全问题时，可通过[项目问题入口](https://github.com/ofoz/musicdl/issues)提供必要的说明和复现信息；不要公开 Cookie、登录令牌、可用二维码、密钥或个人歌单数据。
