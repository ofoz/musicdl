# 项目协作约定

## Android APK 构建

- APK 只通过 GitHub Actions 构建，禁止在本机运行会生成 APK 的 Gradle 任务。
- 不要为了本机构建安装或配置 Android SDK；代码改动后使用仓库的 `Build Android APK` 工作流验证。
- APK 和测试报告从对应 GitHub Actions run 的 Artifacts 下载。
- 本机可执行不产出 APK 的静态检查；Android 构建与测试结果以 GitHub Actions 为准。
