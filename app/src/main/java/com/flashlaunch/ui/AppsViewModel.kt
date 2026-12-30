package com.flashlaunch.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flashlaunch.BuildConfig
import com.flashlaunch.data.AppEntry
import com.flashlaunch.data.AppGroup
import com.flashlaunch.data.AppRepository
import com.flashlaunch.data.AppSnapshot
import com.flashlaunch.data.Prefs
import com.flashlaunch.data.Release
import com.flashlaunch.data.UpdateCheck
import com.flashlaunch.data.Updater
import com.flashlaunch.search.Matcher
import com.flashlaunch.system.PrivilegeMode
import com.flashlaunch.system.PrivilegeStatus
import com.flashlaunch.system.Privileged
import com.flashlaunch.system.RootShell
import com.flashlaunch.system.ShizukuShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

data class UiState(
    val allApps: List<AppEntry> = emptyList(),
    val results: List<AppEntry> = emptyList(),
    /** effective: individually hidden + members of enabled groups */
    val hidden: Set<String> = emptySet(),
    val individualHidden: Set<String> = emptySet(),
    val groups: List<AppGroup> = emptyList(),
    val query: String = "",
    val loading: Boolean = true,
    val showFrozen: Boolean = true,
    val panelHeight: Int = 60,
    val gridColumns: Int = 5,
    val iconScalePercent: Int = 100,
    val keypadPercent: Int = 45,
    /** Rank the idle grid by launch count: permanent, no recency decay. */
    val sortByUsage: Boolean = true,
    /** package -> launch count, so the long-press sheet can show it. */
    val launchCounts: Map<String, Int> = emptyMap(),
    /** Packages installed less than a few minutes ago: red dot + front of the grid. */
    val newApps: Set<String> = emptySet(),
    val keyVibration: Boolean = true,
    val lastLaunchedAt: Long = 0L,
    /** GitHub release check: only runs when the user taps 检查更新. */
    val updateChecking: Boolean = false,
    /** A newer release, kept until the dialog is dismissed or installed. */
    val updateRelease: Release? = null,
    /** One-line check result ("已是最新" / 失败原因), shown as a small dialog. */
    val updateNotice: String? = null,
    /** Download progress 0..100, or null when nothing is downloading. */
    val updateProgress: Int? = null,
    val privilege: PrivilegeStatus = PrivilegeStatus(),
    val message: String? = null,
) {
    val hiddenCount: Int get() = hidden.size
    val frozenCount: Int get() = allApps.count { it.isFrozen }
    val canFreeze: Boolean get() = privilege.canFreeze
}

class AppsViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = AppRepository(app)
    private val prefs = Prefs(app)

    /** Last loaded app list; only replaced when something actually changed. */
    private var loaded: List<AppEntry> = emptyList()
    private var loadedVersion = 0
    private var usageVersion = 0

    /** Filtered + sorted list used for an empty query (cached). */
    private var base: List<AppEntry> = emptyList()
    private var baseKey: BaseKey? = null

    /** In-flight scoring job, cancelled when a newer keystroke arrives. */
    private var searchJob: Job? = null

    /** Serialises `pm disable/enable` so a tap never races a long-press toggle. */
    private val freezeLock = Mutex()

    /** Serialised refresh: package broadcasts like to arrive in bursts. */
    private var refreshJob: Job? = null
    private var refreshPending = false

    /** When the last full scan finished, so a cold start does not scan twice. */
    private var lastLoadAt = 0L

    /** Cached list from the previous run, so the first frame already has icons. */
    private val cachedApps: List<AppEntry> =
        runCatching { AppSnapshot.load(app) }.getOrElse { emptyList() }

    private val _state = MutableStateFlow(
        UiState(
            allApps = cachedApps,
            results = cachedApps,
            loading = cachedApps.isEmpty(),
            showFrozen = prefs.showFrozen,
            hidden = prefs.effectiveHidden(),
            individualHidden = prefs.hiddenApps(),
            groups = prefs.groups(),
            panelHeight = prefs.panelHeight,
            gridColumns = prefs.gridColumns,
            iconScalePercent = prefs.iconScalePercent,
            keypadPercent = prefs.keypadPercent,
            sortByUsage = prefs.sortByUsage,
            newApps = prefs.refreshNewApps(cachedApps.map { it.packageName }),
            keyVibration = prefs.keyVibration,
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // An install/update changes the icon itself, not just the label.
            intent?.data?.schemeSpecificPart?.takeIf { it.isNotEmpty() }?.let(IconCache::invalidate)
            refresh(silent = true)
        }
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        val granted = grantResult == PackageManager.PERMISSION_GRANTED
        _state.update {
            it.copy(message = if (granted) "Shizuku 已授权" else "Shizuku 授权被拒绝")
        }
        refreshPrivilege()
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshPrivilege()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        refreshPrivilege()
    }

    init {
        if (cachedApps.isNotEmpty()) {
            loaded = cachedApps
            recompute()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        try {
            ContextCompat.registerReceiver(
                app,
                packageReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } catch (t: Throwable) {
            // ignore: package broadcasts are a convenience, not a requirement
        }
        try {
            Shizuku.addRequestPermissionResultListener(permissionListener)
            Shizuku.addBinderReceivedListener(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
        } catch (t: Throwable) {
            // Shizuku not installed: every other Shizuku call is guarded anyway
        }
        // with a cached list there is nothing to wait for: keep the grid visible
        refresh(silent = cachedApps.isNotEmpty())
        refreshPrivilege()
    }

    override fun onCleared() {
        try {
            getApplication<Application>().unregisterReceiver(packageReceiver)
        } catch (t: Throwable) {
            // already gone
        }
        try {
            Shizuku.removeRequestPermissionResultListener(permissionListener)
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
        } catch (t: Throwable) {
            // nothing registered
        }
        super.onCleared()
    }

    /** Called every time the panel opens: a launcher should not remember the last query. */
    fun onPanelOpened() {
        val hadQuery = _state.value.query.isNotEmpty()
        // badges expire after a few minutes: drop the ones that timed out
        val apps = loaded.ifEmpty { _state.value.allApps }
        val newApps = if (apps.isEmpty()) {
            _state.value.newApps
        } else {
            prefs.refreshNewApps(apps.map { it.packageName })
        }
        val badgesChanged = newApps != _state.value.newApps
        // a message queued as the previous panel closed should not pop up later
        _state.update { it.copy(query = "", message = null, newApps = newApps) }
        if (hadQuery || badgesChanged) recompute()
    }

    fun onResume() {
        // A cold start already scanned, so do not scan twice in the same breath.
        val fresh = SystemClock.elapsedRealtime() - lastLoadAt < FRESH_SCAN_MS
        if (loaded.isNotEmpty() && !fresh) refresh(silent = true)
        refreshPrivilege()
    }

    fun refresh(silent: Boolean = true) {
        // Coalesce bursts: one scan runs at a time, a second pass is queued
        // instead of two PackageManager scans racing each other.
        if (refreshJob?.isActive == true) {
            refreshPending = true
            return
        }
        refreshJob = viewModelScope.launch {
            do {
                refreshPending = false
                loadAndApply(silent)
            } while (refreshPending)
        }
    }

    private suspend fun loadAndApply(silent: Boolean) {
        lastLoadAt = SystemClock.elapsedRealtime()
        if (!silent) _state.update { it.copy(loading = true) }
        val apps = withContext(Dispatchers.IO) {
            runCatching { repository.load() }.getOrElse { emptyList() }
        }
        // A failed scan must not wipe a grid we already have.
        if (apps.isEmpty() && loaded.isNotEmpty()) {
            _state.update { it.copy(loading = false) }
            return
        }
        val hidden = prefs.effectiveHidden()
        val individual = prefs.hiddenApps()
        val groups = prefs.groups()
        val newApps = withContext(Dispatchers.IO) {
            prefs.refreshNewApps(apps.map { it.packageName })
        }
        val current = _state.value
        val changed = !sameContent(apps, loaded)

        // Nothing moved: skip the state update so the grid is not recomposed.
        if (!changed &&
            current.hidden == hidden &&
            current.individualHidden == individual &&
            current.groups == groups &&
            current.newApps == newApps &&
            current.showFrozen == prefs.showFrozen
        ) {
            if (current.loading) _state.update { it.copy(loading = false) }
            return
        }

        if (changed) {
            loaded = apps
            loadedVersion++
            withContext(Dispatchers.IO) { AppSnapshot.save(getApplication(), apps) }
        }
        _state.update {
            it.copy(
                allApps = apps,
                loading = false,
                showFrozen = prefs.showFrozen,
                hidden = hidden,
                individualHidden = individual,
                groups = groups,
                newApps = newApps,
            )
        }
        recompute()
    }

    fun refreshPrivilege(force: Boolean = false) {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) {
                if (force) RootShell.resetCache()
                Privileged.status(getApplication())
            }
            _state.update { it.copy(privilege = status) }
        }
    }

    fun setQuery(query: String) {
        if (query == _state.value.query) return
        _state.update { it.copy(query = query) }
        recompute()
    }

    fun setShowFrozen(value: Boolean) {
        prefs.showFrozen = value
        _state.update { it.copy(showFrozen = value) }
        recompute()
    }

    fun clearHidden() {
        prefs.clearHidden()
        _state.update {
            it.copy(
                hidden = prefs.effectiveHidden(),
                individualHidden = emptySet(),
                message = "已恢复全部隐藏应用",
            )
        }
        recompute()
    }

    // ---- display settings ----
    // Sliders call these with persist = false while dragging, so a drag does not
    // write SharedPreferences on every frame; one write lands on release.

    fun setPanelHeight(percent: Int, persist: Boolean = true) {
        val value = percent.coerceIn(Prefs.MIN_PANEL_HEIGHT, Prefs.MAX_PANEL_HEIGHT)
        if (persist) prefs.panelHeight = value
        _state.update { it.copy(panelHeight = value) }
    }

    fun setGridColumns(columns: Int, persist: Boolean = true) {
        val value = columns.coerceIn(Prefs.MIN_GRID_COLUMNS, Prefs.MAX_GRID_COLUMNS)
        if (persist) prefs.gridColumns = value
        _state.update { it.copy(gridColumns = value) }
    }

    fun setIconScalePercent(percent: Int, persist: Boolean = true) {
        val value = percent.coerceIn(Prefs.MIN_ICON_SCALE, Prefs.MAX_ICON_SCALE)
        if (persist) prefs.iconScalePercent = value
        _state.update { it.copy(iconScalePercent = value) }
    }

    fun setKeypadPercent(percent: Int, persist: Boolean = true) {
        val value = percent.coerceIn(Prefs.MIN_KEYPAD_PERCENT, Prefs.MAX_KEYPAD_PERCENT)
        if (persist) prefs.keypadPercent = value
        _state.update { it.copy(keypadPercent = value) }
    }

    /** Called when a slider drag ends: persists whatever was previewed. */
    fun persistDisplaySettings() {
        val snapshot = _state.value
        prefs.panelHeight = snapshot.panelHeight
        prefs.gridColumns = snapshot.gridColumns
        prefs.iconScalePercent = snapshot.iconScalePercent
        prefs.keypadPercent = snapshot.keypadPercent
    }

    fun setSortByUsage(value: Boolean) {
        prefs.sortByUsage = value
        _state.update { it.copy(sortByUsage = value) }
        recompute()
    }

    fun clearUsage() {
        prefs.clearLaunchCounts()
        usageVersion++
        _state.update { it.copy(message = "使用记录已清空") }
        recompute()
    }

    /** Forgets one app's launch count; the grid re-sorts without a rescan. */
    fun resetUsage(entry: AppEntry) {
        prefs.resetLaunch(entry.packageName)
        usageVersion++
        _state.update { it.copy(message = "已重置 ${entry.label} 的启动次数") }
        recompute()
    }

    fun setKeyVibration(value: Boolean) {
        prefs.keyVibration = value
        _state.update { it.copy(keyVibration = value) }
    }

    // ---- update check (GitHub releases) ----

    fun checkUpdate() {
        if (_state.value.updateChecking) return
        _state.update { it.copy(updateChecking = true) }
        viewModelScope.launch {
            when (val result = Updater.check()) {
                UpdateCheck.UpToDate -> _state.update {
                    it.copy(
                        updateChecking = false,
                        updateNotice = "已是最新版本 ${BuildConfig.VERSION_NAME}" +
                            "（${BuildConfig.VERSION_CODE}）",
                    )
                }

                is UpdateCheck.Available -> _state.update {
                    it.copy(updateChecking = false, updateRelease = result.release)
                }

                is UpdateCheck.Failed -> _state.update {
                    it.copy(updateChecking = false, updateNotice = "检查失败：${result.reason}")
                }
            }
        }
    }

    fun dismissUpdate() {
        if (_state.value.updateProgress != null) return
        _state.update { it.copy(updateRelease = null) }
    }

    fun clearUpdateNotice() {
        _state.update { it.copy(updateNotice = null) }
    }

    /** Downloads the announced APK, then hands it to the system installer. */
    fun downloadUpdate() {
        val release = _state.value.updateRelease ?: return
        if (_state.value.updateProgress != null) return
        _state.update { it.copy(updateProgress = 0) }
        viewModelScope.launch {
            val app = getApplication<Application>()
            val apk = try {
                Updater.download(app, release) { percent ->
                    _state.update { it.copy(updateProgress = percent) }
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        updateProgress = null,
                        message = "下载失败：${t.message ?: "未知错误"}",
                    )
                }
                return@launch
            }
            _state.update { it.copy(updateProgress = null) }
            val started = Updater.install(app, apk)
            if (started) {
                _state.update {
                    it.copy(
                        updateRelease = null,
                        message = "已下载 ${release.title}，按系统提示完成安装",
                    )
                }
            } else {
                // keep the dialog: the cached APK is reused on the next tap
                _state.update {
                    it.copy(message = "没有能打开安装包的安装器，已跳到系统设置")
                }
            }
        }
    }

    fun consumeLaunchSignal() {
        _state.update { it.copy(lastLaunchedAt = 0L) }
    }

    fun toggleHidden(entry: AppEntry) {
        toggleHiddenByPackage(entry.packageName)
    }

    fun toggleHiddenByPackage(pkg: String) {
        val hidden = prefs.hiddenApps()
        val nowHidden = !hidden.contains(pkg)
        prefs.setHidden(pkg, nowHidden)
        val label = loaded.firstOrNull { it.packageName == pkg }?.label ?: pkg
        _state.update {
            it.copy(
                hidden = prefs.effectiveHidden(),
                individualHidden = prefs.hiddenApps(),
                message = if (nowHidden) "已隐藏 $label" else "已恢复 $label",
            )
        }
        recompute()
    }

    fun setGroupEnabled(name: String, enabled: Boolean) {
        val groups = prefs.groups().map { if (it.name == name) it.copy(enabled = enabled) else it }
        prefs.saveGroups(groups)
        applyGroups(groups, message = if (enabled) "分组「$name」已隐藏" else "分组「$name」已显示")
    }

    fun saveGroup(original: AppGroup?, group: AppGroup) {
        val list = prefs.groups().toMutableList()
        val index = if (original != null) list.indexOfFirst { it.name == original.name } else -1
        if (index >= 0) list[index] = group else list.add(group)
        prefs.saveGroups(list)
        applyGroups(list, message = "分组「${group.name}」已保存")
    }

    fun deleteGroup(name: String) {
        val groups = prefs.groups().filterNot { it.name == name }
        prefs.saveGroups(groups)
        applyGroups(groups, message = "分组「$name」已删除")
    }

    private fun applyGroups(groups: List<AppGroup>, message: String) {
        _state.update {
            it.copy(groups = groups, hidden = prefs.effectiveHidden(), message = message)
        }
        recompute()
    }

    fun openApp(entry: AppEntry) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            // A long-press toggle flips the UI first and runs `pm` in the
            // background. Wait for that command to land, and do our own
            // unfreeze under the same lock, so the two `pm` calls can never
            // race and launch a package that is still disabled.
            val target: AppEntry? = freezeLock.withLock {
                val fresh = loaded.firstOrNull { it.packageName == entry.packageName } ?: entry
                if (fresh.isFrozen) {
                    val unfrozen = withContext(Dispatchers.IO) {
                        Privileged.unfreeze(fresh.packageName)
                    }
                    if (!unfrozen) return@withLock null
                    setFrozenLocally(fresh.packageName, frozen = false)
                }
                fresh
            }
            if (target == null) {
                _state.update {
                    it.copy(message = "解冻 ${entry.label} 需要 Root 或 Shizuku 授权")
                }
                return@launch
            }
            // `pm enable` can return a beat before the activity manager accepts
            // the component, so retry briefly instead of failing right away.
            val launched = launchWithRetry(ctx, target)
            if (launched) {
                // usage stat drives the default ordering next time the panel opens
                prefs.recordLaunch(target.packageName)
                usageVersion++
                recompute()
                _state.update { it.copy(lastLaunchedAt = System.currentTimeMillis()) }
            } else {
                _state.update { it.copy(message = "无法打开 ${target.label}") }
            }
        }
    }

    private suspend fun launchWithRetry(ctx: Context, entry: AppEntry): Boolean {
        repeat(LAUNCH_ATTEMPTS) { attempt ->
            if (startEntry(ctx, entry)) return true
            if (attempt < LAUNCH_ATTEMPTS - 1) delay(LAUNCH_RETRY_MS * (attempt + 1))
        }
        return false
    }

    fun setFrozen(entry: AppEntry, frozen: Boolean) {
        if (entry.isFrozen == frozen) return
        // Optimistic: flip the grid immediately, run `pm` afterwards. A package
        // broadcast (or the delayed refresh below) reconciles with reality.
        setFrozenLocally(entry.packageName, frozen)
        viewModelScope.launch {
            var ok = false
            freezeLock.withLock {
                ok = withContext(Dispatchers.IO) {
                    if (frozen) {
                        Privileged.freeze(entry.packageName)
                    } else {
                        Privileged.unfreeze(entry.packageName)
                    }
                }
                if (ok) {
                    _state.update {
                        it.copy(
                            message = if (frozen) "已冻结 ${entry.label}" else "已解冻 ${entry.label}"
                        )
                    }
                } else {
                    // Roll back under the lock so an immediate tap reads reality.
                    setFrozenLocally(entry.packageName, !frozen)
                    _state.update {
                        it.copy(
                            message = if (frozen) {
                                "冻结 ${entry.label} 需要 Root 或 Shizuku 授权"
                            } else {
                                "解冻 ${entry.label} 需要 Root 或 Shizuku 授权"
                            }
                        )
                    }
                }
            }
            if (!ok) return@launch
            delay(400)
            refresh(silent = true)
        }
    }

    /** Flips one entry in place so freeze/unfreeze shows up without a rescan. */
    private fun setFrozenLocally(packageName: String, frozen: Boolean) {
        if (loaded.none { it.packageName == packageName }) return
        val updated = loaded.map {
            if (it.packageName == packageName) it.copy(isFrozen = frozen) else it
        }
        loaded = updated
        loadedVersion++
        _state.update { it.copy(allApps = updated) }
        recompute()
        viewModelScope.launch(Dispatchers.IO) { AppSnapshot.save(getApplication(), updated) }
    }

    /** Asks Shizuku for its permission (shows the Shizuku grant dialog). */
    fun requestShizukuPermission() {
        val privilege = _state.value.privilege
        when {
            privilege.shizukuGranted -> _state.update { it.copy(message = "Shizuku 已授权") }
            !privilege.shizukuRunning -> _state.update {
                it.copy(message = "Shizuku 服务未运行，请先打开 Shizuku")
            }
            else -> ShizukuShell.requestPermission()
        }
    }

    fun checkPrivilege() {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) {
                RootShell.resetCache()
                Privileged.status(getApplication())
            }
            _state.update {
                it.copy(
                    privilege = status,
                    message = when (status.mode) {
                        PrivilegeMode.SHIZUKU -> "已通过 Shizuku 获得权限"
                        PrivilegeMode.ROOT -> "已通过 Root 获得权限"
                        PrivilegeMode.NONE -> "未获得 Root 或 Shizuku 授权"
                    }
                )
            }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    /** Rebuilds the cached filtered/sorted list only when its inputs changed. */
    private fun ensureBase(snapshot: UiState, counts: Map<String, Int>) {
        val key = BaseKey(
            showFrozen = snapshot.showFrozen,
            hidden = snapshot.hidden,
            loadedVersion = loadedVersion,
            sortByUsage = snapshot.sortByUsage,
            usageVersion = usageVersion,
            newApps = snapshot.newApps,
        )
        if (key == baseKey) return
        baseKey = key

        val visible = loaded.filter { entry ->
            (snapshot.showFrozen || !entry.isFrozen) &&
                !snapshot.hidden.contains(entry.packageName)
        }
        // a fresh install gets the front seat for a few minutes, whatever the sort
        val newFirst = compareByDescending<AppEntry> { snapshot.newApps.contains(it.packageName) }
        base = if (snapshot.sortByUsage) {
            visible.sortedWith(
                newFirst
                    .thenByDescending { counts[it.packageName] ?: 0 }
                    .thenBy { it.sortKey }
                    .thenBy { it.label }
            )
        } else {
            visible.sortedWith(
                newFirst
                    .thenBy { it.sortKey }
                    .thenBy { it.label }
            )
        }
    }

    private fun recompute() {
        val snapshot = _state.value
        val query = Matcher.normalize(snapshot.query)
        // Counts feed both the ordering and the long-press sheet, so read them
        // even when sorting by name (Prefs parses the stored string once).
        val launchCounts = prefs.usageCounts()
        val counts = if (snapshot.sortByUsage) launchCounts else emptyMap()
        ensureBase(snapshot, counts)

        searchJob?.cancel()
        if (query.isEmpty()) {
            _state.update { it.copy(results = base, launchCounts = launchCounts) }
            return
        }

        val source = base
        searchJob = viewModelScope.launch {
            // scoring runs off the main thread; a newer keystroke cancels it
            val found = withContext(Dispatchers.Default) { search(source, query, counts) }
            _state.update { state ->
                if (Matcher.normalize(state.query) == query) {
                    state.copy(results = found, launchCounts = launchCounts)
                } else {
                    state
                }
            }
        }
    }

    private fun search(
        source: List<AppEntry>,
        query: String,
        counts: Map<String, Int>,
    ): List<AppEntry> =
        source.asSequence()
            .map { it to Matcher.score(it, query) }
            .filter { it.second > 0 }
            .sortedWith(
                compareByDescending<Pair<AppEntry, Int>> { it.second }
                    .thenByDescending { counts[it.first.packageName] ?: 0 }
                    .thenBy { it.first.label }
            )
            .map { it.first }
            .take(MAX_RESULTS)
            .toList()

    private fun sameContent(a: List<AppEntry>, b: List<AppEntry>): Boolean {
        if (a === b) return true
        if (a.size != b.size) return false
        for (i in a.indices) {
            val x = a[i]
            val y = b[i]
            if (x.packageName != y.packageName ||
                x.activityName != y.activityName ||
                x.label != y.label ||
                x.isFrozen != y.isFrozen
            ) {
                return false
            }
        }
        return true
    }

    private fun startEntry(ctx: Context, entry: AppEntry): Boolean {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(entry.packageName, entry.activityName))
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )
        try {
            ctx.startActivity(intent)
            return true
        } catch (t: Throwable) {
            // fall through to the package's default launch intent
        }
        val fallback = try {
            ctx.packageManager.getLaunchIntentForPackage(entry.packageName)
        } catch (t: Throwable) {
            null
        } ?: return false
        return try {
            ctx.startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** Everything the idle grid's sort order depends on. */
    private data class BaseKey(
        val showFrozen: Boolean,
        val hidden: Set<String>,
        val loadedVersion: Int,
        val sortByUsage: Boolean,
        val usageVersion: Int,
        val newApps: Set<String>,
    )

    private companion object {
        const val MAX_RESULTS = 200
        const val FRESH_SCAN_MS = 800L
        const val LAUNCH_ATTEMPTS = 4
        const val LAUNCH_RETRY_MS = 150L
    }
}
