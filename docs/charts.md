# 首页榜单与平台选择

网页（电脑、手机）和 Android 2.2.5 的榜单区域支持选择 QQ 音乐、网易云音乐、酷狗音乐。首次打开默认 QQ 音乐；网页通过 localStorage、安卓通过独立 SharedPreferences 保存选择，重新进入时恢复。榜单平台与搜索音源互不关联。

| 平台 | 榜单 | 当前显示范围 |
| --- | --- | --- |
| QQ 音乐 | 热歌榜、飙升榜、新歌榜、流行指数榜 | 各前 100 首 |
| 网易云音乐 | 热歌榜、飙升榜、新歌榜、原创榜 | 各前 100 首 |
| 酷狗音乐 | TOP500、飙升榜、新歌榜、内地榜 | 各第一页，当前上游返回 30 首 |

切换平台时加载该平台的榜单，不替换当前播放队列。点击歌曲或「播放全部」后，该榜曲目进入播放队列，支持上一首、下一首和后台播放。保留各平台原始曲目标识、歌手与版本，音频和歌词复用本站已有解析链路；个别曲目是否能播放取决于现有音源可用性。

榜单数据取自各平台官网：QQ `musicToplist.ToplistInfoServer/GetDetail`、网易云 `api/playlist/detail`、酷狗移动站 `rank/info`。按平台和榜单独立缓存 10 分钟；上游短时不可用时可显示最近一天内的实际缓存并标注。上游异常不会悄悄替换成其他平台榜单。汽水尚未接入榜单来源。

接口：

- `GET /api/charts` 返回 `platforms` 平台目录与 `charts` 榜单目录；QQ 四榜仍排在最前，原 QQ 榜单地址继续可用。
- 榜单目录带 `platform`、`source`、`source_label`、`tone`。
- `GET /api/charts/<chart_id>` 返回排名曲目、日期与 `/api/stream/<token>`。
- 固定白名单 12 张榜单，不接受任意第三方 URL。

## 部署

在服务器现有 musicdl 仓库目录执行：

```bash
git pull --ff-only origin feature/android-apk
docker compose up -d --build musicdl
curl -fsS https://music.dbas.fun/api/charts
```

本次更新了后端逻辑，需要重建容器。部署后强制刷新网页，安卓覆盖安装 2.2.5，保留现有歌单。旧后端只提供 QQ 四榜时，新客户端仍可显示 QQ 榜单；后端更新后重新打开客户端，即可选择三个平台。
