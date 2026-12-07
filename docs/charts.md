# 首页榜单与平台选择

核对日期：2026-12-07。网页（电脑、手机）、Android 2.7.0、iOS 1.1.0 的榜单区域默认支持 QQ 音乐、网易云音乐。首次打开默认 QQ；网页通过 localStorage、Android 通过 SharedPreferences、iOS 通过 UserDefaults 保存选择。榜单平台与搜索音源互不关联，客户端按后端返回的目录展示。

| 平台 | 榜单 | 当前显示范围 |
| --- | --- | --- |
| QQ 音乐 | 热歌榜、飙升榜、新歌榜、流行指数榜 | 请求并截取最多 100 首，以实际返回为准 |
| 网易云音乐 | 热歌榜、飙升榜、新歌榜、原创榜 | 返回结果的前 100 首以内 |
| 酷狗音乐（可选） | TOP500、飙升榜、新歌榜、内地榜 | 请求第一页，pagesize=100，并截取最多 100 首；不保证上游返回满额 |

切换平台时加载该平台的榜单，不替换当前播放队列。点击歌曲或「播放全部」后，该榜曲目进入播放队列，支持上一首、下一首和后台播放。保留各平台原始曲目标识、歌手与版本，音频和歌词复用本站已有解析链路；个别曲目是否能播放取决于现有音源可用性。

榜单数据取自各平台官网：QQ `musicToplist.ToplistInfoServer/GetDetail`、网易云 `api/playlist/detail`、酷狗移动站 `rank/info`。按平台和榜单独立缓存 10 分钟；上游短时不可用时可显示最近一天内的实际缓存并标注。上游异常不会悄悄替换成其他平台榜单。汽水尚未接入榜单来源。

接口：

- `GET /api/charts` 返回 `platforms` 平台目录与 `charts` 榜单目录；QQ 四榜仍排在最前，原 QQ 榜单地址继续可用。
- 榜单目录带 `platform`、`source`、`source_label`、`tone`。
- `GET /api/charts/<chart_id>` 返回排名曲目、日期与 `/api/stream/<token>`。
- 默认白名单 8 张榜单（含可选酷狗共 12 张），不接受任意第三方 URL。

## 部署

在服务器现有 musicdl 仓库目录执行：

```bash
git pull --ff-only origin feature/android-apk
docker compose up -d --build musicdl
curl -fsS https://music.dbas.fun/api/charts
```

更新榜单后端逻辑需要重建容器；只调整客户端界面则安装对应新版。修改 Compose 的榜单环境变量后，重新执行上述启动命令以重建或重新创建容器。网页可强制刷新后读取新目录，原生客户端重新加载首页；不要把旧版 2.2.6 当作当前安装目标。

## 可选酷狗来源

酷狗会向部分境外服务器返回 `outsidetpl.html`（没有曲目数据），因此默认不展示酷狗。仅在服务器能够正常访问其榜单时，将容器环境变量 `SOUNDFLOW_CHART_PLATFORMS` 设为 `qq,netease,kugou` 后重建容器，可额外启用酷狗四榜；默认值为 `qq,netease`。客户端的下拉选项由服务端目录生成，未启用的平台不会出现。汽水仍未接入。
