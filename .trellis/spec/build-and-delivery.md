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
