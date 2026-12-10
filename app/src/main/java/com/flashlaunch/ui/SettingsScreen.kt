package com.flashlaunch.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flashlaunch.BuildConfig
import com.flashlaunch.data.Prefs
import com.flashlaunch.data.Release
import com.flashlaunch.system.PrivilegeStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: AppsViewModel,
    onClose: () -> Unit,
    onOpenHidden: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            item { SectionTitle("显示") }
            item {
                SettingSwitch(
                    title = "显示已冻结的应用",
                    subtitle = "冻结项带圆点标记，点击会先解冻再打开",
                    checked = state.showFrozen,
                    onCheckedChange = viewModel::setShowFrozen,
                )
            }
            item {
                SettingRow(
                    title = "已隐藏的应用",
                    subtitle = "共 ${state.hiddenCount} 个，点开可逐个恢复或直接启动",
                    action = "管理",
                    onAction = onOpenHidden,
                )
            }

            item { SectionTitle("面板") }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "启动面板高度", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${state.panelHeight}%",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = state.panelHeight.toFloat(),
                        onValueChange = { viewModel.setPanelHeight(it.toInt(), persist = false) },
                        onValueChangeFinished = viewModel::persistDisplaySettings,
                        valueRange = Prefs.MIN_PANEL_HEIGHT.toFloat()..Prefs.MAX_PANEL_HEIGHT.toFloat(),
                        steps = 11,
                    )
                    Text(
                        text = "改完立即生效；面板外的区域仍属于桌面，按返回键退出面板",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                SettingSwitch(
                    title = "按键振动",
                    subtitle = "按九宫格按键时给出触感反馈",
                    checked = state.keyVibration,
                    onCheckedChange = viewModel::setKeyVibration,
                )
            }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "每行图标数", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${state.gridColumns} 列",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = state.gridColumns.toFloat(),
                        onValueChange = { viewModel.setGridColumns(it.toInt(), persist = false) },
                        onValueChangeFinished = viewModel::persistDisplaySettings,
                        valueRange = Prefs.MIN_GRID_COLUMNS.toFloat()..Prefs.MAX_GRID_COLUMNS.toFloat(),
                        steps = 4,
                    )
                    Text(
                        text = "3~8 列，图标会随列数自动缩放",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "图标大小", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${state.iconScalePercent}%",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = state.iconScalePercent.toFloat(),
                        onValueChange = { viewModel.setIconScalePercent(it.toInt(), persist = false) },
                        onValueChangeFinished = viewModel::persistDisplaySettings,
                        valueRange = Prefs.MIN_ICON_SCALE.toFloat()..Prefs.MAX_ICON_SCALE.toFloat(),
                        steps = 7,
                    )
                    Text(
                        text = "70%~150%，不会超出每列的格子宽度",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "键盘高度", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${state.keypadPercent}%",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = state.keypadPercent.toFloat(),
                        onValueChange = { viewModel.setKeypadPercent(it.toInt(), persist = false) },
                        onValueChangeFinished = viewModel::persistDisplaySettings,
                        valueRange = Prefs.MIN_KEYPAD_PERCENT.toFloat()..Prefs.MAX_KEYPAD_PERCENT.toFloat(),
                        steps = 8,
                    )
                    Text(
                        text = "占面板高度的 35%~80%，剩下的是应用网格",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                SettingSwitch(
                    title = "按使用情况排序",
                    subtitle = "按启动次数排，永久累计不衰减；搜索结果同分时也会优先",
                    checked = state.sortByUsage,
                    onCheckedChange = viewModel::setSortByUsage,
                )
            }
            item {
                SettingRow(
                    title = "使用记录",
                    subtitle = "只记启动次数和最近一次使用时间，存在本机",
                    action = "清空",
                    onAction = viewModel::clearUsage,
                )
            }

            item { SectionTitle("权限") }
            item {
                ShizukuRow(
                    privilege = state.privilege,
                    onRequest = viewModel::requestShizukuPermission,
                    onRefresh = { viewModel.refreshPrivilege(force = true) },
                )
            }
            item {
                SettingRow(
                    title = "Root",
                    subtitle = if (state.privilege.rootAvailable) "su 可用" else "未检测到 su",
                    action = "重新检测",
                    onAction = viewModel::checkPrivilege,
                )
            }
            item { HintRow("冻结 / 解冻优先走 Shizuku，没有 Shizuku 授权时回退到 Root。") }


            item { SectionTitle("关于") }
            item {
                SettingRow(
                    title = "检查更新",
                    subtitle = "当前 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）" +
                        " · 只在你点检查时访问 GitHub",
                    action = if (state.updateChecking) "检查中…" else "检查",
                    onAction = viewModel::checkUpdate,
                )
            }
            item {
                HintRow(
                    "闪启 FlashLaunch · 本地极速应用启动器\n" +
                        "应用列表与使用记录全部留在本机；只有「检查更新」会访问 GitHub。"
                )
            }
        }
    }

    val release = state.updateRelease
    if (release != null) {
        UpdateDialog(
            release = release,
            progress = state.updateProgress,
            onInstall = viewModel::downloadUpdate,
            onDismiss = viewModel::dismissUpdate,
        )
    }

    val notice = state.updateNotice
    if (notice != null) {
        AlertDialog(
            onDismissRequest = viewModel::clearUpdateNotice,
            title = { Text("检查更新") },
            text = { Text(notice) },
            confirmButton = {
                TextButton(onClick = viewModel::clearUpdateNotice) { Text("知道了") }
            },
        )
    }
}

@Composable
private fun UpdateDialog(
    release: Release,
    progress: Int?,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    val percent = progress
    AlertDialog(
        // a running download must finish (or fail) before the dialog closes
        onDismissRequest = { if (percent == null) onDismiss() },
        title = { Text("发现新版本 ${release.title}") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = release.notes.ifBlank { "这个版本没有写更新说明。" },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (percent != null) {
                    Spacer(Modifier.height(16.dp))
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (percent >= 100) {
                            "下载完成，正在打开安装程序…"
                        } else {
                            "正在下载 $percent%"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = percent == null, onClick = onInstall) {
                Text(if (percent == null) "下载并安装" else "下载中…")
            }
        },
        dismissButton = {
            TextButton(enabled = percent == null, onClick = onDismiss) { Text("稍后") }
        },
    )
}

@Composable
private fun ShizukuRow(
    privilege: PrivilegeStatus,
    onRequest: () -> Unit,
    onRefresh: () -> Unit,
) {
    val (subtitle, action) = when {
        privilege.shizukuGranted -> "已授权，冻结 / 解冻走 Shizuku" to "重新检测"
        privilege.shizukuRunning -> "服务已运行，尚未授权本应用" to "授权"
        privilege.shizukuInstalled -> "已安装，但服务未运行" to "重新检测"
        else -> "未安装 Shizuku（需先安装并启动服务）" to "重新检测"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = "Shizuku", style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = if (privilege.shizukuRunning && !privilege.shizukuGranted) onRequest else onRefresh) {
            Text(action)
        }
    }
}


@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp),
    )
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingRow(
    title: String,
    subtitle: String,
    action: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onAction) { Text(action) }
    }
}


@Composable
private fun HintRow(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
    )
}
