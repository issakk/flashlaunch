# FlashLaunch · 构建与交付

## 规则（已确认）

- Android 构建**只在 GitHub Actions** 完成，本地不编译（本机无 Android SDK）。
- 任何改动（代码 / 文档 / 版本号）完成后直接 commit 并 push 到 `origin main`，由
  `.github/workflows/android.yml` 跑 `assembleDebug` + `assembleRelease`。
- CI 失败时日志尾部会作为 commit comment 贴回来，按提示修复后继续推。
- 推送前只做轻量自查：`git diff` 复核、`grep` 确认调用点与文案同步；不跑本地构建、不装 APK。

## 已知产物

- `app-debug.apk`（`com.flashlaunch.debug`）与 `app-release.apk`（`com.flashlaunch`），
  均用仓库自带 `app/keystore/flashlaunch.p12` 签名，可覆盖升级。
- 版本号在 `app/build.gradle.kts`：feature 提 minor、fix/perf 提 patch，并各加 1 个 versionCode。
- push 到 `main` 构建成功后，CI 自动发布 GitHub Release：**tag = `v<versionCode>`**、标题 `v<versionName>`、
  附 `app-release.apk`；同一 versionCode 重复构建就 `gh release upload --clobber` 覆盖。
- 应用内「检查更新」（设置页）读 `releases/latest`，用 tag 里的 versionCode 与 `BuildConfig.VERSION_CODE`
  比较；下载后用 `FileProvider` 把 APK 作为 `application/vnd.android.package-archive` 的 `ACTION_VIEW`
  意图交给默认安装器（系统安装器或已锁定的 InstallerX 等第三方），不提前用 `canRequestPackageInstalls()`
  拦截。检查是手动的，是应用里唯一的联网行为。
