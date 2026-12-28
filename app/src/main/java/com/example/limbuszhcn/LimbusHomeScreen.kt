package com.example.limbuszhcn

import com.lody.virtual.client.hook.delegate.LimbusOrientationManager

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.limbuszhcn.container.CachedPatchMetadata
import com.example.limbuszhcn.container.ContainerStatus
import com.example.limbuszhcn.gamefs.PatchInstallSummary
import com.example.limbuszhcn.ui.ReleaseNotesMarkdownBox
import com.example.limbuszhcn.ui.theme.LimbusRed
import com.example.limbuszhcn.update.GeminiLangPackImporter.DropInCandidate
import com.example.limbuszhcn.update.DownloadProgress
import com.example.limbuszhcn.update.LauncherUpdateRelease
import com.example.limbuszhcn.update.LauncherUpdateState
import com.example.limbuszhcn.update.TranslationSource
import com.example.limbuszhcn.update.TranslationSourceStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private enum class HostTab(val label: String) {
    Launch("首页"), Translation("汉化"), Maintenance("工具")
}

private val PanelShape = RoundedCornerShape(14.dp)

private val ControlShape = CutCornerShape(
    topStart = 4.dp,
    topEnd = 12.dp,
    bottomEnd = 4.dp,
    bottomStart = 12.dp
)

