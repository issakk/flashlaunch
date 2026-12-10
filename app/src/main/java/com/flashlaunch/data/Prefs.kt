package com.flashlaunch.data

import android.content.Context

/** Tiny SharedPreferences wrapper: hidden-app list + display toggles. */
class Prefs(context: Context) {

    private val sp = context.applicationContext
        .getSharedPreferences("flashlaunch", Context.MODE_PRIVATE)

    // Launches are parsed into a map on every search; keep the last parse
    // around until the stored string actually changes.
    @Volatile
    private var usageCache: Map<String, Usage> = emptyMap()

    @Volatile
    private var usageCacheRaw: String? = null

    init {
        // v0.5.2 lowered the keypad default; move untouched installs along once
        if (!sp.getBoolean(KEY_KEYPAD_MIGRATED, false)) {
            if (sp.getInt(KEY_KEYPAD_PERCENT, 0) == 52) {
                sp.edit().putInt(KEY_KEYPAD_PERCENT, DEFAULT_KEYPAD_PERCENT).apply()
            }
            sp.edit().putBoolean(KEY_KEYPAD_MIGRATED, true).apply()
        }
    }

    var showFrozen: Boolean
        get() = sp.getBoolean(KEY_SHOW_FROZEN, true)
        set(value) {
            sp.edit().putBoolean(KEY_SHOW_FROZEN, value).apply()
        }


    /** Panel height in percent of the screen (35..95). */
    var panelHeight: Int
        get() = sp.getInt(KEY_PANEL_HEIGHT, DEFAULT_PANEL_HEIGHT).coerceIn(MIN_PANEL_HEIGHT, MAX_PANEL_HEIGHT)
        set(value) {
            sp.edit().putInt(KEY_PANEL_HEIGHT, value.coerceIn(MIN_PANEL_HEIGHT, MAX_PANEL_HEIGHT)).apply()
        }

