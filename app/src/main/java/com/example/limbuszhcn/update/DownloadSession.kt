package com.example.limbuszhcn.update

import com.example.limbuszhcn.container.requireSpace
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

internal data class DownloadProgress(val bytes: Long, val total: Long, val bytesPerSecond: Long = 0) {
    val secondsLeft: Long?
        get() = if (bytesPerSecond > 0 && total > bytes) (total - bytes - 1) / bytesPerSecond + 1 else null
}

internal class DownloadMeter {
    private var started = System.nanoTime()
    private var previous = 0L
    private var speed = 0L

    fun sample(bytes: Long, total: Long): DownloadProgress {
        val now = System.nanoTime()
        if (bytes == 0L || bytes < previous) {
            started = now
            previous = 0L
            speed = 0L
        }
        val elapsed = now - started
        if (elapsed >= 500_000_000L) {
            val rate = ((bytes - previous) * 1e9 / elapsed).toLong()
            speed = if (speed == 0L) rate else (speed * 2 + rate) / 3
            started = now
            previous = bytes
        }
        return DownloadProgress(bytes, total, speed)
    }
}

internal class DownloadSession(
    val optional: Boolean,
    private val skipped: () -> Boolean,
    private val update: (DownloadProgress?) -> Unit
) {
    private val start = System.nanoTime()
    private var lastProgress = 0L
    private val meter = DownloadMeter()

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
            update(meter.sample(bytes, total))
        }
    }

    fun extracting() {
        report(0, -1)
        update(null)
    }
}
