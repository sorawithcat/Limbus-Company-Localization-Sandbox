package com.example.limbuszhcn

import com.lody.virtual.client.hook.delegate.LimbusOrientationManager

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.limbuszhcn.container.AndroidContainerRuntimeFactory
import com.example.limbuszhcn.container.AndroidInstalledGameImporter
import com.example.limbuszhcn.container.CachedPatchMetadata
import com.example.limbuszhcn.container.ContainerPatchInstaller
import com.example.limbuszhcn.container.ContainerStatus
import com.example.limbuszhcn.container.GraphicsCompatPolicy
import com.example.limbuszhcn.container.LocalContainerRuntime
import com.example.limbuszhcn.container.LocalizeSnapshotExporter
import com.example.limbuszhcn.container.MicrogContainerConfig
import com.example.limbuszhcn.container.TranslationRedirectGate
import com.example.limbuszhcn.gamefs.PatchInstallSummary
import com.example.limbuszhcn.ui.theme.LimbusZhCNTheme
import com.example.limbuszhcn.update.ArchiveValidationException
import com.example.limbuszhcn.update.DownloadValidationException
import com.example.limbuszhcn.update.TranslationHttpException
import com.example.limbuszhcn.update.TranslationProtocolException
import com.example.limbuszhcn.update.GeminiLangPackImporter
import com.example.limbuszhcn.update.GitHubPackReleaseInfo
import com.example.limbuszhcn.update.IncrementalPatchUiState
import com.example.limbuszhcn.update.LauncherSelfUpdateManager
import com.example.limbuszhcn.update.LauncherSelfUpdatePolicy
import com.example.limbuszhcn.update.LauncherUpdateRelease
import com.example.limbuszhcn.update.LauncherUpdateState
import com.example.limbuszhcn.update.MultiSourceGitHubClient
import com.example.limbuszhcn.update.TranslationSource
import com.example.limbuszhcn.update.TranslationSourceCheckState
import com.example.limbuszhcn.update.TranslationSourceStore
import com.example.limbuszhcn.update.TranslationSourceUpdatePolicy
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 承载 Limbus PE 虚拟容器汉化启动器的主界面，支持：
 * 1. VirtualApp 完整系统栈过 AppSealing 壳引导《边狱公司》；
 * 2. 内置 microG 支持容器内 Google 账号直登；
 * 3. `GEMINI_zh-CN` 本地 `.zip`/`.7z` 导入、文件夹导入与 `DropIn_Lang_Pack` 固定路径热更新；
 * 4. 原生 `ChineseFont.ttf` 动态 SDF 黑边字体挂载与每周四热更自动重编索引。
 */
