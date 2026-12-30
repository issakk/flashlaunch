# 闪启 · FlashLaunch

极速应用启动器：**T9 九宫格 / 全拼 / 拼音首字母 / 智能子序列** 搜索本机应用，一点即开。
纯本地存储，不上传任何数据；只有你手动点「检查更新」时才会访问 GitHub。

## 功能

| 功能 | 说明 |
| --- | --- |
| 应用列表 | 读取全部有启动入口的应用（含系统应用）；同包多入口时取启用中的启动组件（不会把 F-Droid 隐藏的「计算器」别名当成应用） |
| 多模搜索 | 中文直接匹配、全拼 `weixin`、首字母 `wx`、T9 数字 `93494`、子序列 `wxtb` → 微信淘宝 |
| 半屏面板 | 启动即底部面板，上方留空可直接看到桌面；高度 35%~95% 可调，点空白处退出 |
| 九宫格键盘 | 5 行：⚙ 设置 / ⌄ 收起 / ⌫ 退格 + 1-9（ABC…）+ ✕ 清空 / 0 / ➤ 打开，极淡底色，字号随键盘高度自适应 |
| 隐藏应用 | 长按 → 隐藏；隐藏项从主网格消失，收进独立的「已隐藏的应用」页，可逐个恢复 / 全部恢复，点一下也能直接启动 |
| 隐藏分组 | 把一批应用放进具名分组，组内一个开关整体隐藏/显示；分组编辑支持筛选、增删成员、改名、删除 |
| 冻结应用 | 长按 → 冻结 / 解冻（Shizuku 或 Root）；冻结的应用点击后自动解冻再打开 |
| 排序 | 空查询默认按**启动次数**排（永久累计、不衰减，可关，关了按拼音），查询时按匹配分数排 |
| 启动次数 | 长按应用，菜单顶部显示「已启动 N 次」（没启动过显示「还没启动过」）；同一菜单可「重置启动次数」，只清这一个应用 |
| 检查更新 | 设置 →「检查更新」读取 GitHub 最新 Release，有新版直接下载 APK 并交给默认安装器（系统安装器或 InstallerX/InstallerX Revived 等第三方）；不自动检查、不上传任何信息 |
| 新装提醒 | 新装应用右上角红点并临时置顶，10 分钟后自动回归正常排序 |
| 固定网格 | 空查询和检索中都是同一个图标网格，不切换成列表 |
| 排列设置 | 每行 3~8 列；图标大小 70%~150% 单独可调（按格子宽度自动封顶）；键盘高度占面板 35%~80% |

## 使用

1. 从桌面图标启动 → 屏幕底部升起面板，上方保持透明（能看到桌面）
2. 键盘直接按 T9 数字：`99` → 微信/微信读书…；`93494` → 微信
3. 点某个图标 → 面板关闭，目标应用全屏打开
4. 按返回键 → 直接退出面板（面板外的区域本来就属于桌面，可以正常操作）
5. 键盘左上角 ⚙ → 设置；拖「启动面板高度」可 35%~95% 实时调整
6. 打到一半按 `➤` 直接打开第一个匹配项，不用再瞄准图标
7. 每敲一个键，结果网格自动回到顶部，永远从最匹配的开始
8. 长按任意图标 → 顶部显示启动次数；菜单底部可单独重置这个应用的次数（不影响其他应用）
9. 设置页底部「检查更新」→ 有新版本时下载并交给默认安装器（系统安装器 / 已锁定的 InstallerX 等，多个时由系统弹选择器）

## 搜索算法

每个应用在加载时预计算 4 个检索串：

```
微信         -> label=微信      pinyinFull=weixin  pinyinInitials=wx  t9Initials=99
Google Maps  -> label=google maps pinyinFull=googlemaps pinyinInitials=gm
F-Droid      -> label=f-droid     pinyinFull=fdroid      pinyinInitials=fd  t9Full=337643
```