@Composable
internal fun LimbusPeScreenRedesign(
    containerStatus: ContainerStatus,
    lastInstall: PatchInstallSummary?,
    cachedMeta: CachedPatchMetadata?,
    fontState: GameFontState? = null,
    onSelectFont: (GameFont) -> Unit = {},
    onImportFont: () -> Unit = {},
    dropInPath: String,
    translationEnabled: Boolean,
    compatibilityReport: DeviceCompatibilityReport,
    loading: Boolean = false,
    storage: LauncherStorage? = null,
    onClearTemporary: () -> Unit = {},
    onRepairTranslation: () -> Unit = {},
    installationRequired: Boolean = !containerStatus.gameImported || (translationEnabled && cachedMeta == null),
    translationSources: List<TranslationSource> = TranslationSourceStore.BUILTIN_SOURCES,
    selectedTranslationSource: TranslationSource = TranslationSourceStore.DEFAULT_SOURCE,
    showTranslationUpdateBadge: Boolean = false,
    autoCheckTranslationSourceEnabled: Boolean = false,
    onToggleAutoCheckTranslationSource: (Boolean) -> Unit = {},
    forceOpenGlEsEnabled: Boolean = false,
    exitHint: GameExitHint? = null,
    onDismissExitHint: () -> Unit = {},
    onToggleForceOpenGlEs: (Boolean) -> Unit = {},
    onOpenTranslationTab: () -> Unit = {},
    onCheckTranslationSourceUpdateClick: () -> Unit = {},
    busy: Boolean,
    busyMessage: String,
    gameRunning: Boolean,
    restartForTranslation: Boolean,
    message: String,
    onMessageShown: () -> Unit = {},
    onCancelTask: (() -> Unit)?,
    onToggleTranslationEnabled: (Boolean) -> Unit,
    onManagePacksClick: () -> Unit = {},
    onImportArchiveClick: () -> Unit,
    onImportFolderClick: () -> Unit,
    onScanDropInAndRefreshClick: () -> Unit,
    onLaunchGameClick: () -> Unit,
    onRestartGameClick: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onOpenCompatibilitySettings: () -> Unit,
    onSyncInstalledGame: () -> Unit,
    onOpenOfficialGame: () -> Unit,
    onSelectTranslationSource: (String) -> Unit = {},
    onAddTranslationSource: (name: String, url: String) -> String? = { _, _ -> null },
    onUpdateTranslationSource: (id: String, name: String, url: String) -> String? = { _, _, _ -> null },
    onDeleteTranslationSource: (String) -> Unit = {},
    onExportResources: () -> Unit,
    onImportResources: () -> Unit,
    onExportDebugLogs: () -> Unit,
    hasDropInAccess: Boolean = true,
    selectedAppIcon: AppIconPreset = AppIconPreset.defaultPreset,
    onSelectAppIcon: (AppIconPreset) -> Unit = {},
    screenOrientationMode: Int = LimbusOrientationManager.MODE_AUTO_SENSOR,
    onScreenOrientationModeChange: (Int) -> Unit = {},
    launcherUpdateState: LauncherUpdateState = LauncherUpdateState.Idle,
    showUpdateBadge: Boolean = false,
    onOpenSettingsClick: () -> Unit = {},
    onCheckLauncherUpdateClick: () -> Unit = {},
    onDownloadLauncherUpdateClick: (LauncherUpdateRelease) -> Unit = {},
    onCancelLauncherUpdateDownloadClick: () -> Unit = {},
    onInstallLauncherUpdateClick: (File) -> Unit = {},
    onDismissLauncherUpdateClick: (LauncherUpdateRelease) -> Unit = {}
) {
    var selectedTab by remember { mutableStateOf(HostTab.Launch) }
    var showSettings by remember { mutableStateOf(false) }

    BackHandler(enabled = showSettings) {
        showSettings = false
    }

    val needsSync = containerStatus.gameImported && containerStatus.requiresInstalledGameResync
    val launchLabel = when {
        loading -> "正在读取…"
        installationRequired -> "一键安装"
        needsSync -> "启动游戏"
        gameRunning && restartForTranslation -> "重启并应用更改"
        gameRunning -> "返回游戏"
        else -> "启动游戏"
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message, busy) {
        if (!busy && message.isNotBlank()) {
            snackbar.showSnackbar(message)
            onMessageShown()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showSettings) {
                    IconButton(onClick = { showSettings = false }, modifier = Modifier.semantics { contentDescription = "返回" }) {
                        TerminalBackArrowIcon(MaterialTheme.colorScheme.onBackground, Modifier.size(24.dp))
                    }
                }
                Text(
                    text = when {
                        showSettings -> "设置"
                        selectedTab == HostTab.Launch -> ""
                        else -> selectedTab.label
                    },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).padding(start = 8.dp)
                )
                if (!showSettings) {
                    IconButton(
                        onClick = {
                            showSettings = true
                            onOpenSettingsClick()
                        },
                        modifier = Modifier.semantics { contentDescription = if (showUpdateBadge) "设置，有新版本" else "设置" }
                    ) {
                        Box {
                            TerminalGearIcon(MaterialTheme.colorScheme.onBackground, Modifier.size(23.dp))
                            if (showUpdateBadge) UpdateDot(Modifier.align(Alignment.TopEnd).offset(4.dp, (-3).dp))
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (!showSettings) {
                Column(Modifier.navigationBarsPadding()) {
                    if (selectedTab != HostTab.Launch) {
                        OutlinedButton(
                            onClick = onLaunchGameClick,
                            enabled = !busy && !loading,
                            shape = ControlShape,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
                        ) { Text(launchLabel) }
                    }
                    TabRow(
                        selectedTabIndex = selectedTab.ordinal,
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.secondary,
                        divider = {}
                    ) {
                        HostTab.entries.forEach { tab ->
                            val dot = tab == HostTab.Translation && showTranslationUpdateBadge && selectedTab != tab
                            Tab(
                                selected = tab == selectedTab,
                                onClick = {
                                    selectedTab = tab
                                    if (tab == HostTab.Translation) onOpenTranslationTab()
                                },
                                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                text = {
                                    Box {
                                        Text(tab.label, style = MaterialTheme.typography.titleMedium)
                                        if (dot) UpdateDot(Modifier.align(Alignment.TopEnd).offset(10.dp, 1.dp))
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (showSettings) {
                SettingsPage(
                    compatibilityReport = compatibilityReport,
                    onRequestBatteryOptimization = onRequestBatteryOptimization,
                    onOpenCompatibilitySettings = onOpenCompatibilitySettings,
                    busy = busy,
                    gameRunning = gameRunning,
                    selectedAppIcon = selectedAppIcon,
                    onSelectAppIcon = onSelectAppIcon,
                    screenOrientationMode = screenOrientationMode,
                    onScreenOrientationModeChange = onScreenOrientationModeChange,
                    autoCheckTranslationSourceEnabled = autoCheckTranslationSourceEnabled,
                    onToggleAutoCheckTranslationSource = onToggleAutoCheckTranslationSource,
                    forceOpenGlEsEnabled = forceOpenGlEsEnabled,
                    onToggleForceOpenGlEs = onToggleForceOpenGlEs,
                    launcherUpdateState = launcherUpdateState,
                    onCheckLauncherUpdateClick = onCheckLauncherUpdateClick,
                    onDownloadLauncherUpdateClick = onDownloadLauncherUpdateClick,
                    onCancelLauncherUpdateDownloadClick = onCancelLauncherUpdateDownloadClick,
                    onInstallLauncherUpdateClick = onInstallLauncherUpdateClick,
                    onDismissLauncherUpdateClick = onDismissLauncherUpdateClick
                )
            } else {
                when (selectedTab) {
                    HostTab.Launch -> LaunchPage(
                        exitHint = exitHint,
                        onDismissExitHint = onDismissExitHint,
                        onEnableGraphics = if (forceOpenGlEsEnabled) null else {
                            { onToggleForceOpenGlEs(true) }
                        },
                        onExportDebugLogs = onExportDebugLogs,
                        containerStatus = containerStatus,
                        lastInstall = lastInstall,
                        cachedMeta = cachedMeta,
                        translationEnabled = translationEnabled,
                        sourceName = selectedTranslationSource.displayName,
                        compatibilityReport = compatibilityReport,
                        iconRes = selectedAppIcon.iconRes,
                        loading = loading,
                        storage = storage,
                        installationRequired = installationRequired,
                        launchLabel = launchLabel,
                        busy = busy,
                        showRestart = gameRunning && !restartForTranslation && !needsSync,
                        changesPending = gameRunning && restartForTranslation,
                        onLaunch = onLaunchGameClick,
                        onRestart = onRestartGameClick,
                        onRequestBatteryOptimization = onRequestBatteryOptimization
                    )

                    HostTab.Translation -> TranslationPage(
                        lastInstall = lastInstall,
                        cachedMeta = cachedMeta,
                        fontState = fontState,
                        onSelectFont = onSelectFont,
                        onImportFont = onImportFont,
                        dropInPath = dropInPath,
                        translationEnabled = translationEnabled,
                        busy = busy || loading,
                        restartPending = gameRunning && restartForTranslation,
                        onRestart = onRestartGameClick,
                        hasDropInAccess = hasDropInAccess,
                        translationSources = translationSources,
                        selectedTranslationSource = selectedTranslationSource,
                        onToggleTranslationEnabled = onToggleTranslationEnabled,
                        onSelectTranslationSource = onSelectTranslationSource,
                        onAddTranslationSource = onAddTranslationSource,
                        onUpdateTranslationSource = onUpdateTranslationSource,
                        onDeleteTranslationSource = onDeleteTranslationSource,
                        onCheckTranslationSourceUpdateClick = onCheckTranslationSourceUpdateClick,
                        onManagePacksClick = onManagePacksClick,
                        onImportArchiveClick = onImportArchiveClick,
                        onImportFolderClick = onImportFolderClick,
                        onScanDropInAndRefreshClick = onScanDropInAndRefreshClick
                    )

                    HostTab.Maintenance -> MaintenancePage(
                        containerStatus = containerStatus,
                        busy = busy || loading,
                        storage = storage,
                        onClearTemporary = onClearTemporary,
                        onRepairTranslation = onRepairTranslation,
                        translationEnabled = translationEnabled,
                        onSyncInstalledGame = onSyncInstalledGame,
                        onOpenOfficialGame = onOpenOfficialGame,
                        onExportResources = onExportResources,
                        onImportResources = onImportResources,
                        onExportDebugLogs = onExportDebugLogs
                    )
                }
            }
        }

        if (busy) {
            TerminalBusyDialog(message = busyMessage, onCancel = onCancelTask)
        }
    }
}

@Composable
private fun UpdateDot(modifier: Modifier) {
    Box(modifier.size(8.dp).background(LimbusRed, CircleShape))
}

@Composable
private fun TerminalGearIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val rOuter = size.minDimension * 0.46f
        val rInner = size.minDimension * 0.33f
        val rHole = size.minDimension * 0.16f
        val teeth = 8
        val path = Path()
        val step = (2.0 * PI) / (teeth * 4)
        for (i in 0 until teeth * 4) {
            val angle = i * step - PI / 2.0
            val r = if (i % 4 == 0 || i % 4 == 1) rOuter else rInner
            val x = cx + (r * cos(angle)).toFloat()
            val y = cy + (r * sin(angle)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path = path, color = color, style = Stroke(width = size.minDimension * 0.095f, join = StrokeJoin.Round))
        drawCircle(
            color = color,
            radius = rHole,
            center = Offset(cx, cy),
            style = Stroke(width = size.minDimension * 0.095f)
        )
    }
}

@Composable
private fun TerminalBackArrowIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = size.minDimension * 0.14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(w * 0.58f, h * 0.20f)
            lineTo(w * 0.24f, h * 0.50f)
            lineTo(w * 0.58f, h * 0.80f)
        }
        drawPath(path = path, color = color, style = stroke)
        drawLine(
            color = color,
            start = Offset(w * 0.28f, h * 0.50f),
            end = Offset(w * 0.84f, h * 0.50f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun LaunchPage(
    exitHint: GameExitHint?,
    onDismissExitHint: () -> Unit,
    onEnableGraphics: (() -> Unit)?,
    onExportDebugLogs: () -> Unit,
    containerStatus: ContainerStatus,
    lastInstall: PatchInstallSummary?,
    cachedMeta: CachedPatchMetadata?,
    translationEnabled: Boolean,
    sourceName: String,
    compatibilityReport: DeviceCompatibilityReport,
    iconRes: Int,
    loading: Boolean,
    storage: LauncherStorage?,
    installationRequired: Boolean,
    launchLabel: String,
    busy: Boolean,
    showRestart: Boolean,
    changesPending: Boolean,
    onLaunch: () -> Unit,
    onRestart: () -> Unit,
    onRequestBatteryOptimization: () -> Unit
) {
    val active = lastInstall?.indexActivated == true && lastInstall.version == cachedMeta?.version
    val status = when {
        loading -> "正在读取…"
        !containerStatus.available -> "启动器没准备好，请重试或到「工具」导出日志。"
        !containerStatus.officialGameInstalled -> "在 Google Play 装好正版游戏就回来，不用打开它下载资源。"
        containerStatus.requiresInstalledGameResync && containerStatus.gameImported -> "游戏有更新，启动时自动同步。"
        installationRequired && translationEnabled -> "安装游戏组件、$sourceName 和字体"
        installationRequired -> "同步已安装的正版游戏"
        changesPending -> "重启游戏后应用更改"
        !translationEnabled -> "原版 · 汉化已关闭"
        active -> "${cachedMeta.sourceTitle()} · 已启用"
        else -> "进游戏下载资源，下载完重启一次游戏。"
    }
    var space by remember(storage) { mutableStateOf<String?>(null) }
    LaunchedEffect(storage, active) {
        if (storage != null) space = withContext(Dispatchers.IO) {
            runCatching { storage.spaceHint(containerStatus, active) }
                .onFailure { PersistentDiagnosticLog.warn("Storage", "读取剩余空间失败", it) }.getOrNull()
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(112.dp).clip(RoundedCornerShape(24.dp))
        )
        Spacer(Modifier.height(24.dp))
        Text("边狱公司", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        compatibilityReport.launchWarning?.let { warning ->
            Text(
                warning, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.widthIn(max = 360.dp).padding(top = 8.dp)
            )
        }
        Text(
            status, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            color = if (active && translationEnabled && !installationRequired && !changesPending)
                MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 360.dp).padding(top = 8.dp)
        )
        if (!loading) {
            if (exitHint != null) {
                val enableGraphics = onEnableGraphics.takeIf { exitHint.suggestGraphics }
                Text(
                    exitHint.message + when {
                        enableGraphics != null -> "可以试试画面兼容模式。"
                        exitHint.suggestGraphics -> "已开画面兼容模式，可以导出日志反馈。"
                        else -> ""
                    },
                    modifier = Modifier.widthIn(max = 360.dp).padding(top = 16.dp),
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.secondary
                )
                Row {
                    if (enableGraphics != null) {
                        TextButton(onClick = enableGraphics, enabled = !busy) { Text("开启画面兼容模式") }
                    } else {
                        TextButton(onClick = onExportDebugLogs, enabled = !busy) { Text("导出日志") }
                    }
                    TextButton(onClick = onDismissExitHint) { Text("知道了") }
                }
            }
            space?.let { Text(it, Modifier.padding(top = 12.dp), textAlign = TextAlign.Center) }
            if (installationRequired && !compatibilityReport.isIgnoringBatteryOptimizations) {
                TextButton(onClick = onRequestBatteryOptimization, enabled = !busy) {
                    Text("允许后台运行，方便切出去登录")
                }
            }
        }
        Spacer(Modifier.height(36.dp))
        PrimaryAction(
            launchLabel, !busy && !loading, onLaunch,
            Modifier.widthIn(max = 360.dp)
        )
        if (showRestart && !installationRequired) {
            TextButton(onClick = onRestart, enabled = !busy) { Text("重启游戏") }
        }
    }
}

private fun CachedPatchMetadata.sourceTitle(): String = when {
    legacyPatch -> "旧版混合汉化"
    patchVersion != null && onlineSourceUrl == TranslationSourceStore.MEOWPHISTO_RELEASES_URL -> "零协会 + MEOWPHISTO"
    onlineSourceUrl == TranslationSourceStore.ZERO_ASSOCIATION_RELEASES_URL -> "零协会汉化"
    else -> sourceLabel.substringBefore("（").ifBlank { "本地汉化" }
}

@Composable
private fun TranslationPage(
    lastInstall: PatchInstallSummary?,
    cachedMeta: CachedPatchMetadata?,
    fontState: GameFontState?,
    onSelectFont: (GameFont) -> Unit,
    onImportFont: () -> Unit,
    dropInPath: String,
    translationEnabled: Boolean,
    busy: Boolean,
    restartPending: Boolean,
    onRestart: () -> Unit,
    hasDropInAccess: Boolean = true,
    translationSources: List<TranslationSource>,
    selectedTranslationSource: TranslationSource,
    onToggleTranslationEnabled: (Boolean) -> Unit,
    onSelectTranslationSource: (String) -> Unit,
    onAddTranslationSource: (name: String, url: String) -> String?,
    onUpdateTranslationSource: (id: String, name: String, url: String) -> String?,
    onDeleteTranslationSource: (String) -> Unit,
    onCheckTranslationSourceUpdateClick: () -> Unit,
    onManagePacksClick: () -> Unit = {},
    onImportArchiveClick: () -> Unit,
    onImportFolderClick: () -> Unit,
    onScanDropInAndRefreshClick: () -> Unit
) {
    var showSourceDialog by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }

    PageColumn {
        SwitchRow(
            title = "使用汉化",
            detail = when {
                !translationEnabled && cachedMeta == null -> "开启后会自动下载汉化包。"
                !translationEnabled -> "已关闭，汉化包还在。"
                cachedMeta == null -> "还没安装汉化包。"
                cachedMeta.needsPatchRepair(selectedTranslationSource) -> "旧包里还有补丁，点「检查更新」换成所选汉化。"
                lastInstall?.version != cachedMeta.version -> "已安装 ${cachedMeta.displayName()}，等游戏下载完资源再启动。"
                restartPending -> "已安装 ${cachedMeta.displayName()}，重启游戏后生效。"
                else -> "当前用的是 ${cachedMeta.displayName()}"
            },
            checked = translationEnabled,
            enabled = !busy,
            onChange = onToggleTranslationEnabled
        )
        Divider()
        Group("汉化来源") {
            Text(selectedTranslationSource.displayName)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("检查更新", !busy, onCheckTranslationSourceUpdateClick, Modifier.weight(1f))
                Action("换个来源", !busy, { showSourceDialog = true }, Modifier.weight(1f))
            }
            if (LauncherTasks.updateNote.isNotEmpty()) Hint(LauncherTasks.updateNote)
            if (restartPending && translationEnabled && lastInstall?.indexActivated == true) {
                PrimaryAction("重启并应用更改", !busy, onRestart)
            }
        }
        Divider()
        Group("游戏字体") {
            if (fontState == null) {
                Hint(if (busy) "正在读取字体…" else "没能读取字体设置。")
            } else {
                GameFontPicker(fontState, busy, onSelectFont, onImportFont)
            }
        }
        TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "收起高级设置" else "高级设置") }
        if (!advanced) return@PageColumn
        Divider()
        Group("本地汉化包") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("选 ZIP 或 7Z", !busy, onImportArchiveClick, Modifier.weight(1f))
                Action("选文件夹", !busy, onImportFolderClick, Modifier.weight(1f))
            }
            val folder = if (hasDropInAccess) dropInPath.removePrefix("/storage/emulated/0/") else "Download/LimbusLocalizer"
            Hint("也可以把汉化包放进 $folder。")
            if (!hasDropInAccess) Hint("扫描这个目录需要允许访问所有文件。")
            Action(if (hasDropInAccess) "扫描并安装" else "授权并安装", !busy, onScanDropInAndRefreshClick)
            TextButton(onClick = onManagePacksClick, enabled = !busy) { Text("管理汉化包") }
        }
    }

    if (showSourceDialog) {
        TranslationSourceManageDialog(
            sources = translationSources,
            selectedSource = selectedTranslationSource,
            onDismiss = { showSourceDialog = false },
            onSelect = { id ->
                onSelectTranslationSource(id)
                showSourceDialog = false
            },
            onAdd = onAddTranslationSource,
            onUpdate = onUpdateTranslationSource,
            onDelete = { id ->
                onDeleteTranslationSource(id)
                if (id == selectedTranslationSource.id) showSourceDialog = false
            }
        )
    }
}

@Composable
private fun GameFontPicker(
    state: GameFontState,
    busy: Boolean,
    onSelect: (GameFont) -> Unit,
    onImport: () -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(state.label(state.selected), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = { open = true }, enabled = !busy) { Text("换字体") }
    }
    var preview by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    FontSample(state.selected, detailed = true, preview = preview)
    if (editing) {
        OutlinedTextField(
            value = preview, onValueChange = { preview = it.take(80) },
            label = { Text("输入想预览的中文") }, maxLines = 3,
            modifier = Modifier.fillMaxWidth(), shape = ControlShape
        )
    }
    TextButton(onClick = { editing = !editing }) { Text(if (editing) "收起输入框" else "试试自己的文字") }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        shape = PanelShape,
        title = { Text("游戏字体") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                state.choices.forEach { font ->
                    val selected = font == state.selected
                    Row(
                        modifier = Modifier.fillMaxWidth().selectable(
                            selected = selected, enabled = !busy, role = Role.RadioButton,
                            onClick = {
                                open = false
                                if (!selected) onSelect(font)
                            }
                        ).padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RadioButton(selected, onClick = null)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(state.label(font), style = MaterialTheme.typography.titleSmall,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (font.url != null && font !in state.downloaded) {
                                font.sample?.let {
                                    Image(
                                        painter = painterResource(it),
                                        contentDescription = "经理，准备出发吧。 123",
                                        modifier = Modifier.height(22.dp),
                                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant)
                                    )
                                }
                                Hint("下载并使用 · ${formatPatchSize(font.bytes)}")
                            } else {
                                FontSample(font, detailed = false, preview = preview)
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { open = false; onImport() }) {
                Text("导入 TTF 或 OTF")
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } }
    )
}

@Composable
private fun FontSample(font: GameFont, detailed: Boolean, preview: String) {
    val context = LocalContext.current.applicationContext
    val revision = LauncherTasks.revision
    var family by remember(font, revision) { mutableStateOf<FontFamily?>(null) }
    var failed by remember(font, revision) { mutableStateOf(false) }
    LaunchedEffect(font, revision) {
        val face = withContext(Dispatchers.IO) {
            runCatching { GameFontStore(context).preview(font) }.getOrNull()
        }
        if (face != null) family = FontFamily(face) else failed = true
    }
    if (family == null) {
        Hint(if (failed) "无法预览这个字体。" else "正在加载预览…")
    } else {
        Text(
            preview.ifBlank { if (detailed) "「经理，今天也请多多指教。」\n攻击威力 +2　伤害量 +15%" else "经理，准备出发吧。 123" },
            maxLines = if (detailed) 4 else 2, overflow = TextOverflow.Ellipsis,
            fontFamily = family, style = if (detailed) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun Notes(label: String, text: String) {
    if (text.isBlank()) return
    var expanded by remember(text) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起说明" else label) }
    if (expanded) ReleaseNotesMarkdownBox(markdown = text)
}

@Composable
internal fun PackPicker(
    installed: List<CachedPatchMetadata>,
    candidates: List<DropInCandidate>,
    hasAccess: Boolean,
    onRequestAccess: () -> Unit,
    onDismiss: () -> Unit,
    onSelectPack: (CachedPatchMetadata) -> Unit,
    onSelectFile: (DropInCandidate) -> Unit,
    onDeletePack: (CachedPatchMetadata) -> Unit,
    onDeleteFile: (DropInCandidate) -> Unit
) {
    var deleting by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = PanelShape,
        title = { Text(if (deleting) "删除汉化包" else "管理汉化包") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Group("已安装") {
                    if (installed.isEmpty()) Hint("还没装汉化包")
                    installed.forEach { pack ->
                        PackRow(
                            title = "v${pack.version}",
                            detail = pack.sourceLabel,
                            action = if (pack.isActive) "当前使用" else "切换",
                            enabled = !pack.isActive,
                            deleting = deleting
                        ) { if (deleting) onDeletePack(pack) else onSelectPack(pack) }
                    }
                }
                if (candidates.isNotEmpty() || !hasAccess) {
                    Divider()
                    Group("手机上的原文件") {
                        if (!hasAccess && !deleting) {
                            Hint("允许访问所有文件后，才能扫描下载目录。")
                            Action("授权并安装", true, onRequestAccess)
                        }
                        candidates.forEach { file ->
                            PackRow(
                                title = file.name,
                                detail = if (file.isArchive) formatPatchSize(file.sizeBytes) else "文件夹",
                                action = "安装",
                                deleting = deleting
                            ) { if (deleting) onDeleteFile(file) else onSelectFile(file) }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (installed.isNotEmpty() || candidates.isNotEmpty()) {
                TextButton(onClick = { deleting = !deleting }) { Text(if (deleting) "返回" else "删除…") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
private fun PackRow(
    title: String, detail: String, action: String, enabled: Boolean = true, deleting: Boolean, onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled || deleting, onClick = onClick).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
        Text(
            if (deleting) "删除" else action,
            color = when {
                deleting -> MaterialTheme.colorScheme.error
                enabled -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.secondary
            }
        )
    }
}

@Composable
private fun TranslationSourceManageDialog(
    sources: List<TranslationSource>,
    selectedSource: TranslationSource,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onAdd: (name: String, url: String) -> String?,
    onUpdate: (id: String, name: String, url: String) -> String?,
    onDelete: (String) -> Unit
) {
    var editingMode by remember { mutableStateOf(false) }
    var editingSourceId by remember { mutableStateOf<String?>(null) }
    var nameInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = PanelShape,
        title = {
            Text(
                text = when {
                    editingMode && editingSourceId == null -> "添加来源"
                    editingMode -> "编辑来源"
                    else -> "选择汉化来源"
                },
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (editingMode) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = {
                            nameInput = it
                            formError = null
                        },
                        label = { Text("名称") },
                        placeholder = { Text("汉化组名称") },
                        singleLine = true,
                        shape = ControlShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = {
                            urlInput = it
                            formError = null
                        },
                        label = { Text("GitHub 公开仓库或发布页链接") },
                        placeholder = { Text("https://github.com/owner/repo/releases") },
                        singleLine = true,
                        shape = ControlShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!formError.isNullOrBlank()) {
                        Text(
                            text = formError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    sources.forEach { source ->
                        val isSelected = source.id == selectedSource.id
                        Surface(
                            onClick = { onSelect(source.id) },
                            shape = ControlShape,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            },
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = source.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = when {
                                            isSelected -> "已选"
                                            source.builtIn -> "内置"
                                            else -> "自定义"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                                Text(
                                    text = summarizeGitHubRepo(source.releaseUrl),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!source.builtIn) {
                                    Row(
                                        horizontalArrangement = Arrangement.End,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        TextButton(
                                            onClick = {
                                                editingSourceId = source.id
                                                nameInput = source.name
                                                urlInput = source.releaseUrl
                                                formError = null
                                                editingMode = true
                                            }
                                        ) {
                                            Text("编辑")
                                        }
                                        TextButton(
                                            onClick = { onDelete(source.id) }
                                        ) {
                                            Text("删除", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            editingSourceId = null
                            nameInput = ""
                            urlInput = ""
                            formError = null
                            editingMode = true
                        },
                        shape = ControlShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("添加来源")
                    }
                }
            }
        },
        confirmButton = {
            if (editingMode) {
                Button(
                    onClick = {
                        val err = if (editingSourceId == null) {
                            onAdd(nameInput, urlInput)
                        } else {
                            onUpdate(editingSourceId!!, nameInput, urlInput)
                        }
                        if (err != null) {
                            formError = err
                        } else {
                            onDismiss()
                        }
                    },
                    shape = ControlShape
                ) {
                    Text("保存")
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("关闭")
                }
            }
        },
        dismissButton = {
            if (editingMode) {
                TextButton(
                    onClick = {
                        editingMode = false
                        editingSourceId = null
                        formError = null
                    }
                ) {
                    Text("取消")
                }
            }
        }
    )
}

private fun summarizeGitHubRepo(url: String): String {
    val trimmed = url.trim()
    return trimmed
        .removePrefix("https://")
        .removePrefix("http://")
        .removeSuffix("/releases")
}

private fun CachedPatchMetadata.displayName(): String {
    if (legacyPatch) return "旧汉化包（含 MEOWPHISTO 补丁）"
    val label = sourceLabel.ifBlank { "汉化" }.substringBefore("（").substringBefore(" (")
    if (patchVersion != null && fullVersion != null && onlineSourceUrl == TranslationSourceStore.MEOWPHISTO_RELEASES_URL) {
        return "零协会 v$fullVersion + MEOWPHISTO 补丁 v$patchVersion"
    }
    if (patchVersion != null) {
        return "$label + MEOWPHISTO 补丁"
    }
    return "$label v$version"
}

private fun formatPatchSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return if (safe >= 1024L * 1024L) {
        String.format(java.util.Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
    } else {
        String.format(java.util.Locale.US, "%.1f KB", safe / 1024.0)
    }
}

@Composable
private fun MaintenancePage(
    containerStatus: ContainerStatus,
    busy: Boolean,
    storage: LauncherStorage?,
    onClearTemporary: () -> Unit,
    onRepairTranslation: () -> Unit,
    translationEnabled: Boolean,
    onSyncInstalledGame: () -> Unit,
    onOpenOfficialGame: () -> Unit,
    onExportResources: () -> Unit,
    onImportResources: () -> Unit,
    onExportDebugLogs: () -> Unit
) {
    var usage by remember(storage) { mutableStateOf<StorageUsage?>(null) }
    var failed by remember(storage) { mutableStateOf(false) }
    LaunchedEffect(storage, busy) {
        if (busy || storage == null) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) { runCatching { storage.usage() } }
        result.onFailure { PersistentDiagnosticLog.warn("Storage", "统计空间失败", it) }
        usage = result.getOrNull()
        failed = result.isFailure
    }
    PageColumn {
        Group("游戏和汉化") {
            Hint("游戏没更新就同步游戏。汉化不显示就修复汉化。")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("同步游戏", !busy, onSyncInstalledGame, Modifier.weight(1f))
                Action("修复汉化", !busy && containerStatus.gameImported && translationEnabled,
                    onRepairTranslation, Modifier.weight(1f))
            }
        }
        Divider()
        Group("启动器占用空间") {
            val sizes = usage
            if (sizes != null) {
                StorageRow("游戏资源", sizes.resources)
                StorageRow("汉化包和索引", sizes.packs)
                StorageRow("字体", sizes.fonts)
                StorageRow("临时文件", sizes.temporary)
                if (sizes.temporary > 0) {
                    Hint("只清理下载的汉化压缩包和临时文件，已装的汉化会保留。")
                    Action("清理临时文件", !busy, onClearTemporary)
                }
            } else {
                Hint(if (failed) "没能读完文件，稍后再打开工具页试试。" else "正在统计…")
            }
        }
        if (containerStatus.gameImported && containerStatus.officialGameInstalled && usage?.hasGameFiles == true) {
            Divider()
            Group("清理正版游戏资源") {
                Hint("两边都下过资源才需要清理。先确认账号已绑定，能从启动器登录。")
                Hint("打开正版游戏，在登录页点「Clear All Caches」（清除全部缓存）。清完就退出，别重新下载。")
                Action("打开正版游戏", !busy, onOpenOfficialGame)
            }
        }
        Divider()
        Group("换手机") {
            Hint("在旧手机导出资源，把 ZIP 传到新手机后导入。导入和导出都会关闭游戏。")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("导出资源", containerStatus.gameImported && !busy, onExportResources, Modifier.weight(1f))
                Action("导入资源", !busy, onImportResources, Modifier.weight(1f))
            }
        }
        Divider()
        Group("故障排查") {
            Hint("遇到闪退或黑屏，反馈时可以附上日志。")
            Action("导出日志", !busy, onExportDebugLogs)
        }
    }
}

@Composable
private fun StorageRow(label: String, bytes: Long) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Hint(label)
        Text(storageSize(bytes), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SettingsPage(
    compatibilityReport: DeviceCompatibilityReport,
    onRequestBatteryOptimization: () -> Unit,
    onOpenCompatibilitySettings: () -> Unit,
    busy: Boolean,
    gameRunning: Boolean,
    selectedAppIcon: AppIconPreset,
    onSelectAppIcon: (AppIconPreset) -> Unit,
    screenOrientationMode: Int,
    onScreenOrientationModeChange: (Int) -> Unit,
    autoCheckTranslationSourceEnabled: Boolean,
    onToggleAutoCheckTranslationSource: (Boolean) -> Unit,
    forceOpenGlEsEnabled: Boolean,
    onToggleForceOpenGlEs: (Boolean) -> Unit,
    launcherUpdateState: LauncherUpdateState,
    onCheckLauncherUpdateClick: () -> Unit,
    onDownloadLauncherUpdateClick: (LauncherUpdateRelease) -> Unit,
    onCancelLauncherUpdateDownloadClick: () -> Unit,
    onInstallLauncherUpdateClick: (File) -> Unit,
    onDismissLauncherUpdateClick: (LauncherUpdateRelease) -> Unit
) {
    PageColumn {
        Group("启动器 v${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）") {
            when (val state = launcherUpdateState) {
                LauncherUpdateState.Idle, is LauncherUpdateState.UpToDate -> {
                    if (state is LauncherUpdateState.UpToDate) Hint(state.checkedAtSummary)
                    PrimaryAction("检查并更新", !busy && !gameRunning, onCheckLauncherUpdateClick)
                }
                LauncherUpdateState.Checking -> Hint("正在检查更新…")
                is LauncherUpdateState.Available -> {
                    val release = state.release
                    Hint("发现新版 ${release.displayLabel}" + (release.sizeBytes?.let { " · ${formatMegabytes(it)}" } ?: ""))
                    Notes("更新内容", release.releaseNotesSummary)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryAction("一键更新", !busy, { onDownloadLauncherUpdateClick(release) }, Modifier.weight(1f))
                        TextButton(onClick = { onDismissLauncherUpdateClick(release) }) { Text("暂不更新") }
                    }
                }
                is LauncherUpdateState.Downloading -> {
                    val total = state.totalBytes
                    val downloaded = state.downloadedBytes
                    if (total > 0L) {
                        Hint("正在下载 ${formatMegabytes(downloaded)} / ${formatMegabytes(total)}")
                        LinearProgressIndicator(
                            progress = { (downloaded.toFloat() / total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Hint("已下载 ${formatMegabytes(downloaded)}")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    DownloadEstimate(DownloadProgress(downloaded, total, state.bytesPerSecond))
                    TextButton(onClick = onCancelLauncherUpdateDownloadClick) { Text("取消下载") }
                }
                is LauncherUpdateState.ReadyToInstall -> {
                    Hint(if (gameRunning) "新版已下载，退出游戏后就能安装。" else "${state.release.displayLabel} 已下载，安装会保留游戏数据。")
                    PrimaryAction("安装新版", !busy && !gameRunning, { onInstallLauncherUpdateClick(state.apkFile) })
                }
                is LauncherUpdateState.Error -> {
                    Hint(state.message)
                    val release = state.release
                    if (release != null) {
                        PrimaryAction("重试安装", !busy, { onDownloadLauncherUpdateClick(release) })
                    }
                    Action("重新检查并安装", !busy, onCheckLauncherUpdateClick)
                }
            }
        }
        Divider()
        SwitchRow("自动更新汉化", "启动前更新在线汉化包，保留自己导入的包。", autoCheckTranslationSourceEnabled, !busy, onToggleAutoCheckTranslationSource)
        Divider()
        Group("后台运行") {
            Hint("切回游戏时要重新加载，可以试试这些设置。")
            if (!compatibilityReport.isIgnoringBatteryOptimizations) {
                Action("允许后台运行", !busy, onRequestBatteryOptimization)
            }
            TextButton(onClick = onOpenCompatibilitySettings, enabled = !busy) { Text("打开自启动设置") }
        }
        SwitchRow("画面兼容模式", "战斗时容易闪退，可以试试。重启游戏后生效。", forceOpenGlEsEnabled, !busy, onToggleForceOpenGlEs)
        Divider()
        Group("横屏方向") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(
                    LimbusOrientationManager.MODE_LANDSCAPE to "正常横屏",
                    LimbusOrientationManager.MODE_REVERSE_LANDSCAPE to "反向横屏"
                ).forEach { (mode, label) ->
                    val active = screenOrientationMode == mode
                    OutlinedButton(
                        onClick = { onScreenOrientationModeChange(mode) },
                        enabled = !busy,
                        shape = ControlShape,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                        modifier = Modifier.weight(1f).semantics { selected = active }
                    ) { Text(label) }
                }
            }
        }
        Divider()
        Group("桌面图标") {
            Hint(if (gameRunning) "先退出游戏，再换图标。" else "选好后，回到桌面就能看到新图标。")
            AppIconPreset.entries.chunked(4).forEach { presets ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    presets.forEach { preset ->
                        val active = preset == selectedAppIcon
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !busy && !gameRunning) { onSelectAppIcon(preset) }
                                .semantics { selected = active }
                                .padding(vertical = 6.dp)
                        ) {
                            val shape = RoundedCornerShape(12.dp)
                            Image(
                                painter = painterResource(preset.iconRes),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(54.dp)
                                    .border(2.dp, if (active) MaterialTheme.colorScheme.secondary else Color.Transparent, shape)
                                    .padding(4.dp).clip(RoundedCornerShape(8.dp))
                            )
                            Text(
                                preset.displayName,
                                color = if (active) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    repeat(4 - presets.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun DownloadEstimate(progress: DownloadProgress) {
    val speed = progress.bytesPerSecond
    if (speed <= 0L) return
    val rate = if (speed < 1024 * 1024) "${(speed / 1024).coerceAtLeast(1)} KB" else formatMegabytes(speed)
    val remaining = progress.secondsLeft?.let { seconds ->
        if (seconds < 60) " · 还需约 $seconds 秒" else " · 还需约 ${(seconds + 59) / 60} 分钟"
    }.orEmpty()
    Hint("$rate/s$remaining")
}

private fun formatMegabytes(bytes: Long): String {
    val mb = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
    return String.format(java.util.Locale.US, "%.1f MB", mb)
}

@Composable
private fun PageColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content
    )
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
        content()
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(
            value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Hint(detail)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}

@Composable
private fun PrimaryAction(label: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick, enabled = enabled, shape = ControlShape,
        colors = ButtonDefaults.buttonColors(containerColor = LimbusRed, contentColor = Color.White),
        modifier = modifier.fillMaxWidth().heightIn(min = 50.dp)
    ) { Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
}

@Composable
private fun Action(label: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick, enabled = enabled, shape = ControlShape,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)
    ) { Text(label, textAlign = TextAlign.Center) }
}

@Composable
private fun TerminalBusyDialog(message: String, onCancel: (() -> Unit)? = null) {
    val progress = LauncherTasks.download
    val skip = LauncherTasks.skippable
    AlertDialog(
        onDismissRequest = {},
        shape = PanelShape,
        confirmButton = {
            if (skip) {
                TextButton(onClick = {
                    LauncherTasks.skipped = true
                    LauncherTasks.skippable = false
                    LauncherTasks.stage = "正在跳过更新…"
                }) { Text("跳过更新") }
            } else if (onCancel != null) {
                TextButton(onClick = onCancel) { Text("取消") }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Text(message, style = MaterialTheme.typography.titleMedium)
                if (progress != null && progress.total > 0) {
                    val part = (progress.bytes.toFloat() / progress.total).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { part }, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Hint("${formatMegabytes(progress.bytes)} / ${formatMegabytes(progress.total)}")
                        Text("${(part * 100).toInt()}%")
                    }
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (progress != null) Hint("已下载 ${formatMegabytes(progress.bytes)}")
                }
                if (progress != null) DownloadEstimate(progress)
            }
        }
    )
}
