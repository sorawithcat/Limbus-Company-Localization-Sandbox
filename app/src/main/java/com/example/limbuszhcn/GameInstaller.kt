package com.example.limbuszhcn

import android.content.Context
import android.content.pm.PackageManager
import com.example.limbuszhcn.container.AndroidInstalledGameImporter
import com.example.limbuszhcn.container.ContainerRuntime
import com.example.limbuszhcn.container.InstalledGameImport
import com.example.limbuszhcn.container.GameImportRequest
import com.example.limbuszhcn.container.requireSpace
import java.io.File
import java.util.zip.ZipFile

internal class GameInstaller(private val context: Context, private val runtime: ContainerRuntime) {
    fun prepare(forceSync: Boolean = false, stage: (String) -> Unit = {}): String {
        val current = runtime.status()
        val game = try {
            AndroidInstalledGameImporter(context.packageManager).installedGame()
        } catch (_: PackageManager.NameNotFoundException) {
            error("手机上还没装《边狱公司》，请先从 Google Play 安装。")
        }
        if (!forceSync && current.gameImported && current.importedVersionCode == game.versionCode &&
            !current.requiresInstalledGameResync) return "游戏已是最新版本"

        stage("正在检查剩余空间…")
        requireSpace(context.filesDir, syncBytes(game))
        if (runtime.isGameRunning()) runtime.stopGameForResourceTransfer()
        stage("正在同步游戏和登录组件…")
        runtime.importGame(GameImportRequest(game.splitApkPaths, game.versionCode, "installed"))
        return "游戏已同步"
    }

    fun syncBytes(game: InstalledGameImport = AndroidInstalledGameImporter(context.packageManager).installedGame()): Long {
        val bytes = game.splitApkPaths.sumOf { path ->
            File(path).length() + ZipFile(path).use { zip ->
                zip.entries().asSequence().filter { it.name.startsWith("lib/arm64-v8a/") }
                    .sumOf { it.size.coerceAtLeast(0L) }
            }
        }
        val login = if (File(context.filesDir, "container-google/microg-bundled").isDirectory) 0L else 240L
        return bytes + (login + 128L) * 1024 * 1024
    }
}
