# QQ 音乐首页榜单

网页（电脑、手机）和 Android 2.2.0 默认首页显示 QQ 音乐热歌榜、飙升榜、新歌榜、流行指数榜。点击榜单查看前 100 首曲目，点击歌曲直接播放；「播放全部」从第一首开始，整张榜单进入队列，支持上一首、下一首和后台播放。榜单保留 QQ 曲目标识、歌手和版本，不用网易云同名曲目替换榜单数据。

榜单元数据读取 QQ 官方 `musicToplist.ToplistInfoServer/GetDetail`，服务端缓存 10 分钟，刷新页面不会反复请求上游。上游短时不可用时可显示最近一天内的实际缓存，并标注缓存状态。元数据公开可见并不代表每首音频都可播放，播放可用性仍由现有音源链路决定。

接口：

- `GET /api/charts` 返回固定四张 QQ 榜单目录。
- `GET /api/charts/qq-hot`（或 `qq-rising`、`qq-new`、`qq-popular`）返回排名曲目、日期和可播放的 `/api/stream/<token>`。
- 不接受任意第三方 URL 作为榜单参数。

## 部署

在服务器现有仓库目录执行（替换第一行实际路径）：

```bash
cd /opt/musicdl
git pull --ff-only origin feature/android-apk
docker compose up -d --build musicdl
curl -fsS https://music.dbas.fun/api/charts
```

本次添加后端接口，需要重新构建容器；部署后刷新网页可见榜单及默认收起的同步码输入区。Android 覆盖安装 2.2.0，保留现有歌单。后端尚未更新时，客户端显示加载失败及重试入口，搜索和个人歌单仍可使用。
