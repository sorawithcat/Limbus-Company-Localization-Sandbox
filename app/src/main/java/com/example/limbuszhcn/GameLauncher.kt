package com.example.limbuszhcn

import android.content.Context
import com.example.limbuszhcn.container.ContainerPatchInstaller
import com.example.limbuszhcn.container.ContainerRuntime
import com.example.limbuszhcn.update.GeminiLangPackImporter
import com.example.limbuszhcn.update.GitHubPackReleaseInfo
import com.example.limbuszhcn.update.TranslationSource
import com.example.limbuszhcn.update.TranslationSourceCheckState

internal class GameLauncher(
    private val context: Context,
    private val runtime: ContainerRuntime,
    private val game: GameInstaller,
    private val importer: GeminiLangPackImporter,
    private val translations: TranslationUpdates
) {
    fun prepare(
        installer: ContainerPatchInstaller,
        restart: Boolean,
        enabled: Boolean,
        autoUpdate: Boolean,
        source: TranslationSource,
        show: (TranslationSourceCheckState?, GitHubPackReleaseInfo?) -> Unit
    ) {
        LauncherTasks.stopWatching()
        LauncherTasks.updateNote = ""
        if (restart && runtime.isGameRunning()) {
            LauncherTasks.stage = "正在关闭游戏…"
            runtime.stopGameForResourceTransfer()
        }
        LauncherTasks.stage = "正在检查游戏版本…"
        game.prepare { LauncherTasks.stage = it }
        if (!enabled) {
            if (installer.activeInstallSummary() != null) {
                installer.deactivateIndexOnly()
                LauncherTasks.restart.value = true
            }
            return
        }
        LauncherTasks.stage = "正在查找汉化包…"
        val local = importer.scanAutoImportSources(context)
        if (local != null) {
            LauncherTasks.stage = "正在安装本地汉化包…"
            try {
                installer.installLocalPack(local.extraction)
                importer.rememberDropInSources(context)
                LauncherTasks.restart.value = true
                return
            } catch (error: Exception) {
                if (installer.latestCachedPatchMetadata() == null) throw error
                PersistentDiagnosticLog.warn("Translation", "本地导入失败，保留已安装的汉化", error)
                LauncherTasks.updateNote = "本地包没装好，继续用已安装的汉化。"
            }
        }
        val updated = translations.update(installer, source, autoUpdate, { LauncherTasks.stage = it }, show = show)
        if (updated != null) {
            LauncherTasks.restart.value = true
        } else if (installer.shouldRecompileForCurrentResources()) {
            LauncherTasks.stage = "正在应用汉化…"
            if (installer.refreshActiveRedirects().indexActivated) LauncherTasks.restart.value = true
        }
    }

    fun start(installer: ContainerPatchInstaller, enabled: Boolean) {
        if (LauncherTasks.restart.value && runtime.isGameRunning()) runtime.stopGameForResourceTransfer()
        LauncherTasks.stage = "正在启动游戏…"
        val waitForResources = enabled && installer.activeInstallSummary()?.indexActivated != true
        runtime.launchGame()
        LauncherTasks.restart.value = false
        if (waitForResources) LauncherTasks.watchResources(runtime, installer)
    }
}
