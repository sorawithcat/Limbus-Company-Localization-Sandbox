package com.example.limbuszhcn

import com.example.limbuszhcn.gamefs.GameStorage
import com.example.limbuszhcn.container.ContainerStatus
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

private const val GIB = 1024L * 1024 * 1024

internal fun storageSize(bytes: Long): String = when {
    bytes >= GIB -> String.format(Locale.US, "%.1f GB", bytes.toDouble() / GIB)
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    bytes > 0 -> "${(bytes + 1023) / 1024} KB"
    else -> "0 MB"
}

internal data class StorageUsage(
    val resources: Long, val packs: Long, val fonts: Long, val temporary: Long, val hasGameFiles: Boolean
)

internal class LauncherStorage(
    private val cache: Path,
    private val game: GameStorage,
    private val installer: GameInstaller
) {
    private fun size(root: Path): Long {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return 0
        var bytes = 0L
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) bytes += attrs.size()
                return FileVisitResult.CONTINUE
            }
        })
        return bytes
    }

    // 只枚举启动器下载的压缩包和写入中断的临时文件。已安装的包、导入目录和恢复记录不在这里。
    private fun disposableFiles(): List<File> = buildList {
        for (dir in listOf("downloads", "online-downloads", "incremental-downloads", "runtime-font")) {
            val path = cache.resolve(dir)
            if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue
            for (file in path.toFile().listFiles().orEmpty()) {
                if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) continue
                val removable = if (dir == "runtime-font") {
                    file.name == "font-install.tmp" || file.name == "selected-font.tmp"
                } else file.extension.lowercase() in listOf("zip", "7z", "part", "tmp")
                if (removable) add(file)
            }
        }
    }

    fun clearTemporary(): String {
        var freed = 0L
        disposableFiles().forEach { file ->
            val length = file.length()
            if (Files.deleteIfExists(file.toPath())) freed += length
        }
        return if (freed > 0) "已清理 ${storageSize(freed)}。" else "没有需要清理的临时文件。"
    }

    fun usage(): StorageUsage {
        val roots = game.resourceMigrationRoots()
        val bytes = roots.values.distinct().sumOf(::size)
        val temp = disposableFiles()
        val fontTemps = temp.filter { it.parentFile?.name == "runtime-font" }.sumOf { it.length() }
        return StorageUsage(
            bytes, size(cache.resolve("patch-cache")) + size(cache.resolve("translation-index")),
            (size(cache.resolve("runtime-font")) - fontTemps).coerceAtLeast(0), temp.sumOf { it.length() },
            hasGameFiles = bytes > 0 && (game.probe().jsonFileCount > 0 || game.listJapaneseResourcePaths().isNotEmpty())
        )
    }

    fun spaceHint(status: ContainerStatus, ready: Boolean): String? {
        val free = cache.parent.toFile().usableSpace
        if (free <= 0L) return null
        val sync = if (status.officialGameInstalled && (!status.gameImported || status.requiresInstalledGameResync))
            installer.syncBytes() else 0L
        if (free < sync) return "同步游戏还差 ${storageSize(sync - free)}，先腾点空间。"
        if (free >= sync + 15 * GIB) return null
        // 首次下载用建议空间减去已下载部分。已能运行时只提醒预留更新空间。
        val existing = if (status.gameImported && !ready) game.resourceMigrationRoots().values.distinct().sumOf(::size) else 0L
        val needed = sync + if (ready) GIB else (15 * GIB - existing).coerceAtLeast(GIB)
        if (free >= needed) return null
        return "还剩 ${storageSize(free)}，建议再腾出 ${storageSize(needed - free)}。"
    }
}