class MainActivity : ComponentActivity() {
    private enum class GameAction { INSTALL, LAUNCH, RESTART, SYNC, FULL, INCREMENTAL }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        PersistentDiagnosticLog.info(
            TAG,
            "Notification permission result granted=$granted"
        )
    }

    private val containerRuntime by lazy {
        AndroidContainerRuntimeFactory.create(
            applicationContext,
            filesDir.toPath().resolve("container-workspace")
        )
    }
    private val gameInstaller by lazy { GameInstaller(applicationContext, containerRuntime) }
    private val deviceCompatibility by lazy { DeviceCompatibility(applicationContext) }
    private val translationCacheRoot by lazy { filesDir.toPath().resolve("translation-cache") }
    private val gameFonts by lazy { GameFontStore(applicationContext) }
    private val geminiImporter: GeminiLangPackImporter by lazy {
        GeminiLangPackImporter(translationCacheRoot, stageForInstall = true) {
            translations.installFullPack(translationSourceStore.selectedSource())
            requireNotNull(createInstaller().resolveActivePatchDirectory()) { "完整汉化包没装好，请重试。" }
        }
    }
    private val launcherUpdateManager by lazy { LauncherTasks.updater(applicationContext) }
    private val translationSourceStore by lazy {
        TranslationSourceStore(getSharedPreferences("limbus_settings", MODE_PRIVATE))
    }

    private var pendingGameRestartForNewIndex by LauncherTasks.restart

    @Volatile
    private var suppressPendingIconApplyOnNextStop: Boolean = false

    private var taskIconSet = false
    private var onResumeGameStateRefresh: (() -> Unit)? = null
    private val gameStateRefreshSeq = AtomicLong(0L)

    private fun readContainerStatus(): ContainerStatus =
        runCatching {
            val status = containerRuntime.status()
            val installedVersion = runCatching {
                AndroidInstalledGameImporter.installedVersionCode(packageManager)
            }.getOrNull()
            status.withInstalledVersion(installedVersion)
        }.getOrElse { error ->
            PersistentDiagnosticLog.error(TAG, "readContainerStatus failed", error)
            ContainerStatus(
                available = false,
                gameImported = false,
                message = "读取容器状态异常: ${error.userMessage()}"
            )
        }

    private fun createInstaller(): ContainerPatchInstaller =
        ContainerPatchInstaller(
            cacheRoot = translationCacheRoot,
            storage = containerRuntime.storage(),
            observeResources = true
        )

    private val translations: TranslationUpdates by lazy {
        TranslationUpdates(translationCacheRoot, geminiImporter, ::createInstaller)
    }

    private fun hasDropInStorageAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    private fun openAllFilesAccessSettings(launch: (Intent) -> Unit): String {
        val appSpecific = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        return runCatching {
            launch(appSpecific)
            PersistentDiagnosticLog.info(TAG, "Opened app-specific all files access settings")
            "允许访问所有文件后，回来就能自动安装。"
        }.getOrElse { primaryError ->
            PersistentDiagnosticLog.warn(
                TAG,
                "App-specific all files access intent unavailable, falling back",
                primaryError
            )
            runCatching {
                launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                PersistentDiagnosticLog.info(TAG, "Opened global all files access settings")
                "请允许「边狱公司」访问所有文件。"
            }.getOrElse { fallbackError ->
                PersistentDiagnosticLog.error(
                    TAG,
                    "Unable to open all files access settings",
                    fallbackError
                )
                fallbackError.userMessage()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PersistentDiagnosticLog.info(
            TAG,
            "MainActivity.onCreate pid=${Process.myPid()} taskId=$taskId intent=${intent.describeForLog()}"
        )
        LauncherTaskWatcherService.start(applicationContext)
        launchContainerGameFromDebugIntent(intent)
        enableEdgeToEdge()

        val dropInDir = filesDir.resolve("DropIn_Lang_Pack")
        val preferences = getSharedPreferences("limbus_settings", MODE_PRIVATE)
        preferences.edit()
            .remove(LEGACY_KEY_RELAY_BASE_URL)
            .remove(LEGACY_KEY_TOKEN)
            .remove(LEGACY_KEY_TRANSLATION_CHANNEL)
            .apply()
        requestNotificationPermissionOnce(preferences)
        val initialAppIcon = AppIconPreset.defaultPreset

        setContent {
            var loading by remember { mutableStateOf(true) }
            var storageGiB by remember { mutableStateOf<Long?>(null) }
            var containerStatus by remember { mutableStateOf(ContainerStatus(true, false, "")) }
            var lastInstall by remember { mutableStateOf<PatchInstallSummary?>(null) }
            var cachedMeta by remember { mutableStateOf<CachedPatchMetadata?>(null) }
            var fontState by remember { mutableStateOf<GameFontState?>(null) }
            var translationEnabled by remember {
                mutableStateOf(preferences.getBoolean(KEY_TRANSLATION_ENABLED, true))
            }
            var compatibilityReport by remember {
                mutableStateOf(runCatching { deviceCompatibility.report() }.getOrElse { DeviceCompatibility(applicationContext).report() })
            }
            var translationSources by remember {
                mutableStateOf(translationSourceStore.loadSources())
            }
            var selectedTranslationSource by remember {
                mutableStateOf(translationSourceStore.selectedSource())
            }
            var autoCheckTranslationSourceEnabled by remember {
                mutableStateOf(preferences.getBoolean(KEY_AUTO_CHECK_TRANSLATION_SOURCE, true))
            }
            var forceOpenGlEsEnabled by remember {
                mutableStateOf(preferences.getBoolean(KEY_FORCE_OPENGL_ES, false))
            }
            var translationSourceCheckState by remember {
                mutableStateOf<TranslationSourceCheckState>(TranslationSourceCheckState.Idle)
            }
            var acknowledgedTranslationUpdateKeys by remember {
                mutableStateOf(
                    preferences.getStringSet(KEY_ACK_TRANSLATION_UPDATE_KEYS, emptySet())
                        ?.toSet()
                        .orEmpty()
                )
            }
            var incrementalPatchState by remember {
                mutableStateOf<IncrementalPatchUiState>(IncrementalPatchUiState.Idle)
            }
            var latestIncrementalRelease by remember {
                mutableStateOf<GitHubPackReleaseInfo?>(null)
            }
            var busy by LauncherTasks.busy
            var busyMessage by LauncherTasks.stageState
            var gameRunning by remember { mutableStateOf(false) }
            var resourceCancellation by LauncherTasks.transfer
            var pendingDiagnosticArchive by remember { mutableStateOf<File?>(null) }
            var showPackSelectionDialog by remember { mutableStateOf(false) }
            var packToDelete by remember { mutableStateOf<CachedPatchMetadata?>(null) }
            var candidateToDelete by remember { mutableStateOf<GeminiLangPackImporter.DropInCandidate?>(null) }
            var screenOrientationMode by remember {
                mutableStateOf(LimbusOrientationManager.getOrientationMode(this@MainActivity))
            }
            var installedPatches by remember { mutableStateOf<List<CachedPatchMetadata>>(emptyList()) }
            var dropInCandidates by remember { mutableStateOf<List<GeminiLangPackImporter.DropInCandidate>>(emptyList()) }
            var hasDropInAccess by remember { mutableStateOf(hasDropInStorageAccess()) }
            var dropInPath by remember { mutableStateOf(dropInDir.absolutePath) }
            var selectedAppIcon by remember {
                mutableStateOf(initialAppIcon)
            }
            var launcherUpdateState by LauncherTasks.apkState
            var latestAvailableRelease by LauncherTasks.apkRelease
            var acknowledgedUpdateKey by remember {
                mutableStateOf(launcherUpdateManager.acknowledgedUpdateKey())
            }
            var updateDownloadCancel by LauncherTasks.apkCancel
            var pendingInstallApkFile by rememberSaveable {
                mutableStateOf<File?>(null)
            }
            var message by LauncherTasks.message

            val showUpdateBadge = LauncherSelfUpdatePolicy.shouldShowReminderDot(
                release = latestAvailableRelease,
                currentVersionName = BuildConfig.VERSION_NAME,
                currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
                acknowledgedUpdateKey = acknowledgedUpdateKey
            )
            val currentLocalTranslationVersion = cachedMeta?.patchVersion ?: cachedMeta?.version ?: lastInstall?.version
            val hasBaseTranslationPack = cachedMeta != null
            var setupPending by remember { mutableStateOf(preferences.getBoolean(KEY_SETUP_PENDING, false)) }
            val installationRequired = setupPending || !containerStatus.gameImported || (translationEnabled && !hasBaseTranslationPack)
            val pendingTranslationReminderKeys = TranslationSourceUpdatePolicy.pendingReminderKeys(
                autoCheckEnabled = autoCheckTranslationSourceEnabled,
                fullCheckState = translationSourceCheckState,
                selectedSourceId = selectedTranslationSource.id,
                incrementalRelease = latestIncrementalRelease?.takeIf {
                    selectedTranslationSource.supportsPatches && cachedMeta?.matchesSource(selectedTranslationSource) == true
                },
                hasBasePack = hasBaseTranslationPack,
                localVersion = currentLocalTranslationVersion,
                acknowledgedKeys = acknowledgedTranslationUpdateKeys
            )
            val showTranslationUpdateBadge = pendingTranslationReminderKeys.isNotEmpty()

            fun acknowledgeTranslationUpdateKeys(keys: Set<String>) {
                if (keys.isEmpty()) return
                val merged = TranslationSourceUpdatePolicy.mergeAcknowledgedKeys(
                    acknowledgedTranslationUpdateKeys,
                    keys
                )
                acknowledgedTranslationUpdateKeys = merged
                preferences.edit()
                    .putStringSet(KEY_ACK_TRANSLATION_UPDATE_KEYS, HashSet(merged))
                    .apply()
            }

            fun openSystemInstaller(apkFile: File) {
                if (!apkFile.isFile) {
                    launcherUpdateState = LauncherUpdateState.Error("安装包已失效，请重新下载。", latestAvailableRelease)
                    return
                }
                runCatching {
                    startActivity(launcherUpdateManager.buildInstallApkIntent(apkFile))
                    message = "请确认安装。游戏数据会保留。"
                }.onFailure { error ->
                    PersistentDiagnosticLog.error(TAG, "Unable to launch system installer", error)
                    launcherUpdateState = LauncherUpdateState.Error(
                        "打不开系统安装器，请重试。",
                        latestAvailableRelease
                    )
                }
            }

            val installPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) {
                val apk = pendingInstallApkFile ?: return@rememberLauncherForActivityResult
                pendingInstallApkFile = null
                if (launcherUpdateManager.canRequestPackageInstalls()) {
                    openSystemInstaller(apk)
                } else {
                    message = "没有安装权限，安装包已保留。"
                }
            }

            fun launchApkInstall(apkFile: File) {
                if (!launcherUpdateManager.canRequestPackageInstalls()) {
                    pendingInstallApkFile = apkFile
                    runCatching {
                        installPermissionLauncher.launch(launcherUpdateManager.buildUnknownSourcesSettingsIntent())
                        message = "允许安装未知应用后，返回继续安装。"
                    }.onFailure { error ->
                        PersistentDiagnosticLog.warn(TAG, "Cannot open install settings", error)
                        pendingInstallApkFile = null
                        message = "打不开设置，请手动允许安装未知应用。"
                    }
                    return
                }
                openSystemInstaller(apkFile)
            }

            fun downloadLauncherUpdate(release: LauncherUpdateRelease, installNow: Boolean) {
                if (updateDownloadCancel != null) return
                val cancelFlag = AtomicBoolean(false)
                updateDownloadCancel = cancelFlag
                launcherUpdateState = LauncherUpdateState.Downloading(
                    release = release,
                    downloadedBytes = 0L,
                    totalBytes = release.sizeBytes ?: -1L
                )
                Thread {
                    val result = runCatching {
                        launcherUpdateManager.downloadAndVerify(
                            release = release,
                            currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
                            cancelled = cancelFlag
                        ) { downloaded, total ->
                            runOnUiThread {
                                if (!cancelFlag.get()) {
                                    launcherUpdateState = LauncherUpdateState.Downloading(
                                        release = release,
                                        downloadedBytes = downloaded,
                                        totalBytes = total
                                    )
                                }
                            }
                        }
                    }
                    runOnUiThread {
                        updateDownloadCancel = null
                        result.fold(
                            onSuccess = { apkFile ->
                                launcherUpdateState = LauncherUpdateState.ReadyToInstall(release, apkFile)
                                if (!cancelFlag.get()) {
                                    if (installNow && !busy && !gameRunning && !isDestroyed &&
                                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                                    ) launchApkInstall(apkFile)
                                }
                            },
                            onFailure = { error ->
                                if (error is LauncherSelfUpdateManager.CancelledDownloadException) {
                                    launcherUpdateState = LauncherUpdateState.Available(release)
                                    message = "已取消下载"
                                } else {
                                    PersistentDiagnosticLog.warn(
                                        TAG,
                                        "Launcher self-update download/verify failed",
                                        error
                                    )
                                    launcherUpdateState = LauncherUpdateState.Error(
                                        error.userMessage(),
                                        release
                                    )
                                }
                            }
                        )
                    }
                }.start()
            }

            fun checkLauncherUpdate(silent: Boolean) {
                if (launcherUpdateState is LauncherUpdateState.Checking
                    || launcherUpdateState is LauncherUpdateState.Downloading
                ) {
                    return
                }
                launcherUpdateState = LauncherUpdateState.Checking
                Thread {
                    val result = runCatching { launcherUpdateManager.fetchLatestRelease() }
                    runOnUiThread {
                        result.fold(
                            onSuccess = { release ->
                                launcherUpdateManager.markAutoCheckCompleted()
                                val hasNew = LauncherSelfUpdatePolicy.isUpdateAvailable(
                                    release = release,
                                    currentVersionName = BuildConfig.VERSION_NAME,
                                    currentVersionCode = BuildConfig.VERSION_CODE.toLong()
                                )
                                if (hasNew) {
                                    latestAvailableRelease = release
                                    downloadLauncherUpdate(release, installNow = !silent)
                                } else {
                                    latestAvailableRelease = null
                                    if (silent) {
                                        launcherUpdateState = LauncherUpdateState.Idle
                                    } else {
                                        launcherUpdateState = LauncherUpdateState.UpToDate(
                                            "已是最新版"
                                        )
                                    }
                                }
                            },
                            onFailure = { error ->
                                PersistentDiagnosticLog.warn(
                                    TAG,
                                    "Launcher self-update check failed silent=$silent",
                                    error
                                )
                                if (silent) {
                                    launcherUpdateState = LauncherUpdateState.Idle
                                } else {
                                    launcherUpdateState = LauncherUpdateState.Error(
                                        "检查失败。${error.userMessage()}",
                                        latestAvailableRelease
                                    )
                                }
                            }
                        )
                    }
                }.start()
            }

            fun checkMeowphistoIncrementalPatch(silent: Boolean) {
                val source = selectedTranslationSource
                if (!source.supportsPatches) return
                if (incrementalPatchState is IncrementalPatchUiState.Checking) {
                    return
                }
                if (!silent || latestIncrementalRelease == null) {
                    incrementalPatchState = IncrementalPatchUiState.Checking
                }
                Thread {
                    val result = runCatching {
                        translations.fetchPatch(source)
                    }
                    runOnUiThread {
                        if (selectedTranslationSource != source) return@runOnUiThread
                        result.fold(
                            onSuccess = { release ->
                                MultiSourceGitHubClient.markAutoIncrementalCheckCompleted(preferences)
                                latestIncrementalRelease = release
                                incrementalPatchState = IncrementalPatchUiState.Available(release)
                            },
                            onFailure = { error ->
                                PersistentDiagnosticLog.warn(
                                    TAG,
                                    "MEOWPHISTO incremental patch check failed silent=$silent",
                                    error
                                )
                                incrementalPatchState = if (silent && latestIncrementalRelease != null) {
                                    IncrementalPatchUiState.Available(latestIncrementalRelease!!)
                                } else {
                                    IncrementalPatchUiState.Error(
                                        message = "没查到补丁。${error.userMessage()}",
                                        lastRelease = latestIncrementalRelease
                                    )
                                }
                            }
                        )
                    }
                }.start()
            }

            fun checkSelectedTranslationSourceUpdate(
                source: TranslationSource = selectedTranslationSource,
                silent: Boolean
            ) {
                val currentCheck = translationSourceCheckState
                if (currentCheck is TranslationSourceCheckState.Checking && currentCheck.sourceId == source.id) {
                    return
                }
                if (!silent) {
                    translationSourceCheckState = TranslationSourceCheckState.Checking(source.id)
                }
                Thread {
                    val result = runCatching { translations.fetchFullPack(source).info }
                    runOnUiThread {
                        if (selectedTranslationSource != source) {
                            return@runOnUiThread
                        }
                        result.fold(
                            onSuccess = { latest ->
                                val localVer = cachedMeta?.takeIf { it.matchesSource(source) }?.let { it.fullVersion ?: it.version }
                                val newer = TranslationSourceUpdatePolicy.isRemoteVersionNewer(
                                    remoteVersionRaw = latest.normalizedVersion,
                                    localVersionRaw = localVer
                                )
                                translationSourceCheckState = if (newer) {
                                    TranslationSourceCheckState.UpdateAvailable(latest, localVer)
                                } else {
                                    TranslationSourceCheckState.UpToDate(latest, localVer)
                                }
                                if (!silent) {
                                    acknowledgeTranslationUpdateKeys(setOf(latest.updateKey))
                                }
                            },
                            onFailure = { error ->
                                PersistentDiagnosticLog.warn(
                                    TAG,
                                    "Translation source update check failed source=${source.id} silent=$silent",
                                    error
                                )
                                if (!silent) {
                                    translationSourceCheckState = TranslationSourceCheckState.Error(
                                        sourceId = source.id,
                                        message = "检查失败。${error.userMessage()}"
                                    )
                                }
                            }
                        )
                    }
                }.start()
            }

            LaunchedEffect(Unit) {
                if (launcherUpdateState !is LauncherUpdateState.Downloading) {
                    Thread {
                        runCatching { launcherUpdateManager.cleanupStaleUpdates(BuildConfig.VERSION_CODE.toLong()) }
                        runOnUiThread {
                            if (!isDestroyed && launcherUpdateState !is LauncherUpdateState.ReadyToInstall) {
                                checkLauncherUpdate(silent = true)
                            }
                        }
                    }.start()
                }
            }

            fun scheduleForegroundGameStateRecheck(refreshToken: Long) {
                Thread {
                    runCatching { Thread.sleep(600L) }
                    if (gameStateRefreshSeq.get() != refreshToken) {
                        return@Thread
                    }
                    if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                        return@Thread
                    }
                    val recheckedRunning = runCatching {
                        containerRuntime.isGameRunning()
                    }.getOrDefault(false)
                    runOnUiThread {
                        if (gameStateRefreshSeq.get() == refreshToken &&
                            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                        ) {
                            gameRunning = recheckedRunning
                        }
                    }
                }.start()
            }

            fun syncUiSnapshots() {
                val initial = loading
                val refreshToken = gameStateRefreshSeq.incrementAndGet()
                val installer = runCatching { createInstaller() }.getOrNull()
                val status = readContainerStatus()
                val running = runCatching { containerRuntime.isGameRunning() }.getOrDefault(false)
                val active = runCatching { installer?.activeInstallSummary() }.getOrNull()
                val meta = runCatching { installer?.latestCachedPatchMetadata() }.getOrNull()
                val font = runCatching { gameFonts.snapshot() }
                    .onFailure { PersistentDiagnosticLog.warn(TAG, "读取游戏字体失败", it) }.getOrNull()
                val report = runCatching { deviceCompatibility.report() }.getOrNull()
                val access = hasDropInStorageAccess()
                val freeGiB = filesDir.usableSpace / (1024L * 1024 * 1024)
                val directory = runCatching { geminiImporter.ensureDropInDirectory(applicationContext) }.getOrDefault(dropInDir)
                val currentIcon = runCatching { AppIconManager.selectedPreset(applicationContext) }
                    .getOrDefault(AppIconPreset.defaultPreset)
                runOnUiThread {
                    if (refreshToken != gameStateRefreshSeq.get() || isDestroyed) return@runOnUiThread
                    storageGiB = freeGiB
                    loading = false
                    setupPending = preferences.getBoolean(KEY_SETUP_PENDING, false)
                    translationEnabled = preferences.getBoolean(KEY_TRANSLATION_ENABLED, true)
                    containerStatus = status
                    gameRunning = running
                    lastInstall = active
                    cachedMeta = meta
                    fontState = font
                    hasDropInAccess = access
                    dropInPath = directory.absolutePath
                    if (selectedAppIcon != currentIcon || !taskIconSet) {
                        selectedAppIcon = currentIcon
                        AppIconManager.applyTaskDescription(this@MainActivity, currentIcon)
                        taskIconSet = true
                    }
                    if (report != null) {
                        compatibilityReport = report
                    }
                }
                if (running) {
                    if (initial && installer != null && active == null && meta != null &&
                        preferences.getBoolean(KEY_TRANSLATION_ENABLED, true)
                    ) LauncherTasks.watchResources(containerRuntime, installer)
                    scheduleForegroundGameStateRecheck(refreshToken)
                }
            }

            fun refresh() {
                Thread {
                    synchronized(LauncherTasks.files) {
                        if (loading && !busy && LauncherTasks.firstLoad.compareAndSet(true, false)) {
                            runCatching { AppIconManager.reconcileAliasStates(applicationContext) }
                            runCatching {
                                LimbusZhCNApplication.clearLegacyNotificationShortcuts(applicationContext)
                                val compat = preferences.getBoolean(KEY_FORCE_OPENGL_ES,
                                    GraphicsCompatPolicy.isForceOpenGlEsEnabled(applicationContext))
                                GraphicsCompatPolicy.setForceOpenGlEsEnabled(applicationContext, compat)
                                runOnUiThread { forceOpenGlEsEnabled = compat }
                            }
                            runCatching {
                                createInstaller().cleanupStaleUpdates()
                                filesDir.resolve("container-imports").deleteRecursively()
                            }.onFailure { PersistentDiagnosticLog.warn(TAG, "清理临时文件失败", it) }
                        }
                        syncUiSnapshots()
                    }
                }.start()
            }
            onResumeGameStateRefresh = { if (!busy && !loading) refresh() }
            LaunchedEffect(LauncherTasks.revision) { refresh() }
            LaunchedEffect(resourceCancellation) {
                if (resourceCancellation != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            fun runTask(progressMessage: String = "正在处理…", block: () -> String) {
                if (!LauncherTasks.start(progressMessage)) return
                gameStateRefreshSeq.incrementAndGet()
                Thread {
                    val result = runCatching {
                        synchronized(LauncherTasks.files) {
                            val installer = createInstaller()
                            installer.cleanupStaleUpdates()
                            try {
                                block()
                            } finally {
                                runCatching { installer.cleanupStaleUpdates() }
                                    .onFailure { PersistentDiagnosticLog.warn(TAG, "清理更新缓存失败", it) }
                            }
                        }
                    }.getOrElse { error ->
                        PersistentDiagnosticLog.error(TAG, "Task failed stage=$progressMessage", error)
                        error.userMessage()
                    }
                    runOnUiThread {
                        loading = true
                        LauncherTasks.finish(result)
                    }
                }.start()
            }

            fun changeFont(label: String, change: () -> Unit) {
                runTask(label) {
                    change()
                    if (translationEnabled && gameRunning) {
                        pendingGameRestartForNewIndex = true
                        "字体已换好，重启游戏后生效。"
                    } else "字体已保存。"
                }
            }

            val openFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) changeFont("正在导入字体…") { gameFonts.importFont(uri) }
            }

            fun installResultMessage(summary: PatchInstallSummary): String = when {
                summary.indexActivated -> "已启用汉化 v${summary.version}"
                summary.previousIndexPreserved -> "已安装 v${summary.version}。游戏资源还没下完，暂时用旧版汉化。"
                else -> "已安装 v${summary.version}。进游戏下载完资源，再启动一次。"
            }

            fun enableInstalledTranslation() {
                pendingGameRestartForNewIndex = true
                LauncherTasks.updateNote = ""
                geminiImporter.rememberDropInSources(applicationContext)
                preferences.edit().putBoolean(KEY_TRANSLATION_ENABLED, true).apply()
                runOnUiThread { translationEnabled = true }
            }

            fun selectTranslationSource(source: TranslationSource) {
                translationSources = translationSourceStore.loadSources()
                selectedTranslationSource = source
                translationSourceCheckState = TranslationSourceCheckState.Idle
                incrementalPatchState = IncrementalPatchUiState.Idle
                latestIncrementalRelease = null
                LauncherTasks.updateNote = ""
                if (!containerStatus.gameImported || !translationEnabled) {
                    message = "已选择「${source.name}」"
                    return
                }
                if (cachedMeta?.matchesSource(source) == true) {
                    message = "已安装「${source.name}」"
                    return
                }
                runTask("正在安装「${source.name}」…") {
                    val summary = try {
                        translations.installFullPack(source)
                    } catch (error: Exception) {
                        LauncherTasks.updateNote = "没换成「${source.name}」。${error.userMessage()}"
                        throw error
                    }
                    enableInstalledTranslation()
                    when {
                        !summary.indexActivated -> "已安装「${source.name}」，等游戏下载完资源再启动。"
                        containerRuntime.isGameRunning() -> "已安装「${source.name}」，重启游戏后生效。"
                        else -> "已切换到「${source.name}」"
                    }
                }
            }

            fun activateImport(imported: GeminiLangPackImporter.LocalImportResult): String {
                val summary = createInstaller().installLocalPack(imported.extraction)
                enableInstalledTranslation()
                return installResultMessage(summary)
            }

            val openArchiveLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    runTask("正在解压汉化包…") {
                        val imported = geminiImporter.importFromArchiveUri(
                            context = applicationContext,
                            uri = uri,
                            sourceLabel = "本地压缩包"
                        )
                        activateImport(imported)
                    }
                }
            }

            val openFolderLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocumentTree()
            ) { treeUri: Uri? ->
                if (treeUri != null) {
                    runTask("正在安装汉化包…") {
                        val imported = geminiImporter.importFromDirectoryUri(
                            context = applicationContext,
                            treeUri = treeUri,
                            sourceLabel = "本地文件夹"
                        )
                        activateImport(imported)
                    }
                }
            }

            val createDiagnosticDocument = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/zip")
            ) { uri ->
                val archive = pendingDiagnosticArchive
                pendingDiagnosticArchive = null
                if (uri == null || archive == null) {
                    message = "已取消保存"
                    return@rememberLauncherForActivityResult
                }
                busy = true
                busyMessage = "正在保存日志…"
                Thread {
                    val saveResult = runCatching {
                        contentResolver.openOutputStream(uri)?.use { output ->
                            archive.inputStream().use { input -> input.copyTo(output) }
                        } ?: error("无法打开所选保存位置")
                    }
                    archive.delete()
                    runOnUiThread {
                        busy = false
                        message = saveResult.fold(
                            onSuccess = { "日志已保存" },
                            onFailure = { error -> error.userMessage() }
                        )
                    }
                }.start()
            }

            fun scanAndInstallDropIn() {
                runTask("正在查找汉化包…") {
                    val imported = geminiImporter.scanAutoImportSources(applicationContext, reportErrors = true)
                    val installer = createInstaller()
                    if (imported != null) {
                        activateImport(imported)
                    } else if (installer.latestCachedPatchMetadata() != null) {
                        val summary = installer.refreshActiveRedirects()
                        enableInstalledTranslation()
                        installResultMessage(summary)
                    } else {
                        "这个文件夹里没有汉化包。"
                    }
                }
            }

            val dropInAccessLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) {
                hasDropInAccess = hasDropInStorageAccess()
                if (hasDropInAccess) {
                    scanAndInstallDropIn()
                } else {
                    message = "没有文件权限。也可以直接选压缩包安装。"
                }
            }

            fun requestDropInInstall() {
                showPackSelectionDialog = false
                if (hasDropInStorageAccess()) {
                    scanAndInstallDropIn()
                } else {
                    message = openAllFilesAccessSettings { dropInAccessLauncher.launch(it) }
                }
            }

            fun prepareGame(forceSync: Boolean = false) =
                gameInstaller.prepare(forceSync) { stage -> busyMessage = stage }

            fun prepareAndLaunchGame(action: GameAction): String {
                val launcher = GameLauncher(applicationContext, containerRuntime, gameInstaller, geminiImporter, translations)
                launcher.prepare(
                    installer = createInstaller(),
                    restart = action == GameAction.RESTART || (gameRunning && containerStatus.requiresInstalledGameResync),
                    enabled = translationEnabled,
                    autoUpdate = autoCheckTranslationSourceEnabled,
                    source = selectedTranslationSource
                ) { full, patch ->
                    runOnUiThread {
                        if (full != null) translationSourceCheckState = full
                        if (patch != null) {
                            latestIncrementalRelease = patch
                            incrementalPatchState = IncrementalPatchUiState.Available(patch)
                        }
                    }
                }
                if (action == GameAction.INSTALL) {
                    preferences.edit().remove(KEY_SETUP_PENDING).apply()
                    runOnUiThread { setupPending = false }
                    return "安装好了，点「启动游戏」就能玩。"
                }
                suppressPendingIconApplyOnNextStop = true
                try {
                    launcher.start(createInstaller(), translationEnabled)
                } catch (error: Throwable) {
                    suppressPendingIconApplyOnNextStop = false
                    throw error
                }
                return ""
            }

            fun executeGameAction(action: GameAction) {
                val source = selectedTranslationSource
                when (action) {
                    GameAction.INSTALL, GameAction.LAUNCH, GameAction.RESTART -> {
                        if (launcherUpdateState is LauncherUpdateState.Idle && launcherUpdateManager.shouldRunAutoCheck()) {
                            checkLauncherUpdate(silent = true)
                        }
                        if (action == GameAction.INSTALL) {
                            setupPending = true
                            preferences.edit().putBoolean(KEY_SETUP_PENDING, true).apply()
                        }
                        runTask("正在准备游戏…") { prepareAndLaunchGame(action) }
                    }
                    GameAction.SYNC -> runTask("正在同步游戏…") {
                        prepareGame(forceSync = true)
                    }
                    GameAction.FULL -> {
                        acknowledgeTranslationUpdateKeys(pendingTranslationReminderKeys)
                        runTask("正在安装「${source.name}」…") {
                            prepareGame()
                            busyMessage = "正在下载「${source.name}」…"
                            val summary = translations.installFullPack(source)
                            enableInstalledTranslation()
                            runOnUiThread {
                                val currentCheck = translationSourceCheckState
                                if (currentCheck is TranslationSourceCheckState.UpdateAvailable &&
                                    currentCheck.info.sourceId == source.id
                                ) {
                                    translationSourceCheckState = TranslationSourceCheckState.UpToDate(
                                        info = currentCheck.info,
                                        localVersion = currentCheck.info.normalizedVersion
                                    )
                                }
                            }
                            installResultMessage(summary)
                        }
                    }
                    GameAction.INCREMENTAL -> runTask("正在检查补丁…") {
                        prepareGame()
                        val release = translations.fetchPatch(source)
                        runOnUiThread {
                            latestIncrementalRelease = release
                            incrementalPatchState = IncrementalPatchUiState.Available(release)
                        }
                        val installer = createInstaller()
                        if (installer.latestCachedPatchMetadata()?.matchesSource(source) != true) {
                            runOnUiThread { busyMessage = "正在安装「${source.name}」…" }
                            translations.installFullPack(source)
                            enableInstalledTranslation()
                        }
                        val localVersion = installer.latestCachedPatchMetadata()?.version
                        if (!TranslationSourceUpdatePolicy.isRemoteVersionNewer(release.normalizedVersion, localVersion)) {
                            if (!translationEnabled || installer.shouldRecompileForCurrentResources()) {
                                installer.refreshActiveRedirects()
                                enableInstalledTranslation()
                            }
                            return@runTask "当前版本不用装这个补丁。"
                        }
                        runOnUiThread { busyMessage = "正在安装补丁…" }
                        val summary = translations.installPatch(installer, release)
                        enableInstalledTranslation()
                        installResultMessage(summary)
                    }
                }
            }

            var pendingGameAction by rememberSaveable { mutableStateOf<GameAction?>(null) }
            val gameStoreLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) {
                val resume = pendingGameAction
                pendingGameAction = null
                resume?.let(::executeGameAction)
            }

            fun requestGameAction(action: GameAction) {
                if (loading || busy || pendingGameAction != null) return
                try {
                    AndroidInstalledGameImporter.installedVersionCode(packageManager)
                    executeGameAction(action)
                } catch (_: PackageManager.NameNotFoundException) {
                    pendingGameAction = action
                    val url = "https://play.google.com/store/apps/details?id=${LocalContainerRuntime.GAME_PACKAGE}"
                    runCatching {
                        gameStoreLauncher.launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        message = "在 Google Play 装好游戏后，返回继续。"
                    }.onFailure { error ->
                        PersistentDiagnosticLog.warn(TAG, "Cannot open Google Play", error)
                        pendingGameAction = null
                        message = "打不开 Google Play，请先装好正版游戏。"
                    }
                }
            }

            fun runResourceTransfer(uri: Uri, exporting: Boolean) {
                if (busy || loading) return
                val cancellation = AtomicBoolean(false)
                resourceCancellation = cancellation
                runTask(if (exporting) "正在准备导出…" else "正在准备导入…") {
                    LauncherTasks.stopWatching()
                    ResourceManager(applicationContext, containerRuntime, gameInstaller).transfer(uri, exporting, cancellation)
                }
            }

            val createResourceDocument = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/zip")
            ) { uri ->
                if (uri != null) runResourceTransfer(uri, exporting = true)
            }
            val openResourceDocument = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) runResourceTransfer(uri, exporting = false)
            }

            LimbusZhCNTheme {
                LimbusPeScreenRedesign(
                    installationRequired = installationRequired,
                    containerStatus = containerStatus,
                    lastInstall = lastInstall,
                    cachedMeta = cachedMeta,
                    fontState = fontState,
                    onSelectFont = { font ->
                        val download = font.url != null && fontState?.downloaded?.contains(font) != true
                        changeFont(if (download) "正在下载「${font.name}」…" else "正在更换字体…") {
                            gameFonts.select(font)
                        }
                    },
                    onImportFont = { openFont.launch(arrayOf("*/*")) },
                    dropInPath = dropInPath,
                    translationEnabled = translationEnabled,
                    compatibilityReport = compatibilityReport,
                    translationSources = translationSources,
                    selectedTranslationSource = selectedTranslationSource,
                    translationSourceCheckState = translationSourceCheckState,
                    showTranslationUpdateBadge = showTranslationUpdateBadge,
                    autoCheckTranslationSourceEnabled = autoCheckTranslationSourceEnabled,
                    onToggleAutoCheckTranslationSource = { enabled ->
                        autoCheckTranslationSourceEnabled = enabled
                        preferences.edit()
                            .putBoolean(KEY_AUTO_CHECK_TRANSLATION_SOURCE, enabled)
                            .apply()
                        if (enabled) {
                            checkSelectedTranslationSourceUpdate(
                                source = selectedTranslationSource,
                                silent = true
                            )
                            if (selectedTranslationSource.supportsPatches && latestIncrementalRelease == null) {
                                checkMeowphistoIncrementalPatch(silent = true)
                            }
                        }
                    },
                    forceOpenGlEsEnabled = forceOpenGlEsEnabled,
                    onToggleForceOpenGlEs = { enabled ->
                        val updated = runCatching {
                            GraphicsCompatPolicy.setForceOpenGlEsEnabled(applicationContext, enabled)
                        }.getOrElse { error ->
                            Log.w(TAG, "Failed to update force OpenGL ES flag", error)
                            forceOpenGlEsEnabled
                        }
                        forceOpenGlEsEnabled = updated
                        preferences.edit()
                            .putBoolean(KEY_FORCE_OPENGL_ES, updated)
                            .apply()
                        message = if (updated) {
                            "兼容模式已开启，重启游戏后生效。"
                        } else {
                            "兼容模式已关闭，重启游戏后生效。"
                        }
                    },
                    onOpenTranslationTab = {
                        acknowledgeTranslationUpdateKeys(pendingTranslationReminderKeys)
                    },
                    onCheckTranslationSourceUpdateClick = {
                        checkSelectedTranslationSourceUpdate(
                            source = selectedTranslationSource,
                            silent = false
                        )
                    },
                    incrementalPatchState = incrementalPatchState,
                    busy = busy,
                    busyMessage = busyMessage,
                    gameRunning = gameRunning,
                    restartForTranslation = pendingGameRestartForNewIndex,
                    loading = loading,
                    storageGiB = storageGiB,
                    message = message,
                    onMessageShown = { message = "" },
                    hasDropInAccess = hasDropInAccess,
                    onCancelTask = resourceCancellation?.let { flag ->
                        { flag.set(true); busyMessage = "正在取消…" }
                    },
                    onToggleTranslationEnabled = { enabled ->
                        translationEnabled = enabled
                        preferences.edit().putBoolean(KEY_TRANSLATION_ENABLED, enabled).apply()
                        runTask(if (enabled) "正在开启汉化…" else "正在关闭汉化…") {
                            val installer = createInstaller()
                            pendingGameRestartForNewIndex = true
                            if (!enabled) {
                                LauncherTasks.stopWatching()
                                installer.deactivateIndexOnly()
                                "汉化已关闭，已安装的汉化包会保留。"
                            } else {
                                val pack = installer.latestCachedPatchMetadata()
                                if (pack != null && (pack.onlineSourceUrl == null || pack.matchesSource(selectedTranslationSource))) {
                                    val summary = installer.refreshActiveRedirects()
                                    installResultMessage(summary)
                                } else {
                                    installResultMessage(translations.installFullPack(selectedTranslationSource))
                                }
                            }
                        }
                    },
                    onManagePacksClick = {
                        showPackSelectionDialog = true
                        Thread {
                            val installer = runCatching { createInstaller() }.getOrNull()
                            val access = hasDropInStorageAccess()
                            val patches = runCatching { installer?.listInstalledPatches() }.getOrNull().orEmpty()
                            val candidates = runCatching { geminiImporter.listDropInCandidates(applicationContext) }.getOrNull().orEmpty()
                            runOnUiThread {
                                hasDropInAccess = access
                                installedPatches = patches
                                dropInCandidates = candidates
                            }
                        }.start()
                    },
                    onImportArchiveClick = {
                        openArchiveLauncher.launch(
                            arrayOf(
                                "application/zip",
                                "application/x-zip-compressed",
                                "application/x-7z-compressed",
                                "application/octet-stream",
                                "*/*"
                            )
                        )
                    },
                    onImportFolderClick = {
                        openFolderLauncher.launch(null)
                    },
                    onScanDropInAndRefreshClick = ::requestDropInInstall,
                    onLaunchGameClick = {
                        if (loading || busy) return@LimbusPeScreenRedesign
                        if (installationRequired) {
                            requestGameAction(GameAction.INSTALL)
                        } else if (gameRunning && !pendingGameRestartForNewIndex && !containerStatus.requiresInstalledGameResync) {
                            suppressPendingIconApplyOnNextStop = true
                            Thread {
                                val resumed = runCatching {
                                    containerRuntime.resumeGameTask()
                                }.getOrDefault(false)
                                if (!resumed) {
                                    suppressPendingIconApplyOnNextStop = false
                                }
                                runOnUiThread {
                                    gameRunning = resumed
                                    if (resumed) {
                                        message = ""
                                    } else {
                                        requestGameAction(GameAction.LAUNCH)
                                    }
                                }
                            }.start()
                        } else {
                            requestGameAction(GameAction.LAUNCH)
                        }
                    },
                    onRestartGameClick = { requestGameAction(GameAction.RESTART) },
                    onRequestBatteryOptimization = {
                        runCatching {
                            startActivity(deviceCompatibility.batteryOptimizationRequestIntent())
                            PersistentDiagnosticLog.info(
                                TAG,
                                "Opened battery optimization exemption request"
                            )
                            message = "请允许「边狱公司」在后台运行。"
                        }.onFailure { error ->
                            PersistentDiagnosticLog.error(
                                TAG,
                                "Unable to open battery optimization request",
                                error
                            )
                            message = error.userMessage()
                        }
                    },
                    onOpenCompatibilitySettings = {
                        runCatching {
                            startActivity(deviceCompatibility.settingsIntent())
                            PersistentDiagnosticLog.info(TAG, "Opened device compatibility settings")
                            message = "请允许「边狱公司」自启动。"
                        }.onFailure { error ->
                            PersistentDiagnosticLog.error(TAG, "Unable to open compatibility settings", error)
                            message = error.userMessage()
                        }
                    },
                    onSyncInstalledGame = { requestGameAction(GameAction.SYNC) },
                    onSelectTranslationSource = { sourceId ->
                        runCatching {
                            selectTranslationSource(translationSourceStore.selectSource(sourceId))
                        }.onFailure { error ->
                            message = error.userMessage()
                        }
                    },
                    onAddTranslationSource = { name, url ->
                        runCatching {
                            selectTranslationSource(translationSourceStore.addCustomSource(name, url))
                            null
                        }.getOrElse { error ->
                            error.userMessage()
                        }
                    },
                    onUpdateTranslationSource = { id, name, url ->
                        runCatching {
                            val updated = translationSourceStore.updateCustomSource(id, name, url)
                            if (selectedTranslationSource.id == id) {
                                selectTranslationSource(updated)
                            } else {
                                translationSources = translationSourceStore.loadSources()
                                message = "已保存「${updated.name}」"
                            }
                            null
                        }.getOrElse { error ->
                            error.userMessage()
                        }
                    },
                    onDeleteTranslationSource = { sourceId ->
                        runCatching {
                            val fallback = translationSourceStore.deleteCustomSource(sourceId)
                            if (selectedTranslationSource.id == sourceId) {
                                selectTranslationSource(fallback)
                            } else {
                                translationSources = translationSourceStore.loadSources()
                                message = "已删除来源"
                            }
                        }.onFailure { error ->
                            message = error.userMessage()
                        }
                    },
                    onPullFromGithubClick = { requestGameAction(GameAction.FULL) },
                    onCheckIncrementalPatchClick = {
                        checkMeowphistoIncrementalPatch(silent = false)
                    },
                    onApplyIncrementalPatchClick = { requestGameAction(GameAction.INCREMENTAL) },
                    screenOrientationMode = screenOrientationMode,
                    onScreenOrientationModeChange = { mode ->
                        screenOrientationMode = mode
                        LimbusOrientationManager.setOrientationMode(this@MainActivity, mode)
                    },
                    selectedAppIcon = selectedAppIcon,
                    onSelectAppIcon = { preset ->
                        Thread {
                            val result = runCatching {
                                if (containerRuntime.isGameRunning()) {
                                    selectedAppIcon to "先退出游戏，再换图标。"
                                } else {
                                    val outcome = AppIconManager.queuePreset(applicationContext, preset)
                                    val displayPreset = AppIconManager.selectedPreset(applicationContext)
                                    val hint = when (outcome) {
                                        IconSelectionOutcome.QUEUED ->
                                            "回到桌面后会换成「${displayPreset.displayName}」。"
                                        IconSelectionOutcome.REVERTED_PENDING ->
                                            "已取消更换图标"
                                        IconSelectionOutcome.ALREADY_ACTIVE ->
                                            "正在用这个图标"
                                    }
                                    displayPreset to hint
                                }
                            }.getOrElse { error ->
                                PersistentDiagnosticLog.error(TAG, "Failed to switch app icon", error)
                                selectedAppIcon to error.userMessage()
                            }
                            runOnUiThread {
                                selectedAppIcon = result.first
                                AppIconManager.applyTaskDescription(this@MainActivity, result.first)
                                message = result.second
                            }
                        }.start()
                    },
                    onExportResources = {
                        val stamp = java.time.LocalDateTime.now()
                            .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                        createResourceDocument.launch("LimbusResources-$stamp.zip")
                    },
                    onImportResources = {
                        openResourceDocument.launch(
                            arrayOf(
                                "application/zip",
                                "application/x-zip-compressed",
                                "application/octet-stream"
                            )
                        )
                    },
                    onExportDebugLogs = {
                        busy = true
                        busyMessage = "正在整理日志…"
                        message = busyMessage
                        Thread {
                            val result = runCatching {
                                DebugLogExporter(applicationContext).export(
                                    containerStatus = readContainerStatus(),
                                    activeTranslation = lastInstall
                                )
                            }
                            runOnUiThread {
                                busy = false
                                result.fold(
                                    onSuccess = { archive ->
                                        pendingDiagnosticArchive = archive
                                        message = "请选择保存位置。"
                                        createDiagnosticDocument.launch(archive.name)
                                    },
                                    onFailure = { error ->
                                        message = error.userMessage()
                                    }
                                )
                            }
                        }.start()
                    },
                    launcherUpdateState = launcherUpdateState,
                    showUpdateBadge = showUpdateBadge,
                    onOpenSettingsClick = {
                        latestAvailableRelease?.let { rel ->
                            launcherUpdateManager.acknowledgeUpdate(rel.updateKey)
                            acknowledgedUpdateKey = rel.updateKey
                        }
                    },
                    onCheckLauncherUpdateClick = {
                        checkLauncherUpdate(silent = false)
                    },
                    onDownloadLauncherUpdateClick = { downloadLauncherUpdate(it, installNow = true) },
                    onCancelLauncherUpdateDownloadClick = {
                        updateDownloadCancel?.set(true)
                    },
                    onInstallLauncherUpdateClick = { apkFile ->
                        launchApkInstall(apkFile)
                    },
                    onDismissLauncherUpdateClick = { release ->
                        launcherUpdateManager.acknowledgeUpdate(release.updateKey)
                        acknowledgedUpdateKey = release.updateKey
                        launcherUpdateState = LauncherUpdateState.UpToDate(
                            "暂不更新到 ${release.displayLabel}"
                        )
                    }
                )

                if (showPackSelectionDialog) {
                    PackPicker(
                        installed = installedPatches,
                        candidates = dropInCandidates,
                        hasAccess = hasDropInAccess,
                        onRequestAccess = ::requestDropInInstall,
                        onDismiss = { showPackSelectionDialog = false },
                        onDeletePack = { packToDelete = it },
                        onDeleteFile = { candidateToDelete = it },
                        onSelectPack = { patch ->
                            showPackSelectionDialog = false
                            runTask("正在切换汉化包…") {
                                val summary = createInstaller().activatePatchByVersion(patch.version)
                                enableInstalledTranslation()
                                installResultMessage(summary)
                            }
                        },
                        onSelectFile = { candidate ->
                            showPackSelectionDialog = false
                            runTask("正在安装汉化包…") {
                                val imported = if (candidate.isArchive) {
                                    geminiImporter.importFromArchiveFile(
                                        candidate.file, candidate.name, "本地文件（${candidate.name}）"
                                    )
                                } else {
                                    geminiImporter.importFromLocalDirectory(
                                        candidate.file.toPath(), "本地文件夹（${candidate.name}）", nameHint = candidate.name
                                    )
                                }
                                activateImport(imported)
                            }
                        }
                    )
                }

                val targetPack = packToDelete
                if (targetPack != null) {
                    AlertDialog(
                        onDismissRequest = { packToDelete = null },
                        title = {
                            Text(
                                text = "删除汉化包 v${targetPack.version}？",
                                fontWeight = FontWeight.Bold,
                                color = if (targetPack.isActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                        },
                        text = {
                            Text(
                                text = if (targetPack.isActive) {
                                    "正在用这个版本。删除后会关掉汉化，下次启动时生效。"
                                } else {
                                    "只删除已安装的汉化包，保留原文件。"
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    val toDel = targetPack
                                    packToDelete = null
                                    showPackSelectionDialog = false
                                    runTask("正在删除汉化包…") {
                                        check(createInstaller().deleteInstalledPatch(toDel.version)) { "没能删掉汉化包，请重试。" }
                                        if (toDel.isActive) {
                                            LauncherTasks.stopWatching()
                                            pendingGameRestartForNewIndex = true
                                            preferences.edit().putBoolean(KEY_TRANSLATION_ENABLED, false).apply()
                                            runOnUiThread { translationEnabled = false }
                                            "已删除汉化包，汉化已关闭"
                                        } else {
                                            "已删除汉化包 v${toDel.version}"
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                shape = CutCornerShape(topEnd = 6.dp, bottomStart = 6.dp)
                            ) {
                                Text("删除", fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { packToDelete = null }) {
                                Text("取消")
                            }
                        }
                    )
                }

                val targetCandidate = candidateToDelete
                if (targetCandidate != null) {
                    AlertDialog(
                        onDismissRequest = { candidateToDelete = null },
                        title = {
                            Text(
                                text = "删除手机上的原文件？",
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Text(
                                text = if (targetCandidate.isArchive) {
                                    "「${targetCandidate.name}」会被永久删除。"
                                } else {
                                    "「${targetCandidate.name}」文件夹和里面的所有文件都会被永久删除。"
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    val toDel = targetCandidate
                                    candidateToDelete = null
                                    showPackSelectionDialog = false
                                    runTask("正在删除…") {
                                        check(geminiImporter.deleteDropInCandidate(toDel)) { "没能删掉原文件，请检查文件权限。" }
                                        "已删除 ${toDel.name}"
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                shape = CutCornerShape(topEnd = 6.dp, bottomStart = 6.dp)
                            ) {
                                Text("删除", fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { candidateToDelete = null }) {
                                Text("取消")
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Log.i(TAG, "MainActivity.onNewIntent pid=${Process.myPid()} taskId=$taskId intent=${intent.describeForLog()} stack=${shortStack()}")
        launchContainerGameFromDebugIntent(intent)
    }

    override fun startActivity(intent: Intent?, options: Bundle?) {
        suppressPendingIconApplyOnNextStop = true
        super.startActivity(intent, options)
    }

    @Suppress("DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        suppressPendingIconApplyOnNextStop = true
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onResume() {
        super.onResume()
        suppressPendingIconApplyOnNextStop = false
        onResumeGameStateRefresh?.invoke()
    }

    override fun onStop() {
        super.onStop()
        if (suppressPendingIconApplyOnNextStop || isChangingConfigurations) {
            return
        }
        val appContext = applicationContext
        if (AppIconManager.pendingPreset(appContext) == null) {
            return
        }
        Thread {
            runCatching {
                if (!containerRuntime.isGameRunning()) {
                    val applied = AppIconManager.applyPendingPresetIfNeeded(appContext)
                    if (applied != null) {
                        LimbusZhCNApplication.refreshForegroundNotificationIfActive(appContext, applied)
                    }
                }
            }.onFailure { error ->
                PersistentDiagnosticLog.warn(
                    TAG,
                    "Unable to apply queued app icon in onStop",
                    error
                )
            }
        }.start()
    }

    override fun onDestroy() {
        Log.i(TAG, "MainActivity.onDestroy pid=${Process.myPid()} taskId=$taskId finishing=$isFinishing")
        onResumeGameStateRefresh = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_LAUNCH_CONTAINER_GAME = "launch_container_game"
        private const val EXTRA_RESTART_CONTAINER_GAME = "restart_container_game"
        private const val EXTRA_SYNC_INSTALLED_GAME = "sync_installed_game"
        private const val EXTRA_EXPORT_LOCALIZE_SNAPSHOT = "export_localize_snapshot"
        private const val EXTRA_REFRESH_TRANSLATION_REDIRECTS = "refresh_translation_redirects"
        private const val EXTRA_AUDIT_TRANSLATION_INDEX = "audit_translation_index"
        private const val EXTRA_ENABLE_TRANSLATION_REDIRECTS = "enable_translation_redirects"
        private const val EXTRA_MICROG_APK_PATHS = "microg_apk_paths"
        private const val EXTRA_MICROG_APK_URLS = "microg_apk_urls"
        private const val KEY_GITHUB_RELEASE_URL = "github_release_url"
        private const val KEY_TRANSLATION_ENABLED = "translation_enabled"
        private const val KEY_SETUP_PENDING = "setup_pending"
        private const val KEY_AUTO_CHECK_TRANSLATION_SOURCE = "auto_install_translation_updates"
        private const val KEY_FORCE_OPENGL_ES = "force_opengl_es_compat"
        private const val KEY_ACK_TRANSLATION_UPDATE_KEYS = "ack_translation_source_update_keys"
        private const val KEY_NOTIFICATION_PERMISSION_REQUESTED = "notification_permission_requested"
        private const val LEGACY_KEY_RELAY_BASE_URL = "relay_base_url"
        private const val LEGACY_KEY_TOKEN = "token"
        private const val LEGACY_KEY_TRANSLATION_CHANNEL = "translation_channel"
        private const val DEFAULT_GITHUB_RELEASE_URL = "https://github.com/LocalizeLimbusCompany/LocalizeLimbusCompany/releases"
        private const val TAG = "LimbusZhCN"
    }

    private fun launchContainerGameFromDebugIntent(intent: Intent?) {
        if (BuildConfig.BUILD_TYPE != "debug" || intent == null || !intent.hasDebugContainerAction()) {
            return
        }
        Thread {
            runCatching {
                configureMicrogFromDebugIntent(intent)
                if (intent.getBooleanExtra(EXTRA_SYNC_INSTALLED_GAME, false)) {
                    gameInstaller.prepare(forceSync = true)
                }
                if (intent.getBooleanExtra(EXTRA_EXPORT_LOCALIZE_SNAPSHOT, false)) {
                    val storage = containerRuntime.storage()
                    require(storage is com.example.limbuszhcn.container.ContainerWorkspaceStorage) {
                        "Localize snapshot export requires container workspace storage"
                    }
                    LocalizeSnapshotExporter(applicationContext, storage).exportSnapshot()
                }
                if (intent.getBooleanExtra(EXTRA_REFRESH_TRANSLATION_REDIRECTS, false) ||
                    intent.getBooleanExtra(EXTRA_AUDIT_TRANSLATION_INDEX, false)) {
                    val auditDirectory = if (intent.getBooleanExtra(EXTRA_AUDIT_TRANSLATION_INDEX, false)) {
                        File(requireNotNull(getExternalFilesDir(null)), "diagnostics/translation-coverage").toPath()
                    } else null
                    createInstaller().refreshActiveRedirects(auditDirectory)
                }
                if (intent.getBooleanExtra(EXTRA_RESTART_CONTAINER_GAME, false)) {
                    containerRuntime.stopGameForResourceTransfer()
                    containerRuntime.launchGame()
                } else if (intent.getBooleanExtra(EXTRA_LAUNCH_CONTAINER_GAME, false)) {
                    containerRuntime.launchGame()
                }
                if (intent.getBooleanExtra(EXTRA_ENABLE_TRANSLATION_REDIRECTS, false)) {
                    require(!intent.getBooleanExtra(EXTRA_LAUNCH_CONTAINER_GAME, false)) {
                        "Enable translation redirects only after the running game finishes resource validation"
                    }
                    TranslationRedirectGate(applicationContext).openForRunningGame()
                }
            }.onSuccess {
                recordDebugIntentResult("SUCCESS")
            }.onFailure { error ->
                recordDebugIntentResult("FAILURE", error)
                Log.e(TAG, "Debug intent launch failed", error)
            }
        }.start()
    }

    private fun requestNotificationPermissionOnce(preferences: android.content.SharedPreferences) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED ||
            preferences.getBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, false)
        ) {
            return
        }
        preferences.edit().putBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, true).apply()
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun recordDebugIntentResult(status: String, error: Throwable? = null) {
        runCatching {
            File(filesDir, "debug-intent-result.txt").writeText(
                buildString {
                    appendLine("status=$status")
                    appendLine("time=${System.currentTimeMillis()}")
                    if (error != null) {
                        appendLine("type=${error.javaClass.name}")
                        appendLine("message=${error.message.orEmpty()}")
                        append(error.stackTraceToString())
                    }
                }
            )
        }
    }

    private fun configureMicrogFromDebugIntent(intent: Intent) {
        val rawUrls = intent.getStringExtra(EXTRA_MICROG_APK_URLS)
        if (rawUrls != null) {
            val urls = rawUrls.split('|').map(String::trim).filter(String::isNotEmpty)
            MicrogContainerConfig(applicationContext).configureFromUrls(urls)
            return
        }
        val rawPaths = intent.getStringExtra(EXTRA_MICROG_APK_PATHS) ?: return
        val sourceApks = rawPaths
            .split(File.pathSeparatorChar)
            .map(String::trim)
            .filter(String::isNotEmpty)
            .map(::File)
        MicrogContainerConfig(applicationContext).configure(sourceApks)
    }
}

private fun Intent.hasDebugContainerAction(): Boolean =
    getBooleanExtra("launch_container_game", false) ||
        getBooleanExtra("restart_container_game", false) ||
        getBooleanExtra("audit_translation_index", false) ||
        getBooleanExtra("sync_installed_game", false) ||
        getBooleanExtra("export_localize_snapshot", false) ||
        getBooleanExtra("refresh_translation_redirects", false) ||
        getBooleanExtra("enable_translation_redirects", false)

private fun Intent?.describeForLog(): String =
    if (this == null) {
        "null"
    } else {
        "action=$action component=$component package=$`package` flags=0x${flags.toString(16)} data=$data type=$type"
    }

private fun shortStack(): String =
    Throwable().stackTrace
        .drop(1)
        .take(6)
        .joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }

private fun android.content.SharedPreferences.nonBlankString(key: String, defaultValue: String): String =
    getString(key, null)?.takeIf { it.isNotBlank() } ?: defaultValue

private fun Throwable.userMessage(): String {
    val causes = generateSequence(this) { it.cause }.toList()
    val detail = message.orEmpty()
    return when {
        causes.any { it is java.net.SocketTimeoutException } -> "连接超时，稍后再试。"
        causes.any { it is java.net.UnknownHostException || it is java.net.ConnectException } ->
            "连不上服务器，检查网络后再试。"
        causes.any { it is java.util.concurrent.CancellationException } -> "已取消"
        causes.any { it.message?.contains("ENOSPC") == true } -> "手机空间不够，腾点空间再试。"
        this is TranslationHttpException -> when {
            "404" in detail -> "找不到下载文件，请检查来源地址。"
            "429" in detail -> "请求太多了，过一会儿再试。"
            else -> "GitHub 请求失败，稍后再试。"
        }
        this is TranslationProtocolException -> "这个来源没有可用的汉化包，换个来源试试。"
        this is DownloadValidationException -> "下载的文件有问题，请重新下载。"
        this is ArchiveValidationException -> "没找到可用的汉化文件，请检查选的包或文件夹。"
        this is java.util.zip.ZipException -> "压缩包打不开，请检查文件是否完整。"
        this is java.io.FileNotFoundException -> "找不到文件，请重新选择。"
        this is SecurityException -> "没有权限，请检查系统设置。"
        this is com.example.limbuszhcn.container.ContainerRuntimeUnavailableException ->
            "游戏没能启动。请到「工具」里重新同步游戏。"
        detail.contains("重定向") || detail.contains("白名单") -> "下载地址有问题，已停止下载。"
        detail.contains("安装包版本号") -> "下载的版本并不比当前版本新。"
        detail.contains("SHA-256") -> "文件校验没通过，请重新下载。"
        detail.contains("签名证书") || detail.contains("包名不匹配") -> "安装包和当前版本不匹配，已停止安装。"
        detail.contains("迁移包") -> "这份备份无法导入，请重新导出游戏资源。"
        detail.any { it in '一'..'龥' } -> detail.lineSequence().first().take(100)
        else -> "操作失败，请重试。还是不行的话，去「工具」导出日志。"
    }
}

private fun ContainerStatus.withInstalledVersion(installedVersionCode: Long?): ContainerStatus {
    if (!gameImported || installedVersionCode == null || importedVersionCode == null) {
        return this
    }
    if (installedVersionCode == importedVersionCode) {
        return copy(message = "$message，已匹配宿主机正版 v$installedVersionCode")
    }
    return copy(
        requiresInstalledGameResync = true,
        message = "宿主机 Google Play 已更新至 v$installedVersionCode（容器记录 v$importedVersionCode），点击启动将自动无损同步"
    )
}

@Preview(showBackground = true)
@Composable
private fun LimbusPeScreenPreview() {
    LimbusZhCNTheme {
        LimbusPeScreenRedesign(
            containerStatus = ContainerStatus(
                available = true,
                gameImported = true,
                message = "已无损同步正版游戏",
                importedSplits = 4,
                importedVersionCode = 126
            ),
            lastInstall = PatchInstallSummary(
                version = "2026101501",
                writtenFiles = 2366,
                indexActivated = true,
                candidateSourceFiles = 2366,
                availableSourceFiles = 2366,
                sourceRecordCount = 190423
            ),
            cachedMeta = CachedPatchMetadata(
                version = "2026101501",
                jsonFileCount = 2366,
                notice = "2026-10-15 增量汉化更新: 已完成西西弗之镜(MD8)与高定红派辛克莱全部文本本地化。"
            ),
            dropInPath = "/storage/emulated/0/Android/data/io.limbuspe.box/files/DropIn_Lang_Pack",
            translationEnabled = true,
            compatibilityReport = DeviceCompatibilityReport(
                deviceLabel = "vivo / OriginOS",
                androidLabel = "Android 15（API 35）",
                sdkInt = 35,
                abiLabel = "arm64-v8a",
                hasRequiredAbi = true,
                pageSizeBytes = 16 * 1024L,
                is64BitProcess = true,
                isLowRamDevice = false,
                isIgnoringBatteryOptimizations = true,
                warnings = emptyList()
            ),
            busy = false,
            busyMessage = "",
            gameRunning = false,
            restartForTranslation = false,
            message = "沙箱环境与汉化索引已就绪",
            onCancelTask = null,
            onToggleTranslationEnabled = {},
            onManagePacksClick = {},
            onImportArchiveClick = {},
            onImportFolderClick = {},
            onScanDropInAndRefreshClick = {},
            onLaunchGameClick = {},
            onRestartGameClick = {},
            onRequestBatteryOptimization = {},
            onOpenCompatibilitySettings = {},
            onSyncInstalledGame = {},
            onPullFromGithubClick = {},
            onExportResources = {},
            onImportResources = {},
            onExportDebugLogs = {}
        )
    }
}
