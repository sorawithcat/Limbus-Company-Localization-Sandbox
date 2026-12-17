package com.example.limbuszhcn.update

import com.example.limbuszhcn.container.requireSpace
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

internal data class DownloadProgress(val bytes: Long, val total: Long)

internal class DownloadSession(
    val optional: Boolean,
    private val skipped: () -> Boolean,
    private val update: (DownloadProgress?) -> Unit
) {
    private val start = System.nanoTime()
    private var lastProgress = 0L

    fun start(path: Path, total: Long) {
        requireSpace(path.parent.toFile(), total.coerceAtLeast(0) + 128L * 1024 * 1024)
        report(0, total)
    }

    fun report(bytes: Long, total: Long) {
        val now = System.nanoTime()
        if (optional && (skipped() || now - start > TimeUnit.SECONDS.toNanos(25))) {
            throw CancellationException("本次跳过更新")
        }
        if (bytes == 0L || bytes == total || now - lastProgress >= 150_000_000L) {
            lastProgress = now
            update(DownloadProgress(bytes, total))
        }
    }

    fun extracting() {
        report(0, -1)
        update(null)
    }
}
