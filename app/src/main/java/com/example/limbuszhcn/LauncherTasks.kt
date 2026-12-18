package com.example.limbuszhcn

import android.content.Context
import com.example.limbuszhcn.update.LauncherSelfUpdateManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.limbuszhcn.container.ContainerPatchInstaller
import com.example.limbuszhcn.container.ContainerRuntime
import com.example.limbuszhcn.update.DownloadProgress
import com.example.limbuszhcn.update.LauncherUpdateRelease
import com.example.limbuszhcn.update.LauncherUpdateState
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

// 任务属于启动器进程。重建页面时重新订阅进度，不持有旧页面或再次启动安装。
internal object LauncherTasks {
    private var manager: LauncherSelfUpdateManager? = null

    @Synchronized
    fun updater(context: Context): LauncherSelfUpdateManager = manager ?: LauncherSelfUpdateManager(
        context.applicationContext, context.getSharedPreferences("limbus_settings", Context.MODE_PRIVATE)
    ).also { manager = it }

    val files = Any()
    val firstLoad = AtomicBoolean(true)
    val patchRepairAttempted = AtomicBoolean(false)
    val busy = mutableStateOf(false)
    val message = mutableStateOf("")
    val stageState = mutableStateOf("")
    var stage by stageState
    val restart = mutableStateOf(false)
    val transfer = mutableStateOf<AtomicBoolean?>(null)
    val apkState = mutableStateOf<LauncherUpdateState>(LauncherUpdateState.Idle)
    val apkRelease = mutableStateOf<LauncherUpdateRelease?>(null)
    val apkCancel = mutableStateOf<AtomicBoolean?>(null)
    var download by mutableStateOf<DownloadProgress?>(null)
    var updateNote by mutableStateOf("")
    var skippable by mutableStateOf(false)
    @Volatile var skipped = false
    var revision by mutableStateOf(0L)
    private val watcher = AtomicLong()

    fun start(label: String): Boolean {
        if (busy.value) return false
        busy.value = true
        skipped = false
        skippable = false
        stage = label
        message.value = ""
        return true
    }

    fun finish(result: String) {
        transfer.value = null
        skippable = false
        download = null
        message.value = result
        busy.value = false
        revision++
    }

    fun stopWatching() { watcher.incrementAndGet() }

    // 游戏进程启动时只加载一次索引。等下载稳定后预先编译，绝不在游戏中强制重启。
    fun watchResources(runtime: ContainerRuntime, installer: ContainerPatchInstaller) {
        val token = watcher.incrementAndGet()
        Thread({
            var previous: String? = null
            var handled: String? = null
            var idle = 0
            var failures = 0
            while (watcher.get() == token) {
                Thread.sleep(8_000L * (failures + 1))
                if (watcher.get() != token) break
                try {
                    if (!runtime.isGameRunning()) {
                        if (++idle >= 4) break
                        continue
                    }
                    idle = 0
                    if (busy.value) continue
                    val current = installer.resourceSnapshot()
                    if (current != previous || current.startsWith("0:")) {
                        previous = current
                        continue
                    }
                    if (current == handled) continue
                    synchronized(files) {
                        if (watcher.get() != token || busy.value) return@synchronized
                        if (installer.resourceSnapshot() != current) return@synchronized
                        if (installer.shouldRecompileForCurrentResources() &&
                            installer.refreshActiveRedirects().indexActivated
                        ) {
                            restart.value = true
                            revision++
                        }
                        handled = current
                        failures = 0
                    }
                } catch (error: Exception) {
                    PersistentDiagnosticLog.warn("Resources", "资源尚未准备好", error)
                    if (watcher.get() != token) return@Thread
                    if (++failures > 3) {
                        updateNote = "汉化没能自动更新。请到「工具」点「修复汉化」。"
                        message.value = updateNote
                        return@Thread
                    }
                }
            }
        }, "LimbusResources").start()
    }
}
