package com.example.limbuszhcn.container

import android.os.FileObserver
import java.io.File
import java.util.concurrent.atomic.AtomicLong

// 同一个进程内复用上次扫描结果。下载器会覆盖已有文件，仅检查父目录时间会漏掉这种更新。
internal object JapaneseResources {
    private var watchedRoot: File? = null
    private val observers = mutableListOf<FileObserver>()
    private val changes = AtomicLong()
    private var observed = -1L
    private var expires = 0L
    private var saved = ""

    @Synchronized
    fun snapshot(root: File, scan: () -> String): String {
        val now = System.nanoTime()
        if (root == watchedRoot && observed == changes.get() && now < expires) return saved
        observers.forEach { it.stopWatching() }
        observers.clear()
        watchedRoot = null
        if (!root.isDirectory) return scan()
        val before = changes.get()
        val events = FileObserver.CLOSE_WRITE or FileObserver.CREATE or FileObserver.DELETE or
            FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.MOVE_SELF or FileObserver.DELETE_SELF
        fun watch(dir: File) {
            @Suppress("DEPRECATION")
            val observer = object : FileObserver(dir.path, events) {
                override fun onEvent(event: Int, path: String?) { changes.incrementAndGet() }
            }
            observer.startWatching()
            observers.add(observer)
            dir.listFiles { entry -> entry.isDirectory && !java.nio.file.Files.isSymbolicLink(entry.toPath()) }?.forEach { watch(it) }
        }
        runCatching { watch(root) }.onSuccess { watchedRoot = root }
        saved = scan()
        observed = before
        expires = now + 120_000_000_000L
        return saved
    }
}
