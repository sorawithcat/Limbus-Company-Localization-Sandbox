package com.example.limbuszhcn.container

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal fun requireSpace(dir: File, bytes: Long) {
    val free = dir.usableSpace
    if (free > 0 && free < bytes) {
        val mb = 1024L * 1024
        throw IOException("空间不够，还需要腾出 ${(bytes - free + mb - 1) / mb} MB。")
    }
}

// 新旧目录都在同一文件系统。进程在两次改名之间退出时，下次先恢复旧目录。
internal fun recoverDirectory(target: File) {
    val previous = File(target.parentFile, ".${target.name}.previous")
    if (!previous.exists()) return
    if (target.isDirectory && target.list()?.isEmpty() == true) target.delete()
    if (!target.exists()) Files.move(previous.toPath(), target.toPath())
    else previous.deleteRecursively()
}

internal fun replaceDirectory(staged: File, target: File) {
    recoverDirectory(target)
    val previous = File(target.parentFile, ".${target.name}.previous")
    if (target.exists()) Files.move(target.toPath(), previous.toPath(), StandardCopyOption.ATOMIC_MOVE)
    try {
        Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
    } catch (error: Exception) {
        recoverDirectory(target)
        throw error
    }
    previous.deleteRecursively()
}

// 编译索引、切字体、写版本指针必须一起成功。进程在其中任何一步退出，下次先撤销未完成的切换。
internal class PackPublication(private val cache: File, private val state: List<File>) {
    private val journal = cache.resolve("pack-restore")
    private val previous = journal.resolve("previous")
    private val pending = journal.resolve("pending")
    private val existed = journal.resolve("existing")

    fun recover() {
        if (pending.isFile) {
            val version = pending.readText()
            require(version.isNotBlank() && version !in listOf(".", "..") && File(version).name == version)
            val target = cache.resolve("patch-cache").resolve(version)
            if (previous.exists() || !existed.exists()) {
                if (target.exists()) Files.move(target.toPath(), journal.resolve("unused").toPath())
                if (previous.exists()) Files.move(previous.toPath(), target.toPath())
            }
            state.forEach { file ->
                val saved = journal.resolve(file.name)
                if (saved.isFile) saved.copyTo(file, overwrite = true)
                else Files.deleteIfExists(file.toPath())
            }
            Files.delete(pending.toPath())
        }
        if (journal.exists()) check(journal.deleteRecursively()) { "无法清理上次安装的临时文件。" }
    }

    fun <T> publish(staged: File, target: File, activate: () -> T): T {
        recover()
        check(journal.mkdirs()) { "无法准备汉化包备份。" }
        state.filter { it.isFile }.forEach { it.copyTo(journal.resolve(it.name)) }
        if (target.exists()) existed.createNewFile()
        val name = journal.resolve("version.tmp")
        name.writeText(target.name)
        Files.move(name.toPath(), pending.toPath(), StandardCopyOption.ATOMIC_MOVE)
        try {
            if (target.exists()) Files.move(target.toPath(), previous.toPath(), StandardCopyOption.ATOMIC_MOVE)
            Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            val result = activate()
            Files.delete(pending.toPath())
            journal.deleteRecursively()
            return result
        } catch (error: Throwable) {
            recover()
            throw error
        }
    }
}
