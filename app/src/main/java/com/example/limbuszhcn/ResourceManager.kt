package com.example.limbuszhcn

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.limbuszhcn.container.ContainerRuntime
import com.example.limbuszhcn.gamefs.GameResourceTransfer
import java.util.concurrent.atomic.AtomicBoolean

internal class ResourceManager(
    private val context: Context,
    private val runtime: ContainerRuntime,
    private val installer: GameInstaller
) {
    fun transfer(uri: Uri, exporting: Boolean, cancellation: AtomicBoolean): String {
        if (!exporting) installer.prepare { LauncherTasks.stage = it }
        val status = runtime.status()
        require(status.gameImported) { "请先安装游戏。" }
        LauncherTasks.stage = "正在关闭游戏…"
        runtime.stopGameForResourceTransfer()
        LauncherTasks.stage = if (exporting) "正在查找游戏资源…" else "正在检查备份…"
        val transfer = GameResourceTransfer(
            storage = runtime.storage(),
            stagingRoot = context.filesDir.toPath().resolve("resource-transfers"),
            gameVersion = requireNotNull(status.importedVersionCode) { "请先同步游戏。" },
            cancelled = cancellation::get,
            progress = { update ->
                LauncherTasks.stage = if (update.phase == "正在合并资源") {
                    "正在导入 ${update.bytes} / ${update.total} 个文件"
                } else {
                    val action = if (exporting) "正在导出" else "正在检查备份"
                    "$action ${update.bytes / (1024 * 1024)} / ${update.total / (1024 * 1024)} MB"
                }
            }
        )
        val resolver = context.contentResolver
        if (exporting) {
            try {
                resolver.openOutputStream(uri, "w").use { output ->
                    transfer.exportResources(requireNotNull(output) { "打不开保存位置。" })
                }
            } catch (error: Throwable) {
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                throw error
            }
            return "游戏资源已导出"
        }
        val result = resolver.openInputStream(uri).use { input ->
            transfer.importResources(requireNotNull(input) { "打不开这份备份。" })
        }
        return "已导入 ${result.files} 个文件，保留 ${result.keptExisting} 个已有文件。"
    }
}
