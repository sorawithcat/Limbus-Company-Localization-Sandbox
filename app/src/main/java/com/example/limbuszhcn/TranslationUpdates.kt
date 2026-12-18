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

// 旧版可能在零协会包上叠加了 MEOWPHISTO 补丁。必须重装完整包才能去掉覆盖的文字。
internal fun CachedPatchMetadata.matchesSource(source: TranslationSource): Boolean =
    onlineSourceUrl == source.releaseUrl && (patchVersion == null || source.supportsPatches)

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

    data class FullPack(
        val info: TranslationSourceLatestInfo,
        val install: (DownloadSession) -> PatchInstallSummary
    )

    fun fetchFullPack(source: TranslationSource): FullPack {
        if (source.kind == TranslationSourceKind.ZERO_ASSOCIATION) {
            val release = GitHubTranslationReleaseClient(source.releaseUrl, UrlConnectionHttpTransport(5_000)).fetchRelease()
            val version = release.version.toString()
            val info = TranslationSourceLatestInfo(
                source.id, source.name, version, version, release.assetUrl.substringAfterLast('/')
            )
            return FullPack(info) { download ->
                val extraction = TranslationUpdateManager(UrlConnectionHttpTransport(5_000)).installFromGitHub(
                    InstallGitHubReleaseRequest(
                        source.releaseUrl, translationCacheRoot.resolve("downloads"), translationCacheRoot.resolve("incoming")
                    ), release, download
                )
                createInstaller().installOnlineUpdate(extraction, requireNotNull(extraction.archive), source.releaseUrl, source.name)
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

    fun fetchPatch(source: TranslationSource): GitHubPackReleaseInfo {
        require(source.supportsPatches) { "这个来源没有单独的补丁。" }
        return client.fetchLatestPackRelease(source.releaseUrl, GitHubPackAssetMode.INCREMENTAL_PATCH)
    }

    fun installPatch(
        installer: ContainerPatchInstaller, release: GitHubPackReleaseInfo, optional: Boolean = false
    ): PatchInstallSummary {
        require(installer.latestCachedPatchMetadata()?.matchesSource(TranslationSourceStore.MEOWPHISTO_SOURCE) == true) {
            "请先安装 MEOWPHISTO 完整包。"
        }
        val base = requireNotNull(installer.resolveActivePatchDirectory()) { "完整汉化包没装好，请重试。" }
        val download = session(optional)
        val archive = client.downloadAsset(
            release, translationCacheRoot.resolve("downloads"), if (optional) 1 else 3, download
        ).file
        download.extracting()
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
        show: (TranslationSourceCheckState?, GitHubPackReleaseInfo?) -> Unit
    ): PatchInstallSummary? {
        val local = installer.latestCachedPatchMetadata()
        if (local != null && (!auto || local.onlineSourceUrl == null)) return null
        val switching = local != null && !local.matchesSource(source)
        val now = SystemClock.elapsedRealtime()
        if (!switching && local != null && lastCheckKey == (source.releaseUrl to local.version) &&
            now - lastSuccess < 60_000L) return null
        LauncherTasks.skippable = local != null
        LauncherTasks.updateNote = ""
        var installed: PatchInstallSummary? = null
        var fullState: TranslationSourceCheckState? = null
        var patch: GitHubPackReleaseInfo? = null
        try {
            stage(if (local == null) "正在安装「${source.name}」…" else "正在检查汉化更新…")
            val patchCheck = if (auto && source.supportsPatches) checkInBackground { fetchPatch(source) } else null
            val full = if (local == null) fetchFullPack(source)
                else checkInBackground { fetchFullPack(source) }.awaitRelease(now + 5_000L)
            if (LauncherTasks.skipped) return null
            var base = if (switching) null else local?.fullVersion ?: local?.version
            if (full != null) {
                val remote = full.info.normalizedVersion
                if (base == null || TranslationSourceUpdatePolicy.isRemoteVersionNewer(remote, base)) {
                    fullState = TranslationSourceCheckState.UpdateAvailable(full.info, base)
                    stage("正在下载「${source.name}」…")
                    installed = full.install(session(local != null))
                    base = installed.version
                    LauncherTasks.download = null
                }
                fullState = TranslationSourceCheckState.UpToDate(full.info, base)
            } else {
                LauncherTasks.updateNote = "没查到新版，继续用已安装的汉化。"
                if (switching) return null
            }
            if (patchCheck != null) {
                LauncherTasks.skippable = true
                patch = patchCheck.awaitRelease(now + 5_000L)
                if (!LauncherTasks.skipped && patch != null) {
                    val currentPatch = if (installed == null) local?.patchVersion else null
                    if (TranslationSourceUpdatePolicy.isRemoteVersionNewer(patch.normalizedVersion, base) &&
                        TranslationSourceUpdatePolicy.isRemoteVersionNewer(patch.normalizedVersion, currentPatch)) {
                        stage("正在下载补丁…")
                        installed = installPatch(installer, patch, optional = true)
                    }
                } else if (!LauncherTasks.skipped) {
                    LauncherTasks.updateNote = "没查到补丁，继续用已安装的汉化。"
                }
            }
            if (full != null && !LauncherTasks.skipped) {
                lastCheckKey = source.releaseUrl to (installed?.version ?: local?.version)
                lastSuccess = SystemClock.elapsedRealtime()
            }
        } catch (error: Exception) {
            if (local == null && installed == null) throw error
            PersistentDiagnosticLog.warn("Translation", "更新失败，沿用已安装版本", error)
            LauncherTasks.updateNote = if (error.message?.startsWith("空间不够") == true) {
                error.message.orEmpty()
            } else "更新没完成，继续用已安装的汉化。"
        } finally {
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
