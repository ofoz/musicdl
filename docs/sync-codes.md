# 六位数字同步码

核对日期：2026-12-07。网页在「我的歌单 → 同步码」生成六位码，在「导入与管理 → 同步码导入」输入接收；Android / iOS 从「歌单 → 导入与管理」进入同步面板。网页输入区可收起，原生端使用独立面板，不能一概描述为同一个折叠交互。同步码保留前导零，有效期 15 分钟，可在有效期内给多台设备使用；导入后写入接收设备本地存储。

**iOS build 13 修复**：`SoundFlowAPI.createSync` 统一使用 `SyncCreateResponse`，将 `sync_code`、`sync_url`、`expires_in` 映射为界面需要的同步码、二维码链接及有效期，解决旧版按 `code`、`url` 解码失败的问题。真实后端响应与 Swift 生产模型的契约回归已通过，手机签名安装后仍需验证显示和扫码导入，见 [iOS 说明](ios.md)。

网页生成后与 Android 一样显示「剩余 14 分 59 秒」倒计时，使用接口的 `expires_in` 作为有效期；后台标签页恢复时按截止时间校正。过期后六位码和二维码显示失效提示，停用图片保存入口；点击「重新生成」可获取新码并重置倒计时。网页不再显示复制同步码或复制链接按钮，改为提示「扫描二维码或输入同步码同步歌单。」。离线 SF1 二维码不显示在线有效期，关闭弹窗后清理计时器。 夜间同步码区域复用网页现有深灰背景、边框与文字变量，与弹窗保持同一色系；日间保持原有浅色样式。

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

首次启用六位同步码包含后端 Python 改动，必须重建容器；仅重启旧镜像或刷新网页不会更新接口。若某次更新只改网页倒计时或提示文字，当前 Compose 已挂载静态目录，拉取后刷新网页即可；不能将该规则套用于后端改动。此次 iOS 在线生成修复只需升级到 build 13，已提供上述字段的服务器无需更新。

使用无真实歌单的空数据确认服务已更新：

```bash
curl -fsS https://music.dbas.fun/api/sync/create \
  -H 'Content-Type: application/json' \
  --data '{"playlists":[],"preferences":{}}'
```

响应应包含 `"sync_code":"六位数字"`。再在网页生成包含真实歌单的新码，并在手机输入；更新前生成的码需要重新生成。
