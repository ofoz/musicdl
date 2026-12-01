# 账号协议依赖

SoundFlow 自行实现会话归属、加密存储与只读歌单适配，未复制 liziair 的登录业务实现。

- `@neteasecloudmusicapienhanced/api` 4.41.1，MIT：<https://github.com/neteasecloudmusicapienhanced/api-enhanced>。原许可证随附 `LICENSE.netease`。
- `@yakult-green-tea/qq-music-api` 3.3.5，MIT：<https://github.com/yakult-green-tea/qq-music-api>。原许可证随附 `LICENSE.qq`；上游 `ATTRIBUTION.md` 随 npm 发布包保留。
- `kugoumusicapi` 1.6.0，MIT：<https://github.com/MakcRe/KuGouMusicApi>，锁定 v1.6.0 对应提交 `fe1838ae58ea69f84941ffa8758a34a9121bb2ea` 的源码压缩包。原许可证随附 `LICENSE.kugou`。
- `qishui-music-api` 0.2.2，MIT：<https://github.com/GSQZ/qishui-music-api>。原许可证随附 `LICENSE.qishui`。2026-12-01 核查时上游仓库已停止维护，当前锁定 npm 发布包；升级时需重新检查内部客户端和授权入口。

完整依赖版本与来源由 `package-lock.json` 记录。传递依赖各自的许可证保留在安装包中。本次不引入 AGPL 的波点协议包。
