# Android 原生歌词

核对日期：2026-12-07，适用 Android 2.7.0 / 23。当前界面由 [PlayerUi.kt](https://github.com/ofoz/musicdl/blob/feature/android-apk/android/app/src/main/java/com/dbas/soundflow/ui/PlayerUi.kt) 与 [LyricsPane.kt](https://github.com/ofoz/musicdl/blob/feature/android-apk/android/app/src/main/java/com/dbas/soundflow/ui/LyricsPane.kt) 实现：日间同时呈现方形封面与歌词，窄屏上下排布、宽屏左右排布；夜间进入歌词剧场，并可切换 2D / 3D。旧版「显示封面 / 显示歌词」切换不再是当前入口。

- 复用现有 `/api/lyric/<token>`，附带曲名、歌手、平台和曲目标识；旧歌单播放 token 失效时仍能查歌词。
- LRC 随当前播放位置高亮并滚动。支持多时间标签、毫秒时间、offset、同时间译文、普通文本。
- 点击有时间轴的歌词可跳转到该句；手动拖动歌词后暂停自动滚动，点击「跟随播放」恢复。
- 加载中、无歌词和网络失败分别提示，提供重新加载。
- 切歌立即清理上一首状态并取消旧任务；迟到的歌词响应不能覆盖当前曲目。缓存最多 32 首成功歌词。
- 歌词和进度条共用每 250 毫秒读取的原生播放器位置，暂停、拖动和后台返回后重新定位。
- 夜间全屏隐藏状态栏及导航栏，切回日间或关闭播放器时恢复；空闲时控制栏淡出，触摸恢复。播放器菜单提供刷新歌词，歌词浏览后可恢复跟随。

只修改原生歌词界面且服务器已有上述歌词接口时，无需为界面改动重部署后端。APK 通过 GitHub Actions 构建，包名和签名相同可覆盖安装；卸载或清除数据会删除本地歌单。当前 API 29 / 34 设备测试存在失败，不能把历史截图测试当作当前版本全部通过，详见[文档核对记录](documentation-audit.md)。iOS 歌词不由本文件描述。
