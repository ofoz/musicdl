# 六位数字同步码

电脑网页、手机网页在「我的歌单 → 同步码」生成六位码；接收设备点击「我的歌单 → 同步码导入」后输入数字。Android 点击「歌单 → 同步码导入」后输入数字。两端输入区默认收起，再次点击入口可收起。同步码保留前导零，有效期 15 分钟，可在有效期内给多台设备使用；导入后歌单写入接收设备本地存储。

接口继续沿用：

- `POST /api/sync/create`：请求体为现有歌单备份 JSON；响应新增字符串 `sync_code`，保留 `token`、`sync_url`、`expires_in`。
- `GET /api/sync/get/<sync_code>`：支持六位数字码，同时兼容旧版十二位令牌链接。无效格式返回 400，过期或不存在返回 404，查询过于频繁返回 429。

同步数据继续临时存放在服务端进程内存中，重启服务会使尚未导入的同步码失效；接收设备已经保存的歌单不受影响。保持当前单进程服务部署；多个独立 worker/副本需要先共享同步存储。

## 服务器更新

在服务器现有仓库目录操作（README 的示例为 `/opt/musicdl`，如路径不同请修改第一行）：

```bash
cd /opt/musicdl
# 先查看是否有服务器本地改动；如有，备份并处理后再切换分支。
git status --short
git fetch origin feature/android-apk
git switch feature/android-apk
git pull --ff-only origin feature/android-apk
docker compose up -d --build musicdl
```

本次包含后端 Python 改动，必须重建容器。1Panel 编排同样需要重新构建；仅重启旧镜像或只刷新网页不会更新接口。更新完成后刷新网页，必要时清除该页面的旧缓存。

使用无真实歌单的空数据确认服务已更新：

```bash
curl -fsS https://music.dbas.fun/api/sync/create \
  -H 'Content-Type: application/json' \
  --data '{"playlists":[],"preferences":{}}'
```

响应应包含 `"sync_code":"六位数字"`。再在网页生成包含真实歌单的新码，并在手机输入；更新前生成的码需要重新生成。
