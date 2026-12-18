package com.example.limbuszhcn

import android.os.SystemClock
import com.example.limbuszhcn.container.CachedPatchMetadata
import com.example.limbuszhcn.container.ContainerPatchInstaller
import com.example.limbuszhcn.gamefs.PatchInstallSummary
import com.example.limbuszhcn.update.*
import java.nio.file.Path
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal fun CachedPatchMetadata.needsPatchRepair(source: TranslationSource): Boolean =
    legacyPatch || (patchVersion != null && (!source.supportsPatches || onlineSourceUrl != source.releaseUrl))

internal fun CachedPatchMetadata.matchesSource(source: TranslationSource): Boolean =
    onlineSourceUrl == source.releaseUrl && !needsPatchRepair(source)

internal class TranslationUpdates(
    private val translationCacheRoot: Path,
    private val geminiImporter: GeminiLangPackImporter,
    private val createInstaller: () -> ContainerPatchInstaller
) {
    private val client = MultiSourceGitHubClient(DefaultMultiSourceHttpTransport(5_000))

    private fun session(optional: Boolean) = DownloadSession(optional, { LauncherTasks.skipped }) {
        LauncherTasks.download = it
        if (it == null) {
            LauncherTasks.skippable = false
            LauncherTasks.stage = "正在解压和应用汉化…"
        }
    }

    private data class FullPack(
        val info: TranslationSourceLatestInfo,
        val patch: GitHubPackReleaseInfo? = null,
        val install: (DownloadSession) -> PatchInstallSummary
    )

    private fun fetchFullPack(source: TranslationSource): FullPack {
        if (source.builtIn) {
            // MEOWPHISTO 只有增量包。仅用户明确选中组合来源时才下载并合并，全部就绪后再切换。
            val baseUrl = TranslationSourceStore.ZERO_ASSOCIATION_RELEASES_URL
            val release = GitHubTranslationReleaseClient(baseUrl, UrlConnectionHttpTransport(5_000)).fetchRelease()
            val version = release.version.toString()
            val patch = if (source.supportsPatches) {
                client.fetchLatestPackRelease(source.releaseUrl, GitHubPackAssetMode.INCREMENTAL_PATCH)
            } else null
            val info = TranslationSourceLatestInfo(
                source.id, source.name, version, version, release.assetUrl.substringAfterLast('/')
            )
            return FullPack(info, patch) { download ->
                val extraction = TranslationUpdateManager(UrlConnectionHttpTransport(5_000)).installFromGitHub(
                    InstallGitHubReleaseRequest(
                        baseUrl, translationCacheRoot.resolve("downloads"), translationCacheRoot.resolve("incoming")
                    ), release, download
                )
                val installer = createInstaller()
                if (patch == null) {
                    installer.installOnlineUpdate(extraction, requireNotNull(extraction.archive), source.releaseUrl, source.name)
                } else {
                    installPatch(installer, patch, extraction.outputDirectory, version, download)
                }
            }
        }
        val release = client.fetchLatestPackRelease(source.releaseUrl, GitHubPackAssetMode.FULL)
        val info = TranslationSourceLatestInfo(
            source.id, source.name, release.tagName, release.normalizedVersion, release.assetName, release.publishedAt
        )
        return FullPack(info) { download ->
            val archive = client.downloadAsset(
                release, translationCacheRoot.resolve("downloads"), if (download.optional) 1 else 3, download
            ).file
            download.extracting()
            val imported = geminiImporter.importFromArchiveFile(
                archiveFile = archive.toFile(),
                originalNameHint = release.assetName,
                sourceLabel = "${source.name} 全量包",
                allowIncrementalAutoMerge = false,
                fallbackVersion = release.normalizedVersion
            )
            createInstaller().installOnlineUpdate(imported.extraction, archive, source.releaseUrl, source.name)
        }
    }

    fun installFullPack(source: TranslationSource): PatchInstallSummary =
        fetchFullPack(source).install(session(false))

    private fun installPatch(
        installer: ContainerPatchInstaller,
        release: GitHubPackReleaseInfo,
        base: Path,
        baseVersion: String,
        download: DownloadSession
    ): PatchInstallSummary {
        LauncherTasks.stage = "正在下载 MEOWPHISTO 补丁…"
        val archive = client.downloadAsset(
            release, translationCacheRoot.resolve("downloads"), if (download.optional) 1 else 3, download
        ).file
        download.extracting()
        val merged = geminiImporter.applyIncrementalPatchArchive(
            archiveFile = archive.toFile(),
            basePatchDir = base,
            originalNameHint = release.assetName,
            fallbackVersion = release.normalizedVersion,
            sourceLabel = "MEOWPHISTO 增量补丁 (${release.tagName})"
        )
        val source = TranslationSourceStore.MEOWPHISTO_SOURCE
        return installer.installOnlineUpdate(merged.extraction, archive, source.releaseUrl, source.displayName, baseVersion)
    }

    // 只在后台查询版本。超时后即使网络恢复，也不会在游戏运行时改写汉化文件。
    private fun <T> checkInBackground(fetch: () -> T): FutureTask<T> =
        FutureTask<T> { fetch() }.also { Thread(it).start() }

    private data class Lookup(val source: TranslationSource, val started: Long, val task: FutureTask<FullPack>)
    private var pending: Lookup? = null

    // 预查只读发布信息。下载和安装仍由启动任务串行完成。
    fun prefetch(source: TranslationSource, local: CachedPatchMetadata) {
        if (local.matchesSource(source) && !checkedRecently(source, local)) lookup(source)
    }

    private fun lookup(source: TranslationSource): Lookup {
        val now = SystemClock.elapsedRealtime()
        pending?.let {
            if (it.source == source && now - it.started < 60_000 && !it.task.isCancelled) return it
            it.task.cancel(true)
        }
        return Lookup(source, now, checkInBackground { fetchFullPack(source) }).also { pending = it }
    }

    private fun checkedRecently(source: TranslationSource, local: CachedPatchMetadata) =
        lastCheckKey == (source.releaseUrl to local.version) && SystemClock.elapsedRealtime() - lastSuccess < 60_000L

    private fun <T> FutureTask<T>.awaitRelease(deadline: Long): T? {
        while (!LauncherTasks.skipped) {
            val remaining = (deadline - SystemClock.elapsedRealtime()).coerceIn(0L, 150L)
            try {
                return get(remaining, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                if (remaining == 0L) break
            } catch (error: Exception) {
                PersistentDiagnosticLog.warn("Translation", "检查更新失败", error.cause ?: error)
                break
            }
        }
        cancel(true)
        return null
    }

    fun update(
        installer: ContainerPatchInstaller,
        source: TranslationSource,
        auto: Boolean,
        stage: (String) -> Unit,
        manual: Boolean = false,
        show: (TranslationSourceCheckState?, GitHubPackReleaseInfo?) -> Unit
    ): PatchInstallSummary? {
        val local = installer.latestCachedPatchMetadata()
        if (!manual && local != null && (!auto || local.onlineSourceUrl == null)) return null
        val switching = local != null && !local.matchesSource(source)
        if (!manual && !switching && local != null && checkedRecently(source, local)) return null
        val optional = !manual && local != null
        LauncherTasks.skippable = optional
        LauncherTasks.updateNote = ""
        var installed: PatchInstallSummary? = null
        var fullState: TranslationSourceCheckState? = null
        var patch: GitHubPackReleaseInfo? = null
        try {
            stage("正在检查「${source.name}」…")
            val full = if (optional) {
                val query = lookup(source)
                query.task.awaitRelease(minOf(query.started + 5_000L, SystemClock.elapsedRealtime() + 1_500L))
            } else fetchFullPack(source)
            if (LauncherTasks.skipped) return null
            if (full == null) {
                LauncherTasks.updateNote = "没连上更新服务，继续用已安装的汉化。"
                return null
            }
            val base = if (switching) null else local?.fullVersion ?: local?.version
            val remote = full.info.normalizedVersion
            patch = full.patch
            if (base == null || TranslationSourceUpdatePolicy.isRemoteVersionNewer(remote, base)) {
                fullState = TranslationSourceCheckState.UpdateAvailable(full.info, base)
                stage("正在下载「${source.name}」…")
                installed = full.install(session(optional))
            } else if (patch != null &&
                TranslationSourceUpdatePolicy.isRemoteVersionNewer(patch.normalizedVersion, local?.patchVersion)
            ) {
                // 只有当前包已属于组合来源时才走这里。补丁号只和上次的补丁号比较。
                val dir = requireNotNull(installer.resolveActivePatchDirectory()) { "找不到已安装的汉化包。" }
                installed = installPatch(installer, patch, dir, base, session(optional))
            }
            fullState = TranslationSourceCheckState.UpToDate(full.info, remote)
            lastCheckKey = source.releaseUrl to (installed?.version ?: local?.version)
            lastSuccess = SystemClock.elapsedRealtime()
        } catch (error: Exception) {
            if (!optional) throw error
            PersistentDiagnosticLog.warn("Translation", "更新失败，沿用已安装版本", error)
            LauncherTasks.updateNote = if (error.message?.startsWith("空间不够") == true) {
                error.message.orEmpty()
            } else "更新没完成，继续用已安装的汉化。"
        } finally {
            pending?.task?.cancel(true)
            pending = null
            if (LauncherTasks.skipped) LauncherTasks.updateNote = "这次已跳过更新。"
            if (switching && installed == null) {
                LauncherTasks.updateNote = "没换成「${source.name}」，暂时用原来的汉化。"
            }
            LauncherTasks.download = null
            LauncherTasks.skippable = false
            show(fullState, patch)
        }
        return installed
    }

    companion object {
        private var lastCheckKey: Pair<String, String?>? = null
        private var lastSuccess = 0L
    }
}