打分优先级：标签精确 > 标签前缀 > 首字母前缀 > 全拼前缀 > T9 前缀 > 包含 > 子序列。
同级时标签更短者优先。
应用名里的连字符在 T9 里忽略：F-Droid 可敲 `337643`，也可把 1 键当 `-` 照敲
（`3137643`，查询里的 `1` 会在匹配时忽略）。

拼音表来自 [mozillazg/pinyin-data](https://github.com/mozillazg/pinyin-data)，
由 `tools/gen_pinyin.py` 生成 57KB 的 `app/src/main/assets/pinyin.dat`
（U+3400–U+9FFF 全部 26712 个汉字，409 个无声调音节），无第三方拼音依赖。


## 性能

- **检索**：搜索只在缓存的「可见 + 已排序」列表上跑；隐藏/冻结过滤只在开关、隐藏名单或应用列表变化时重算一次
- **打分**：`maxLength` 预筛——查询比应用最长检索串还长时直接跳过；真正的打分在 `Dispatchers.Default` 完成，新按键会取消上一次任务，主线程不阻塞
- **首帧**：`AppsViewModel` 挂在 `Application` 上，面板关闭只是 activity 结束，下次打开直接用内存里的列表和排序（不再重扫 PackageManager）；进程被杀后回退到 `filesDir/apps_cache.v1` 快照（约 15KB）
- **刷新**：`onResume` 与包广播共用一轮串行扫描，广播成串时只补跑一轮；扫描只做一次 `queryIntentActivities`，`ApplicationInfo` 直接取 `ResolveInfo` 里的，不再每个应用一次 IPC。之后逐项比对包名 / Activity / 标签 / 冻结状态，完全一致就跳过状态更新，网格不重组
- **图标**：按屏幕密度解码（52dp 等效，夹在 96~208px），缓存按字节计（堆的 1/8，4~24MB 封顶）而不是按张数；解码限 2 个线程并预取下一屏，安装/更新后按包名失效
- **冻结**：点击后立刻在本地翻转状态（一帧生效），`pm` 在后台执行，失败自动回滚；`pm` 调用串行化，点击打开会先等长按的冻结/解冻落地，解冻后启动失败会短暂重试
- **排序**：启动次数存成 `pkg=次数=最近一次时间`，直接按次数降序（永久累计，不再按时间衰减）；新装应用另存一份 `pkg=首次看到时间`，10 分钟内置顶 + 红点，已卸的应用会从这份记录里删掉（重装算新）

## 冻结 / 解冻

Android 没有公开 API 让普通应用禁用别的应用，因此通过外部身份执行 `pm`：

```sh
pm disable-user --user 0 <pkg>   # 冻结
pm enable --user 0 <pkg>         # 解冻
```

两条通道，自动择一（设置页可看当前生效的通道）：

1. **Shizuku（推荐，免 Root）** —— 装了 Shizuku 并在其中启动服务后，设置页点「授权」；
   之后以 shell 用户（uid 2000）执行 `pm`。用的是 `dev.rikka.shizuku:api` +
   `ShizukuProvider`（manifest 里 `${applicationId}.shizuku`）。
2. **Root** —— `su -c` 执行同样的命令。`su` 探测结果会缓存，避免每次回前台都弹授权框。

两者都不可用时，长按菜单里的冻结项置灰并提示「需要 Root / Shizuku」。

长按切换和点击打开共用一把锁：刚冻结/刚解冻就马上点击会等这条 `pm` 执行完再判断是否解冻并启动，不会出现「等状态刷新后才能打开」。

## 安装

Actions 每次构建产出两个包，**都已签名、都能直接装**：

| 包 | applicationId | 说明 |
| --- | --- | --- |
| `app-debug.apk` | `com.flashlaunch.debug` | 体积略大（含调试工具），可与正式包共存 |
| `app-release.apk` | `com.flashlaunch` | 正式包 |

签名用的是仓库自带的自签名证书 `app/keystore/flashlaunch.p12`（见该目录 README），
所以每次构建的签名一致，可以直接覆盖升级。CI 里有 `apksigner verify` 兜底，
万一签名丢了会直接红。

## 更新

- 应用内：设置 →「检查更新」。请求 `https://api.github.com/repos/issakk/flashlaunch/releases/latest`，
  拿最新 Release 的 tag 与 `BuildConfig.VERSION_CODE` 比大小；有新版就下载 `app-release.apk`
  交给默认安装器。API 被限流（共享 IP 常见）时退回读 `releases/latest` 的 302 Location
  取 tag，安装包走 `releases/latest/download/app-release.apk`，只是没有更新说明。
  检查是手动的，不后台联网、不上报任何东西。没有新版或检查失败时会弹窗说明，不会静默。
- 安装是标准的 `ACTION_VIEW` + `application/vnd.android.package-archive` 意图（`FileProvider`
  给读权限），所以谁是你的默认安装器就谁接：系统安装器，或者 InstallerX / InstallerX Revived
  这类已锁定为默认的第三方安装器；有多个处理器且没设默认时，系统会弹选择器。第三方特权安装器
  不需要本应用拥有“安装未知应用”权限，所以这里不提前拦截。
- CI：每次 push 到 `main` 构建成功后自动发 Release，**tag 就是 versionCode**（`v17`），
  标题是 `v0.10.0`，附 `app-release.apk`；同一 versionCode 重复构建会覆盖已有 Release 的 APK。
  所以「发新版」的动作就是提 `versionCode` / `versionName`。
- 系统安装器自己在接手时要求“允许安装未知应用”；第三方特权安装器（Shizuku/Root）则不要求本应用授权。

## 构建

**本仓库不发本地构建**（本机也不装 Android SDK），所有编译验证都在 GitHub Actions 完成（`.github/workflows/android.yml`）：

- 改完就推：任何改动（代码 / 文档 / 版本号）commit 后直接 push 到 `main`
- push 到 `main` → 构建 `assembleDebug` + `assembleRelease`
- 同一个 push 成功后自动发 GitHub Release（tag = versionCode，附 `app-release.apk`），供应用内「检查更新」读取
- 产物同时在 Actions 运行页面的 Artifacts 里
- 构建失败时，CI 会把日志尾部作为 **commit comment** 贴回来，方便直接排错
- 同一 workflow 里的 `ui-smoke` job 会把 debug APK 装进 tinydroid（轻量 Android 11 兼容层，不需要 KVM/模拟器），
  用 adb 跑启动 → 设置页 → T9 搜索 → 清空的冒烟检查；截图、UI dump、logcat 上传为 `tinydroid-smoke` artifact，
  失败同样贴 commit comment

本地不跑 `gradle` / `./gradlew`，推送前只复核 diff 和调用点。

## 环境

- Kotlin 2.1.20 · Jetpack Compose (BOM 2025.04.01) · AGP 8.9.1 · Gradle 8.13
- minSdk 26 · targetSdk 35 · JDK 17
- debug 包名 `com.flashlaunch.debug`，可与 release 包共存

## 目录

```
app/src/main/java/com/flashlaunch/
├── MainActivity.kt
├── FlashLaunchApp.kt   进程级 AppsViewModel 持有者
├── data/        AppEntry / AppRepository / PinyinDict / Prefs / Usage / Updater
├── search/      Matcher（打分与 T9）
├── system/      RootShell（su 桥）
└── ui/          HomeScreen / SettingsScreen / AppsViewModel / IconCache / Theme
tools/gen_pinyin.py   生成拼音资产
```

## 后续

- [ ] 收藏栏（置顶常用应用）
- [ ] 快捷设置磁贴 / 桌面小工具 / 通知栏唤起
- [ ] 悬浮窗快捷唤醒
- [x] Shizuku 免 Root 冻结
- [ ] 应用活动（Activity）跳转与收藏