    /** Icons per row in the grid (3..8). */
    var gridColumns: Int
        get() = sp.getInt(KEY_GRID_COLUMNS, DEFAULT_GRID_COLUMNS).coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)
        set(value) {
            sp.edit().putInt(KEY_GRID_COLUMNS, value.coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)).apply()
        }

    /** Grid icon size in percent of the column-based default (70..150). */
    var iconScalePercent: Int
        get() = sp.getInt(KEY_ICON_SCALE, DEFAULT_ICON_SCALE).coerceIn(MIN_ICON_SCALE, MAX_ICON_SCALE)
        set(value) {
            sp.edit().putInt(KEY_ICON_SCALE, value.coerceIn(MIN_ICON_SCALE, MAX_ICON_SCALE)).apply()
        }

    /** Keypad height as a percentage of the panel height. */
    var keypadPercent: Int
        get() = sp.getInt(KEY_KEYPAD_PERCENT, DEFAULT_KEYPAD_PERCENT).coerceIn(MIN_KEYPAD_PERCENT, MAX_KEYPAD_PERCENT)
        set(value) {
            sp.edit().putInt(KEY_KEYPAD_PERCENT, value.coerceIn(MIN_KEYPAD_PERCENT, MAX_KEYPAD_PERCENT)).apply()
        }

    /** Haptic feedback when a keypad key is pressed. */
    var keyVibration: Boolean
        get() = sp.getBoolean(KEY_KEY_VIBRATION, true)
        set(value) {
            sp.edit().putBoolean(KEY_KEY_VIBRATION, value).apply()
        }

    fun hiddenApps(): Set<String> =
        HashSet(sp.getStringSet(KEY_HIDDEN, emptySet()) ?: emptySet())

    fun setHidden(pkg: String, hidden: Boolean) {
        val set = HashSet(hiddenApps())
        if (hidden) set.add(pkg) else set.remove(pkg)
        sp.edit().putStringSet(KEY_HIDDEN, set).apply()
    }

    /** Sort the idle grid by how often an app was launched. */
    var sortByUsage: Boolean
        get() = sp.getBoolean(KEY_SORT_BY_USAGE, true)
        set(value) {
            sp.edit().putBoolean(KEY_SORT_BY_USAGE, value).apply()
        }

    /**
     * package -> launch stats, stored as one compact
     * `pkg=count=lastUsedAt;pkg=count=lastUsedAt` string. Old two-field rows
     * (`pkg=count`) are still read, with an unknown timestamp.
     */
    fun usage(): Map<String, Usage> {
        val raw = sp.getString(KEY_USAGE, "") ?: ""
        if (raw == usageCacheRaw) return usageCache
        val out = HashMap<String, Usage>()
        for (part in raw.split(';')) {
            if (part.isEmpty()) continue
            // package names cannot contain '=', so the fields are unambiguous
            val fields = part.split('=', limit = 3)
            if (fields.size < 2) continue
            val count = fields[1].toIntOrNull() ?: continue
            val lastUsedAt = if (fields.size > 2) fields[2].toLongOrNull() ?: 0L else 0L
            out[fields[0]] = Usage(count, lastUsedAt)
        }
        usageCacheRaw = raw
        usageCache = out
        return out
    }

    /** Launch count per package. Permanent: no recency window, no decay. */
    fun usageCounts(): Map<String, Int> = usage().mapValues { (_, stats) -> stats.count }

    fun recordLaunch(packageName: String) {
        val stats = HashMap(usage())
        val old = stats[packageName] ?: Usage(0)
        stats[packageName] = Usage(
            count = (old.count + 1).coerceAtMost(MAX_LAUNCH_COUNT),
            lastUsedAt = System.currentTimeMillis(),
        )
        saveUsage(stats)
    }

    /** Forgets one app's launch history; every other app keeps its count. */
    fun resetLaunch(packageName: String) {
        val stats = usage()
        if (!stats.containsKey(packageName)) return
        saveUsage(stats - packageName)
    }

    fun clearLaunchCounts() {
        sp.edit().remove(KEY_USAGE).apply()
    }

    private fun saveUsage(stats: Map<String, Usage>) {
        if (stats.isEmpty()) {
            sp.edit().remove(KEY_USAGE).apply()
            return
        }
        sp.edit().putString(
            KEY_USAGE,
            stats.entries.joinToString(";") { "${it.key}=${it.value.count}=${it.value.lastUsedAt}" },
        ).apply()
    }

    // ---- newly installed apps ----

    /** package -> first time this launcher listed it; drives the "new" badge. */
    @Volatile
    private var seenCache: Map<String, Long> = emptyMap()

    @Volatile
    private var seenCacheRaw: String? = null

    private fun seenApps(): Map<String, Long> {
        val raw = sp.getString(KEY_SEEN, "") ?: ""
        if (raw == seenCacheRaw) return seenCache
        val out = HashMap<String, Long>()
        for (part in raw.split(';')) {
            if (part.isEmpty()) continue
            // package names cannot contain '=', so the fields are unambiguous
            val fields = part.split('=', limit = 2)
            if (fields.size < 2) continue
            out[fields[0]] = fields[1].toLongOrNull() ?: 0L
        }
        seenCacheRaw = raw
        seenCache = out
        return out
    }

    /**
     * Records packages this launcher has never listed before and returns the
     * ones that appeared within [NEW_APP_WINDOW_MS]. Entries for uninstalled
     * packages are dropped, so a reinstall counts as new again. On the very
     * first run every package is treated as old instead of painting the whole
     * grid red.
     */
    fun refreshNewApps(
        packages: Collection<String>,
        now: Long = System.currentTimeMillis(),
    ): Set<String> {
        // an empty list is a failed scan, not an empty device: keep what we know
        if (packages.isEmpty()) return emptySet()
        val previous = seenApps()
        val firstRun = previous.isEmpty() && !sp.contains(KEY_SEEN)
        val next = HashMap<String, Long>(packages.size)
        for (pkg in packages) {
            val seenAt = previous[pkg]
            next[pkg] = when {
                seenAt != null -> seenAt
                firstRun -> 0L
                else -> now
            }
        }
        if (next != previous) {
            sp.edit().putString(
                KEY_SEEN,
                next.entries.joinToString(";") { "${it.key}=${it.value}" },
            ).apply()
        }
        val fresh = HashSet<String>()
        for ((pkg, seenAt) in next) {
            if (seenAt > 0L && now - seenAt < NEW_APP_WINDOW_MS) fresh.add(pkg)
        }
        return fresh
    }

    fun clearHidden() {
        sp.edit().remove(KEY_HIDDEN).apply()
    }

    // ---- groups ----

    /** Named sets of apps; an enabled group hides every member at once. */
    fun groups(): List<AppGroup> {
        val raw = sp.getStringSet(KEY_GROUPS, emptySet()) ?: emptySet()
        return raw.mapNotNull { entry ->
            val parts = entry.split(GROUP_SEP)
            if (parts.size < 3) return@mapNotNull null
            AppGroup(
                name = parts[0],
                enabled = parts[1] == "1",
                packages = parts[2].split(',').filter { it.isNotEmpty() }.toSet(),
            )
        }.sortedBy { it.name }
    }

    fun saveGroups(groups: List<AppGroup>) {
        val encoded = groups.map { group ->
            val name = group.name.replace(GROUP_SEP.toString(), "")
            val flag = if (group.enabled) "1" else "0"
            "$name$GROUP_SEP$flag$GROUP_SEP${group.packages.joinToString(",")}"
        }.toSet()
        sp.edit().putStringSet(KEY_GROUPS, encoded).apply()
    }

    /** Individually hidden apps plus the members of every enabled group. */
    fun effectiveHidden(): Set<String> {
        val out = HashSet(hiddenApps())
        for (group in groups()) {
            if (group.enabled) out.addAll(group.packages)
        }
        return out
    }

    companion object {
        const val MIN_PANEL_HEIGHT = 35
        const val MAX_PANEL_HEIGHT = 95
        const val DEFAULT_PANEL_HEIGHT = 60
        const val MIN_ICON_SCALE = 70
        const val MAX_ICON_SCALE = 150
        const val DEFAULT_ICON_SCALE = 100
        const val MIN_GRID_COLUMNS = 3
        const val MAX_GRID_COLUMNS = 8
        const val DEFAULT_GRID_COLUMNS = 5
        const val MIN_KEYPAD_PERCENT = 35
        const val MAX_KEYPAD_PERCENT = 80
        const val DEFAULT_KEYPAD_PERCENT = 45
        private const val KEY_HIDDEN = "hidden_apps"
        private const val KEY_GROUPS = "app_groups"
        private const val GROUP_SEP = '\u0001'
        private const val KEY_SHOW_FROZEN = "show_frozen"
        private const val KEY_PANEL_HEIGHT = "panel_height"
        private const val KEY_KEY_VIBRATION = "key_vibration"
        private const val KEY_GRID_COLUMNS = "grid_columns"
        private const val KEY_ICON_SCALE = "icon_scale"
        private const val KEY_KEYPAD_PERCENT = "keypad_percent"
        private const val KEY_KEYPAD_MIGRATED = "keypad_percent_migrated"
        private const val KEY_SORT_BY_USAGE = "sort_by_usage"
        private const val KEY_USAGE = "launch_counts"
        private const val MAX_LAUNCH_COUNT = 9999
        private const val KEY_SEEN = "seen_apps"

        /** How long a freshly installed app keeps its badge and its front seat. */
        const val NEW_APP_WINDOW_MS = 10L * 60 * 1000
    }
}
