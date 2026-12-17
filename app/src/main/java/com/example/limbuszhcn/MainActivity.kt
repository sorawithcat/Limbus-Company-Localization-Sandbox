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
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.limbuszhcn.container.AndroidContainerRuntimeFactory
import com.example.limbuszhcn.container.AndroidInstalledGameImporter
import com.example.limbuszhcn.container.CachedPatchMetadata
import com.example.limbuszhcn.container.ContainerPatchInstaller
import com.example.limbuszhcn.container.ContainerStatus
import com.example.limbuszhcn.container.GameImportRequest
import com.example.limbuszhcn.container.GraphicsCompatPolicy
import com.example.limbuszhcn.container.LocalContainerRuntime
import com.example.limbuszhcn.container.LocalizeSnapshotExporter
import com.example.limbuszhcn.container.MicrogContainerConfig
import com.example.limbuszhcn.container.TranslationRedirectGate
import com.example.limbuszhcn.gamefs.GameResourceTransfer
import com.example.limbuszhcn.gamefs.PatchInstallSummary
import com.example.limbuszhcn.ui.theme.LimbusZhCNTheme
import com.example.limbuszhcn.update.ArchiveValidationException
import com.example.limbuszhcn.update.DownloadValidationException
import com.example.limbuszhcn.update.TranslationHttpException
import com.example.limbuszhcn.update.TranslationProtocolException
import com.example.limbuszhcn.update.GeminiLangPackImporter
import com.example.limbuszhcn.update.GitHubPackAssetMode
import com.example.limbuszhcn.update.GitHubPackReleaseInfo
import com.example.limbuszhcn.update.GitHubTranslationReleaseClient
import com.example.limbuszhcn.update.IncrementalPatchUiState
import com.example.limbuszhcn.update.InstallGitHubReleaseRequest
import com.example.limbuszhcn.update.TranslationUpdateManager
import com.example.limbuszhcn.update.LauncherSelfUpdateManager
import com.example.limbuszhcn.update.LauncherSelfUpdatePolicy
import com.example.limbuszhcn.update.LauncherUpdateRelease
import com.example.limbuszhcn.update.LauncherUpdateState
import com.example.limbuszhcn.update.MultiSourceGitHubClient
import com.example.limbuszhcn.update.TranslationSource
import com.example.limbuszhcn.update.TranslationSourceCheckState
import com.example.limbuszhcn.update.TranslationSourceKind
import com.example.limbuszhcn.update.TranslationSourceLatestInfo
import com.example.limbuszhcn.update.TranslationSourceStore
import com.example.limbuszhcn.update.TranslationSourceUpdatePolicy
import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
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
    private val deviceCompatibility by lazy { DeviceCompatibility(applicationContext) }
    private val translationCacheRoot by lazy { filesDir.toPath().resolve("translation-cache") }
    private val geminiImporter: GeminiLangPackImporter by lazy {
        GeminiLangPackImporter(translationCacheRoot) {
            installFullPack(translationSourceStore.selectedSource())
            requireNotNull(createInstaller().resolveActivePatchDirectory()) { "完整汉化包没装好，请重试。" }
        }
    }
    private val launcherUpdateManager by lazy {
        LauncherSelfUpdateManager(
            applicationContext,
            getSharedPreferences("limbus_settings", MODE_PRIVATE)
        )
    }
    private val translationSourceStore by lazy {
        TranslationSourceStore(getSharedPreferences("limbus_settings", MODE_PRIVATE))
    }
    private val multiSourceGitHubClient by lazy { MultiSourceGitHubClient() }

    @Volatile
    private var pendingGameRestartForNewIndex: Boolean = false

    @Volatile
    private var suppressPendingIconApplyOnNextStop: Boolean = false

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
            storage = containerRuntime.storage()
        )

    private data class FullPack(
        val info: TranslationSourceLatestInfo,
        val install: () -> PatchInstallSummary
    )

    private fun fetchFullPack(source: TranslationSource): FullPack {
        if (source.kind == TranslationSourceKind.ZERO_ASSOCIATION) {
            val release = GitHubTranslationReleaseClient(source.releaseUrl).fetchRelease()
            val version = release.version.toString()
            val info = TranslationSourceLatestInfo(
                source.id, source.name, version, version, release.assetUrl.substringAfterLast('/')
            )
            return FullPack(info) {
                val extraction = TranslationUpdateManager().installFromGitHub(
                    InstallGitHubReleaseRequest(
                        source.releaseUrl, translationCacheRoot.resolve("downloads"), translationCacheRoot.resolve("patch-cache")
                    ), release
                )
                createInstaller().installOnlineUpdate(extraction, requireNotNull(extraction.archive), source.releaseUrl)
            }
        }
        val release = multiSourceGitHubClient.fetchLatestPackRelease(source.releaseUrl, GitHubPackAssetMode.FULL)
        val info = TranslationSourceLatestInfo(
            source.id, source.name, release.tagName, release.normalizedVersion, release.assetName, release.publishedAt
        )
        return FullPack(info) {
            val archive = multiSourceGitHubClient.downloadAsset(
                release, translationCacheRoot.resolve("downloads")
            ).file
            val imported = geminiImporter.importFromArchiveFile(
                archiveFile = archive.toFile(),
                originalNameHint = release.assetName,
                sourceLabel = "${source.name} 全量包",
                allowIncrementalAutoMerge = false,
                fallbackVersion = release.normalizedVersion
            )
            createInstaller().installOnlineUpdate(imported.extraction, archive, source.releaseUrl)
        }
    }

    private fun installFullPack(source: TranslationSource): PatchInstallSummary = fetchFullPack(source).install()

    private fun fetchPatch() = multiSourceGitHubClient.fetchLatestPackRelease(
        TranslationSourceStore.MEOWPHISTO_RELEASES_URL, GitHubPackAssetMode.INCREMENTAL_PATCH
    )

    private fun installPatch(installer: ContainerPatchInstaller, release: GitHubPackReleaseInfo): PatchInstallSummary {
        val base = requireNotNull(installer.resolveActivePatchDirectory()) { "完整汉化包没装好，请重试。" }
        val archive = multiSourceGitHubClient.downloadAsset(release, translationCacheRoot.resolve("downloads")).file
        val merged = geminiImporter.applyIncrementalPatchArchive(
            archiveFile = archive.toFile(),
            basePatchDir = base,
            originalNameHint = release.assetName,
            fallbackVersion = release.normalizedVersion,
            sourceLabel = "MEOWPHISTO 增量补丁 (${release.tagName})"
        )
        return installer.installOnlineUpdate(merged.extraction, archive)
    }

    // 只在后台查询版本。超时后即使网络恢复，也不会在游戏运行时改写汉化文件。
    private fun <T> checkInBackground(fetch: () -> T): FutureTask<T> =
        FutureTask<T> { fetch() }.also { Thread(it).start() }

    private fun <T> FutureTask<T>.awaitRelease(deadline: Long): T? = try {
        get((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
    } catch (error: Exception) {
        cancel(true)
        PersistentDiagnosticLog.warn(TAG, "Translation update check failed", error.cause ?: error)
        null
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

        val dropInDir = runCatching {
            geminiImporter.ensureDropInDirectory(applicationContext)
        }.onFailure { error ->
            PersistentDiagnosticLog.warn(TAG, "ensureDropInDirectory failed", error)
        }.getOrElse { filesDir.resolve("DropIn_Lang_Pack").apply { mkdirs() } }
        val preferences = getSharedPreferences("limbus_settings", MODE_PRIVATE)
        preferences.edit()
            .remove(LEGACY_KEY_RELAY_BASE_URL)
            .remove(LEGACY_KEY_TOKEN)
            .remove(LEGACY_KEY_TRANSLATION_CHANNEL)
            .apply()
        requestNotificationPermissionOnce(preferences)
        runCatching { AppIconManager.reconcileAliasStates(applicationContext) }
        val initialAppIcon = runCatching {
            AppIconManager.selectedPreset(applicationContext)
        }.getOrDefault(AppIconPreset.defaultPreset)
        AppIconManager.applyTaskDescription(this, initialAppIcon)
        LimbusZhCNApplication.clearLegacyNotificationShortcuts(applicationContext)

        setContent {
            var containerStatus by remember { mutableStateOf(readContainerStatus()) }
            var lastInstall by remember {
                mutableStateOf(runCatching { createInstaller().activeInstallSummary() }.getOrNull())
            }
            var cachedMeta by remember {
                mutableStateOf(runCatching { createInstaller().latestCachedPatchMetadata() }.getOrNull())
            }
            var fontStatus by remember {
                mutableStateOf(runCatching { geminiImporter.describeActiveFont() }.getOrDefault("未检测"))
            }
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
                val saved = preferences.getBoolean(
                    KEY_FORCE_OPENGL_ES,
                    GraphicsCompatPolicy.isForceOpenGlEsEnabled(applicationContext)
                )
                runCatching { GraphicsCompatPolicy.setForceOpenGlEsEnabled(applicationContext, saved) }
                mutableStateOf(saved)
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
            var busy by remember { mutableStateOf(false) }
            var busyMessage by remember { mutableStateOf("正在准备…") }
            var gameRunning by remember {
                mutableStateOf(runCatching { containerRuntime.isGameRunning() }.getOrDefault(false))
            }
            var resourceCancellation by remember { mutableStateOf<AtomicBoolean?>(null) }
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
            var launcherUpdateState by remember {
                mutableStateOf<LauncherUpdateState>(LauncherUpdateState.Idle)
            }
            var latestAvailableRelease by remember {
                mutableStateOf<LauncherUpdateRelease?>(null)
            }
            var acknowledgedUpdateKey by remember {
                mutableStateOf(launcherUpdateManager.acknowledgedUpdateKey())
            }
            var updateDownloadCancel by remember {
                mutableStateOf<AtomicBoolean?>(null)
            }
            var pendingInstallApkFile by rememberSaveable {
                mutableStateOf<File?>(null)
            }
            var message by remember {
                mutableStateOf("")
            }

            val showUpdateBadge = LauncherSelfUpdatePolicy.shouldShowReminderDot(
                release = latestAvailableRelease,
                currentVersionName = BuildConfig.VERSION_NAME,
                currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
                acknowledgedUpdateKey = acknowledgedUpdateKey
            )
            val currentLocalTranslationVersion = cachedMeta?.version ?: lastInstall?.version
            val hasBaseTranslationPack = cachedMeta != null
            var setupPending by remember { mutableStateOf(preferences.getBoolean(KEY_SETUP_PENDING, false)) }
            val installationRequired = setupPending || !containerStatus.gameImported || (translationEnabled && !hasBaseTranslationPack)
            val pendingTranslationReminderKeys = TranslationSourceUpdatePolicy.pendingReminderKeys(
                autoCheckEnabled = autoCheckTranslationSourceEnabled,
                fullCheckState = translationSourceCheckState,
                selectedSourceId = selectedTranslationSource.id,
                incrementalRelease = latestIncrementalRelease,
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

            fun offerLauncherUpdate() {
                val ready = launcherUpdateState as? LauncherUpdateState.ReadyToInstall ?: return
                if (busy || gameRunning || pendingInstallApkFile != null || !hasWindowFocus() ||
                    !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
                    acknowledgedUpdateKey == ready.release.updateKey
                ) return
                acknowledgedUpdateKey = ready.release.updateKey
                launcherUpdateManager.acknowledgeUpdate(ready.release.updateKey)
                launchApkInstall(ready.apkFile)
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
                                    if (installNow) launchApkInstall(apkFile) else offerLauncherUpdate()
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
                if (incrementalPatchState is IncrementalPatchUiState.Checking) {
                    return
                }
                if (!silent || latestIncrementalRelease == null) {
                    incrementalPatchState = IncrementalPatchUiState.Checking
                }
                Thread {
                    val result = runCatching {
                        multiSourceGitHubClient.fetchLatestPackRelease(
                            releaseUrl = TranslationSourceStore.MEOWPHISTO_RELEASES_URL,
                            mode = GitHubPackAssetMode.INCREMENTAL_PATCH
                        )
                    }
                    runOnUiThread {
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
                    val result = runCatching { fetchFullPack(source).info }
                    runOnUiThread {
                        if (selectedTranslationSource.id != source.id) {
                            return@runOnUiThread
                        }
                        result.fold(
                            onSuccess = { latest ->
                                val localVer = cachedMeta?.version ?: lastInstall?.version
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
                Thread {
                    runCatching {
                        launcherUpdateManager.cleanupStaleUpdates(BuildConfig.VERSION_CODE.toLong())
                    }
                }.start()
                checkLauncherUpdate(silent = true)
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
                val refreshToken = gameStateRefreshSeq.incrementAndGet()
                val installer = runCatching { createInstaller() }.getOrNull()
                val status = readContainerStatus()
                val running = runCatching { containerRuntime.isGameRunning() }.getOrDefault(false)
                val active = runCatching { installer?.activeInstallSummary() }.getOrNull()
                val meta = runCatching { installer?.latestCachedPatchMetadata() }.getOrNull()
                val font = runCatching { geminiImporter.describeActiveFont() }.getOrDefault("未检测")
                val report = runCatching { deviceCompatibility.report() }.getOrNull()
                val patches = runCatching { installer?.listInstalledPatches() }.getOrNull().orEmpty()
                val access = hasDropInStorageAccess()
                val candidates = runCatching { geminiImporter.listDropInCandidates(applicationContext) }.getOrNull().orEmpty()
                val directory = runCatching { geminiImporter.ensureDropInDirectory(applicationContext) }.getOrDefault(dropInDir)
                val currentIcon = runCatching { AppIconManager.selectedPreset(applicationContext) }
                    .getOrDefault(AppIconPreset.defaultPreset)
                runOnUiThread {
                    containerStatus = status
                    gameRunning = running
                    lastInstall = active
                    cachedMeta = meta
                    fontStatus = font
                    installedPatches = patches
                    hasDropInAccess = access
                    dropInCandidates = candidates
                    dropInPath = directory.absolutePath
                    selectedAppIcon = currentIcon
                    if (report != null) {
                        compatibilityReport = report
                    }
                }
                if (running) {
                    scheduleForegroundGameStateRecheck(refreshToken)
                }
            }

            onResumeGameStateRefresh = {
                val refreshToken = gameStateRefreshSeq.incrementAndGet()
                Thread {
                    val status = readContainerStatus()
                    val running = runCatching {
                        containerRuntime.isGameRunning()
                    }.getOrDefault(false)
                    val report = runCatching {
                        deviceCompatibility.report()
                    }.getOrNull()
                    val access = hasDropInStorageAccess()
                    val patches = runCatching { createInstaller().listInstalledPatches() }.getOrNull().orEmpty()
                    val candidates = runCatching {
                        geminiImporter.listDropInCandidates(applicationContext)
                    }.getOrNull().orEmpty()
                    val directory = runCatching { geminiImporter.ensureDropInDirectory(applicationContext) }.getOrDefault(dropInDir)
                    val currentIcon = runCatching { AppIconManager.selectedPreset(applicationContext) }
                        .getOrDefault(AppIconPreset.defaultPreset)
                    runOnUiThread {
                        if (refreshToken != gameStateRefreshSeq.get()) return@runOnUiThread
                        containerStatus = status
                        gameRunning = running
                        offerLauncherUpdate()
                        hasDropInAccess = access
                        installedPatches = patches
                        dropInCandidates = candidates
                        dropInPath = directory.absolutePath
                        selectedAppIcon = currentIcon
                        if (report != null) {
                            compatibilityReport = report
                        }
                    }
                    if (running) {
                        scheduleForegroundGameStateRecheck(refreshToken)
                    }
                }.start()
            }

            fun runTask(progressMessage: String = "正在处理…", block: () -> String) {
                if (busy) return
                busy = true
                busyMessage = progressMessage
                message = progressMessage
                PersistentDiagnosticLog.info(TAG, "Task started stage=$progressMessage")
                Thread {
                    val result = runCatching(block).fold(
                        onSuccess = { resultMessage ->
                            PersistentDiagnosticLog.info(
                                TAG,
                                "Task completed stage=$progressMessage result=$resultMessage"
                            )
                            resultMessage
                        },
                        onFailure = { error ->
                            PersistentDiagnosticLog.error(TAG, "Task failed stage=$progressMessage", error)
                            error.userMessage()
                        }
                    )
                    syncUiSnapshots()
                    runOnUiThread {
                        busy = false
                        message = result
                    }
                }.start()
            }

            fun installResultMessage(summary: PatchInstallSummary): String = when {
                summary.indexActivated -> "已启用汉化 v${summary.version}"
                summary.previousIndexPreserved -> "已安装 v${summary.version}。游戏资源还没下完，暂时用旧版汉化。"
                else -> "已安装 v${summary.version}。进游戏下载完资源，再启动一次。"
            }

            fun enableInstalledTranslation() {
                pendingGameRestartForNewIndex = true
                geminiImporter.rememberDropInSources(applicationContext)
                preferences.edit().putBoolean(KEY_TRANSLATION_ENABLED, true).apply()
                runOnUiThread { translationEnabled = true }
            }

            fun activateImport(imported: GeminiLangPackImporter.LocalImportResult): String {
                val summary = createInstaller().activateRedirect(
                    imported.extraction.outputDirectory, imported.extraction.manifest
                )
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

            fun prepareGame(forceSync: Boolean = false): String {
                val current = readContainerStatus()
                val installedVersion = runCatching {
                    AndroidInstalledGameImporter.installedVersionCode(packageManager)
                }.getOrElse { error ->
                    if (error is android.content.pm.PackageManager.NameNotFoundException) {
                        error("手机上还没装《边狱公司》，请先从 Google Play 安装。")
                    }
                    throw error
                }
                val shouldSync = forceSync ||
                    !current.gameImported ||
                    current.importedVersionCode == null ||
                    current.importedVersionCode != installedVersion ||
                    current.requiresInstalledGameResync

                if (!shouldSync) {
                    return "游戏已是最新版本"
                }

                val installed = AndroidInstalledGameImporter(
                    packageManager = packageManager,
                    importDirectory = File(filesDir, "container-imports")
                ).copyInstalledGame()
                containerRuntime.importGame(
                    GameImportRequest(
                        splitApkPaths = installed.splitApkPaths,
                        versionCode = installed.versionCode,
                        source = "installed"
                    )
                )
                // 容器已保存恢复用的分包，运行时使用手机上的正版 APK。
                installed.splitApkPaths.forEach { File(it).delete() }
                return "游戏已同步"
            }

            fun updateTranslation(
                installer: ContainerPatchInstaller,
                source: TranslationSource,
                stage: (String) -> Unit
            ): PatchInstallSummary? {
                var version = installer.latestCachedPatchMetadata()?.version
                val currentSource = installer.onlineSourceUrl()
                if (version != null && (!autoCheckTranslationSourceEnabled || currentSource == null)) return null
                val switching = !currentSource.isNullOrBlank() && currentSource != source.releaseUrl

                stage(if (version == null) "正在安装「${source.name}」…" else "正在检查汉化更新…")
                val deadline = SystemClock.elapsedRealtime() + 5_000L
                val patchCheck = if (source.builtIn && autoCheckTranslationSourceEnabled) {
                    checkInBackground { fetchPatch() }
                } else null
                val full = if (version == null) fetchFullPack(source)
                    else checkInBackground { fetchFullPack(source) }.awaitRelease(deadline)
                var installed: PatchInstallSummary? = null
                if (full != null) {
                    val remote = full.info.normalizedVersion
                    if ((switching || TranslationSourceUpdatePolicy.isRemoteVersionNewer(remote, version)) &&
                        installer.canReplaceWithOnlinePack(remote)
                    ) {
                        stage("正在安装「${source.name}」…")
                        try {
                            installed = full.install()
                            version = installed.version
                        } catch (error: Exception) {
                            if (version == null) throw error
                            PersistentDiagnosticLog.warn(TAG, "Full pack update failed", error)
                        }
                    }
                    val local = version
                    runOnUiThread {
                        translationSourceCheckState = if (TranslationSourceUpdatePolicy.isRemoteVersionNewer(
                                full.info.normalizedVersion, local
                            )) TranslationSourceCheckState.UpdateAvailable(full.info, local)
                            else TranslationSourceCheckState.UpToDate(full.info, local)
                    }
                }
                if (switching && installed == null) return null
                val patch = patchCheck?.awaitRelease(deadline) ?: return installed
                runOnUiThread {
                    latestIncrementalRelease = patch
                    incrementalPatchState = IncrementalPatchUiState.Available(patch)
                }
                if (TranslationSourceUpdatePolicy.isRemoteVersionNewer(patch.normalizedVersion, version) &&
                    installer.canReplaceWithOnlinePack(patch.normalizedVersion)
                ) {
                    stage("正在安装补丁…")
                    try {
                        installed = installPatch(installer, patch)
                    } catch (error: Exception) {
                        PersistentDiagnosticLog.warn(TAG, "Incremental patch update failed", error)
                    }
                }
                return installed
            }

            fun prepareAndLaunchGame(action: GameAction): String {
                val forceRestart = action == GameAction.RESTART || (gameRunning && containerStatus.requiresInstalledGameResync)
                val startedAt = SystemClock.elapsedRealtime()
                fun updateLaunchStage(stage: String) {
                    val elapsedMillis = SystemClock.elapsedRealtime() - startedAt
                    PersistentDiagnosticLog.info(
                        TAG,
                        "Launch preparation stage=$stage elapsedMs=$elapsedMillis forceRestart=$forceRestart"
                    )
                    runOnUiThread {
                        busyMessage = stage
                        message = stage
                    }
                }

                var gameStopped = false
                if (forceRestart && (gameRunning || containerStatus.gameImported)) {
                    updateLaunchStage("正在关闭游戏…")
                    containerRuntime.stopGameForResourceTransfer()
                    gameStopped = true
                }
                updateLaunchStage("正在检查游戏版本…")
                val prepared = prepareGame(forceSync = false)
                val installer = createInstaller()

                installer.cleanupStaleUpdates()
                updateLaunchStage("正在查找汉化包…")
                val droppedIn = if (translationEnabled) {
                    geminiImporter.scanAutoImportSources(applicationContext)
                } else null

                var patchNote = ""
                if (!translationEnabled) {
                    updateLaunchStage("正在准备原版游戏…")
                    if (installer.activeInstallSummary() != null) {
                        installer.deactivateIndexOnly()
                        pendingGameRestartForNewIndex = true
                    }
                    patchNote = "纯净官方原版模式"
                } else if (droppedIn != null) {
                    updateLaunchStage("正在安装汉化包…")
                    patchNote = activateImport(droppedIn)
                } else {
                    val updated = updateTranslation(installer, selectedTranslationSource, ::updateLaunchStage)
                    if (updated != null) {
                        pendingGameRestartForNewIndex = true
                        patchNote = installResultMessage(updated)
                    } else if (installer.shouldRecompileForCurrentResources()) {
                        updateLaunchStage("正在应用汉化…")
                        val summary = installer.refreshActiveRedirects()
                        if (summary.indexActivated) pendingGameRestartForNewIndex = true
                        patchNote = installResultMessage(summary)
                    }
                }

                if (action == GameAction.INSTALL) {
                    preferences.edit().remove(KEY_SETUP_PENDING).apply()
                    runOnUiThread { setupPending = false }
                    return "安装好了，点「启动游戏」就能玩。"
                }

                if (!gameStopped && pendingGameRestartForNewIndex && containerRuntime.isGameRunning()) {
                    containerRuntime.stopGameForResourceTransfer()
                }
                pendingGameRestartForNewIndex = false

                updateLaunchStage("正在启动游戏…")
                suppressPendingIconApplyOnNextStop = true
                try {
                    containerRuntime.launchGame()
                } catch (error: Throwable) {
                    suppressPendingIconApplyOnNextStop = false
                    throw error
                }
                val elapsedMillis = SystemClock.elapsedRealtime() - startedAt
                PersistentDiagnosticLog.info(TAG, "Launch ready: $prepared, $patchNote, elapsedMs=$elapsedMillis")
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
                        val prepared = prepareGame(forceSync = true)
                        if (containerRuntime.isGameRunning()) containerRuntime.stopGameForResourceTransfer()
                        prepared
                    }
                    GameAction.FULL -> {
                        acknowledgeTranslationUpdateKeys(pendingTranslationReminderKeys)
                        runTask("正在安装「${source.name}」…") {
                            prepareGame()
                            val summary = installFullPack(source)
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
                        val release = fetchPatch()
                        runOnUiThread {
                            latestIncrementalRelease = release
                            incrementalPatchState = IncrementalPatchUiState.Available(release)
                        }
                        val installer = createInstaller()
                        if (installer.resolveActivePatchDirectory() == null) {
                            runOnUiThread { busyMessage = "正在安装「${source.name}」…" }
                            installFullPack(source)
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
                        val summary = installPatch(installer, release)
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
                if (busy || pendingGameAction != null) return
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
                val cancellation = AtomicBoolean(false)
                resourceCancellation = cancellation
                busy = true
                busyMessage = if (exporting) "正在准备导出…" else "正在准备导入…"
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                Thread {
                    PersistentDiagnosticLog.info(
                        TAG,
                        "Starting resource transfer exporting=$exporting uri=$uri"
                    )
                    val result = runCatching {
                        if (!exporting) {
                            runOnUiThread { busyMessage = "正在同步游戏…" }
                            prepareGame()
                        }
                        val status = readContainerStatus()
                        require(status.gameImported) { "请先同步游戏。" }
                        runOnUiThread { busyMessage = "正在关闭游戏…" }
                        containerRuntime.stopGameForResourceTransfer()
                        runOnUiThread {
                            busyMessage = if (exporting) "正在查找游戏资源…" else "正在检查备份…"
                        }
                        val transfer = GameResourceTransfer(
                            storage = containerRuntime.storage(),
                            stagingRoot = filesDir.toPath().resolve("resource-transfers"),
                            gameVersion = requireNotNull(status.importedVersionCode) { "游戏版本未知，请先重新同步游戏" },
                            cancelled = cancellation::get,
                            progress = { update ->
                                runOnUiThread {
                                    busyMessage = if (update.phase == "正在合并资源") {
                                        "正在导入 ${update.bytes} / ${update.total} 个文件"
                                    } else {
                                        val action = if (exporting) "正在导出" else "正在检查备份"
                                        "$action ${update.bytes / (1024 * 1024)} / ${update.total / (1024 * 1024)} MB"
                                    }
                                }
                            }
                        )
                        if (exporting) {
                            try {
                                contentResolver.openOutputStream(uri, "w").use { output ->
                                    transfer.exportResources(requireNotNull(output) { "无法打开所选保存位置" })
                                }
                            } catch (error: Throwable) {
                                runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
                                throw error
                            }
                        } else {
                            contentResolver.openInputStream(uri).use { input ->
                                transfer.importResources(requireNotNull(input) { "打不开这份备份。" })
                            }
                        }
                    }.onSuccess { summary ->
                        PersistentDiagnosticLog.info(
                            TAG,
                            "Resource transfer finished exporting=$exporting files=${summary.files} " +
                                "bytes=${summary.bytes} keptExisting=${summary.keptExisting} " +
                                "sourceVersion=${summary.sourceVersion}"
                        )
                    }.onFailure { error ->
                        if (error is java.util.concurrent.CancellationException) {
                            PersistentDiagnosticLog.warn(
                                TAG,
                                "Resource transfer cancelled exporting=$exporting",
                                error
                            )
                        } else {
                            PersistentDiagnosticLog.error(
                                TAG,
                                "Resource transfer failed exporting=$exporting",
                                error
                            )
                        }
                    }
                    syncUiSnapshots()
                    runOnUiThread {
                        resourceCancellation = null
                        busy = false
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        message = result.fold(
                            onSuccess = {
                                if (exporting) "游戏资源已导出" else
                                    "已导入游戏资源，原有文件已保留。"
                            },
                            onFailure = { error -> error.userMessage() }
                        )
                    }
                }.start()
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
                    fontStatus = fontStatus,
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
                            if (latestIncrementalRelease == null) {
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
                                installer.deactivateIndexOnly()
                                "汉化已关闭，已安装的汉化包会保留。"
                            } else {
                                if (installer.latestCachedPatchMetadata() != null) {
                                    val summary = installer.refreshActiveRedirects()
                                    installResultMessage(summary)
                                } else {
                                    installResultMessage(installFullPack(selectedTranslationSource))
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
                            val selected = translationSourceStore.selectSource(sourceId)
                            translationSources = translationSourceStore.loadSources()
                            selectedTranslationSource = selected
                            translationSourceCheckState = TranslationSourceCheckState.Idle
                            message = "已选择「${selected.name}」"
                            if (autoCheckTranslationSourceEnabled) {
                                checkSelectedTranslationSourceUpdate(source = selected, silent = true)
                            }
                        }.onFailure { error ->
                            message = error.userMessage()
                        }
                    },
                    onAddTranslationSource = { name, url ->
                        runCatching {
                            val added = translationSourceStore.addCustomSource(name, url)
                            translationSources = translationSourceStore.loadSources()
                            selectedTranslationSource = added
                            translationSourceCheckState = TranslationSourceCheckState.Idle
                            message = "已选择「${added.name}」"
                            if (autoCheckTranslationSourceEnabled) {
                                checkSelectedTranslationSourceUpdate(source = added, silent = true)
                            }
                            null
                        }.getOrElse { error ->
                            error.userMessage()
                        }
                    },
                    onUpdateTranslationSource = { id, name, url ->
                        runCatching {
                            val updated = translationSourceStore.updateCustomSource(id, name, url)
                            translationSources = translationSourceStore.loadSources()
                            selectedTranslationSource = translationSourceStore.selectedSource()
                            if (selectedTranslationSource.id == id) {
                                translationSourceCheckState = TranslationSourceCheckState.Idle
                                if (autoCheckTranslationSourceEnabled) {
                                    checkSelectedTranslationSourceUpdate(source = selectedTranslationSource, silent = true)
                                }
                            }
                            message = "已保存「${updated.name}」"
                            null
                        }.getOrElse { error ->
                            error.userMessage()
                        }
                    },
                    onDeleteTranslationSource = { sourceId ->
                        runCatching {
                            val fallback = translationSourceStore.deleteCustomSource(sourceId)
                            translationSources = translationSourceStore.loadSources()
                            selectedTranslationSource = fallback
                            translationSourceCheckState = TranslationSourceCheckState.Idle
                            message = "已删除来源，当前用「${fallback.name}」"
                            if (autoCheckTranslationSourceEnabled) {
                                checkSelectedTranslationSourceUpdate(source = fallback, silent = true)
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
                    val installed = AndroidInstalledGameImporter(
                        packageManager = packageManager,
                        importDirectory = File(filesDir, "container-imports")
                    ).copyInstalledGame()
                    containerRuntime.importGame(
                        GameImportRequest(
                            splitApkPaths = installed.splitApkPaths,
                            versionCode = installed.versionCode,
                            source = "installed"
                        )
                    )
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

@Composable
private fun LimbusPeScreen(
    containerStatus: ContainerStatus,
    lastInstall: PatchInstallSummary?,
    cachedMeta: CachedPatchMetadata?,
    fontStatus: String,
    dropInPath: String,
    translationEnabled: Boolean,
    compatibilityReport: DeviceCompatibilityReport,
    githubReleaseUrl: String,
    busy: Boolean,
    busyMessage: String,
    gameRunning: Boolean,
    message: String,
    onCancelTask: (() -> Unit)?,
    onToggleTranslationEnabled: (Boolean) -> Unit,
    onImportArchiveClick: () -> Unit,
    onImportFolderClick: () -> Unit,
    onScanDropInAndRefreshClick: () -> Unit,
    onLaunchGameClick: () -> Unit,
    onRestartGameClick: () -> Unit,
    onOpenCompatibilitySettings: () -> Unit,
    onSyncInstalledGame: () -> Unit,
    onGithubReleaseUrlChange: (String) -> Unit,
    onPullFromGithubClick: () -> Unit,
    onExportResources: () -> Unit,
    onImportResources: () -> Unit,
    onExportDebugLogs: () -> Unit
) {
    var advancedExpanded by remember { mutableStateOf(false) }

    val versionDisplay = when {
        lastInstall != null -> "v${lastInstall.version}（已激活）"
        cachedMeta != null -> "v${cachedMeta.version}（已导入待下载游戏资源）"
        else -> "尚未导入"
    }
    val jsonCountDisplay = when {
        lastInstall != null -> "${lastInstall.availableSourceFiles} / ${lastInstall.candidateSourceFiles} 个文件"
        cachedMeta != null -> "${cachedMeta.jsonFileCount} 个文件（已缓存）"
        else -> "0 个文件"
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(AppIconPreset.defaultPreset.iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "边狱公司",
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "VirtualApp 完整容器 · AppSealing 适配 · 内置 microG 直登",
                            color = MaterialTheme.colorScheme.secondary,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val launchLabel = if (gameRunning) {
                        "返回游戏"
                    } else {
                        when {
                            !translationEnabled -> "启动《边狱公司》（纯净原版模式）"
                            lastInstall?.indexActivated == true ->
                                "启动《边狱公司》（汉化 v${lastInstall.version} 挂载中）"
                            cachedMeta != null -> "进入《边狱公司》"
                            else -> "一键安装"
                        }
                    }
                    Button(
                        onClick = onLaunchGameClick,
                        enabled = !busy,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                    ) {
                        Text(launchLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    if (gameRunning) {
                        OutlinedButton(
                            onClick = onRestartGameClick,
                            enabled = !busy,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                        ) {
                            Text(
                                "重新启动并校验",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        if (busy) {
            BusyDialog(message = busyMessage, onCancel = onCancelTask)
        }
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 卡片 1：沙箱与 Google 直登状态
            SectionCard(
                title = "1. 虚拟容器与 Google 直登环境",
                badge = if (containerStatus.gameImported) "已就绪" else "首次启动自动同步"
            ) {
                StatusLine("VirtualApp 引擎", if (containerStatus.available) "arm64-v8a 已就绪 (AppSealing 兼容)" else "不可用")
                StatusLine(
                    "正版游戏同步",
                    if (containerStatus.gameImported) {
                        "v${containerStatus.importedVersionCode ?: "?"} (${containerStatus.importedSplits} 个 split)"
                    } else {
                        "点击底部启动将自动关联宿主机正版"
                    }
                )
                StatusLine("Google 账号直登", "内置 microG + FakeStore 自动挂载")
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                Text(
                    text = message,
                    color = Color(0xFF81C784),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            // 卡片 2：vivo / OriginOS 后台兼容
            SectionCard(
                title = "2. 机型兼容与后台保活",
                badge = compatibilityReport.statusLabel
            ) {
                Text(
                    "${compatibilityReport.deviceLabel} · ${compatibilityReport.androidLabel}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "为避免 Google 登录跳转 microG 或认证返回游戏时被系统拦截导致黑屏，建议允许本应用的「自启动」「后台高耗电」「关联启动」与「后台弹出界面」。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    onClick = onOpenCompatibilitySettings,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("打开后台运行与自启动设置")
                }
            }

            // 卡片 3：中文汉化包与字体
            SectionCard(
                title = "3. 中文汉化包与字体",
                badge = if (translationEnabled) "汉化开启" else "原版直连"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "启用运行时汉化与中文字体注入",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Switch(
                        checked = translationEnabled,
                        onCheckedChange = onToggleTranslationEnabled,
                        enabled = !busy
                    )
                }

                StatusLine("当前汉化版本", versionDisplay)
                StatusLine("本地化 JSON 统计", jsonCountDisplay)
                StatusLine("原生 TTF 字体检测", fontStatus)

                if (!cachedMeta?.notice.isNullOrBlank()) {
                    Text(
                        text = cachedMeta!!.notice,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Text(
                    text = "自动热投递路径: $dropInPath",
                    color = Color(0xFF81C784),
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "提示：运行时会自动锁定游戏日语槽位并按需生成 4096×4096 黑边 SDF 中文图集，无需改动原版校验文件。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = onImportArchiveClick,
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("导入 .zip/.7z")
                    }
                    OutlinedButton(
                        onClick = onImportFolderClick,
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("导入文件夹")
                    }
                }

                OutlinedButton(
                    onClick = onScanDropInAndRefreshClick,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("一键安装热投递汉化包")
                }
            }

            OutlinedButton(
                onClick = onExportDebugLogs,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("遇到闪退？一键导出运行诊断包（ZIP）")
            }

            // 折叠高级区：游戏同步、资源备份迁出迁入、在线拉取与诊断包
            TextButton(
                onClick = { advancedExpanded = !advancedExpanded },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (advancedExpanded) "收起高级维护与资源备份选项" else "展开高级维护与资源备份选项")
            }

            if (advancedExpanded) {
                SectionCard(title = "4. 容器维护、资源迁移与诊断", badge = "高级选项") {
                    OutlinedButton(
                        onClick = onSyncInstalledGame,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("一键同步正版游戏与 microG")
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    Text("容器内游戏热更资源备份（换机免重下十几 GB 数据）", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = onExportResources,
                            enabled = containerStatus.gameImported && !busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("迁出资源 ZIP")
                        }
                        OutlinedButton(
                            onClick = onImportResources,
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("迁入资源 ZIP")
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    Text("可选：从兼容 GitHub Releases 在线拉取汉化", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = githubReleaseUrl,
                        onValueChange = onGithubReleaseUrlChange,
                        label = { Text("GitHub Releases 地址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = onPullFromGithubClick,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("一键安装最新全量包")
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    OutlinedButton(
                        onClick = onExportDebugLogs,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("导出脱敏运行诊断包（ZIP）")
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    badge: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.secondary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = badge,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            content()
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            text = value,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun BusyDialog(message: String, onCancel: (() -> Unit)? = null) {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {
            if (onCancel != null) {
                TextButton(onClick = onCancel) {
                    Text("取消迁移")
                }
            }
        },
        title = { Text("正在处理") },
        text = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp))
                Text(message, style = MaterialTheme.typography.bodyMedium)
            }
        }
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
            fontStatus = "Context 主字体已就绪 (23.9 MB)",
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
