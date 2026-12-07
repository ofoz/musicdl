# 文档核对与验证边界

核对日期：2026-12-07。范围为 `feature/android-apk` 的 README、docs、示例 README、协作约定与协议依赖说明；以仓库实际代码、配置及下列构建证据为依据，不对线上服务或第三方平台当前可用性作未经实测的保证。

## 当前版本与证据来源

| 项目 | 当前记录 | 依据 |
| --- | --- | --- |
| Python 内核 | 2.14.2 | [musicdl/__init__.py](https://github.com/ofoz/musicdl/blob/feature/android-apk/musicdl/__init__.py)，不是 Android / iOS 版本 |
| Android | 2.7.0 / 23，最低 API 24 | [app/build.gradle](https://github.com/ofoz/musicdl/blob/feature/android-apk/android/app/build.gradle) |
| iOS | 1.1.0 / 13，最低 iOS 17 | [Info.plist](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/Info.plist)、[Package.swift](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/Package.swift) |
| 账号依赖 | Node 24，网易云 4.41.1、QQ 3.3.5、酷狗固定提交、汽水 0.2.2 | [package.json](https://github.com/ofoz/musicdl/blob/feature/android-apk/musicdl/web/account_gateway/package.json)、[NOTICE](https://github.com/ofoz/musicdl/blob/feature/android-apk/musicdl/web/account_gateway/NOTICE.md) |
| APK 构建 | 仅 GitHub Actions；API 29 / 34 设备测试独立检查 | [build-apk.yml](https://github.com/ofoz/musicdl/blob/feature/android-apk/.github/workflows/build-apk.yml) |
| IPA 构建 | 本地 xtool release 构建，另行签名；没有 iOS CI | [build-ipa.sh](https://github.com/ofoz/musicdl/blob/feature/android-apk/ios/build-ipa.sh)、[iOS 说明](ios.md) |

## 本次纠正的文档偏差

- README 补齐 iOS 工程、依赖后端、签名安装、数据存储与实际未对齐项，不再只描述 Web / Android。
- Android / iOS 抽卡更新为全屏、最多 36 张展示卡、约 3 秒翻牌与居中放大；卡牌数量还受真实歌单数及屏幕容量限制，音频起播受网络影响。网页动效不按原生端描述覆盖。
- 账号及同步码文档区分网页、Android、iOS 的入口、保存二维码和刷新按钮，记录 iOS build 13 在线生成字段映射修复及尚未对齐的平台镜像合并行为。
- Android 歌词说明改为当前日间封面与歌词组合、夜间歌词剧场及 2D / 3D 控制，不再沿用 2.2.1 的封面切换按钮。
- 删除当前运行指南里的本地 Gradle APK 构建命令；历史记录保留原日期和当时结果，不能当作当前执行建议。
- 上游 Python 安装、客户端参考、更新日志及作者资料与 SoundFlow 当前文档分开；源码安装指向本分支，示例目录链接改为仓库内真实路径。
- 纠正免责声明中「不分发可执行文件」「不存储内容」与本分支 APK、IPA、下载和缓存机制相矛盾的表述，许可证及上游署名保留。

## 已确认的构建与测试状态

### Android：APK 构建成功，设备测试仍失败

代码 `f9b84e6` 的 [Actions run 47839989017](https://github.com/ofoz/musicdl/actions/runs/47839989017) 已结束：`build` 成功，包含后端 / Web / 协议层检查、JVM 测试及 APK 打包；`device-tests (29)`、`device-tests (34)` 都失败，因此整条工作流为失败，不能宣称当前全部 UI 回归通过。

已从 API 34 日志确认失败涉及空歌单页寻找「新建歌单」、标题 / 标签文字色及按钮主题断言。本轮修改 iOS 与文档，没有修改或跳过这些 Android 测试。APK 已在上一轮覆盖安装至 TYH211U 并确认启动；这不等于所有业务功能验收通过。

### iOS：build 13 构建、同步码契约及选池回归通过，真机待验收

本机 Swift 6.4.3 / xtool 1.24.0 成功构建 1.1.0 / 13；真实 Flask 响应与 Swift 生产模型的 2 项契约回归、歌单筛选回归、IPA 完整性、包名、版本及 16 个图标校验通过。该构建尚未在 iPhone 上完成签名后的验证。用户早先版本的安装、QQ 账号导入反馈只属于对应版本及场景，不移用为 build 13 的完整验收。

### 文档站、示例及后端回归

- 27 份 Markdown / RST 的仓库目标链接共 101 处均存在；190 段 Python 示例通过去除公共缩进后的语法解析，1 段 JSON 可解析，49 段 Shell 通过 `bash -n`。这些检查不执行示例里的外部请求或安装命令。
- `Clients.md` 的 57 个客户端名与 `MusicClientBuilder.REGISTERED_MODULES` 一致，`docs/index.rst` 已纳入全部 `docs/*.md`。
- 在独立 Python 3.12.16 环境中安装 `docs/requirements.txt`，使用 Sphinx 5.0.0 执行 `python -m sphinx -E -n -W --keep-going -b html docs <输出目录>`，严格构建通过。文档站外的源码链接改为本分支 GitHub 地址，未屏蔽缺失目标警告。旧版 Markdown 依赖仍输出 `pkg_resources` 弃用及解析器 `UserWarning`；本次不宣称依赖警告已清除。Python 3.14 因旧版 Sphinx 依赖 `imghdr` 无法构建，站点配置仍使用 Python 3.11。
- 后端账号 20 项、同步码 6 项、榜单 9 项单元测试通过；Web 歌单备份、媒体会话、授权跳转、登录界面与 Node 协议网关回归通过。另新增上述 2 项 iOS 同步码契约回归，真实响应验证不使用线上数据。
- `git diff --check` 通过。

### 外部运行与历史记录

- 本轮未重启线上服务、未实际重建 Docker 镜像，也未登录音乐平台重跑授权；部署命令按配置及源码核对。
- 文档中的上游站点、第三方接口、外部截图及历史链接不构成当前可达性保证；CLI 客户端名与注册表核对，示例语法检查不能替代实际搜索下载。
- [账号验收记录](account-sync-validation.md) 与两份阶段计划保存历史范围、日期和测试数；本地服务端口、临时备份位置及「未推送」均描述当时状态。
- iOS 的已知差异详见 [ios.md](ios.md)，不能把页面存在某按钮等同于功能已可用。
