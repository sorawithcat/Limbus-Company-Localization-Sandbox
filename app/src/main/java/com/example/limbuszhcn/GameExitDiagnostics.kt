package com.example.limbuszhcn

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import com.example.limbuszhcn.container.LocalContainerRuntime
import com.lody.virtual.client.hook.delegate.LimbusGameSessionTracker
import java.time.Instant

internal enum class GameExitHint(val message: String, val suggestGraphics: Boolean = false) {
    MEMORY("上次游戏退出时内存不足。可以先关掉几个后台应用。"),
    GRAPHICS("上次闪退的记录里有图形驱动报错。", true),
    TRANSLATION("上次闪退的记录里有汉化相关报错，请导出日志反馈。"),
    FROZEN("上次游戏长时间没响应。如果经常出现，请导出日志反馈。"),
    CRASH("上次游戏异常退出了。", true)
}

internal class GameExitDiagnostics(private val context: Context) {
    private val prefs = context.getSharedPreferences("game_exit", Context.MODE_PRIVATE)

    fun lastReport(): String? = prefs.getString("report", null)

    fun recordLaunch(enabled: Boolean, source: String, font: String?, compatibility: Boolean) {
        val settings = "version=${BuildConfig.VERSION_NAME} translation=$enabled " +
            "selectedSource=${source.take(64)} font=$font forceOpenGlEs=$compatibility"
        prefs.edit().putString("launch", settings).putLong("seen", System.currentTimeMillis()).apply()
    }

    // 只在回到启动器、游戏已退出时调用。正常退出、主动重启和登录进程退出不提醒。
    fun inspect(): GameExitHint? {
        val session = LimbusGameSessionTracker.get().readLastGame(context) ?: return null
        val start = session.updatedAt
        if (start <= prefs.getLong("seen", 0L) || start > System.currentTimeMillis()) return null
        val pid = session.pid
        var reason: Int? = null
        var exitTime: Long? = null
        var memory = ""
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val exit = runCatching {
                context.getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(context.packageName, pid, 8)
                    .firstOrNull {
                        it.pid == pid && it.timestamp >= start &&
                            (it.processName == "${context.packageName}:p${session.vpid}" ||
                                it.processName == LocalContainerRuntime.GAME_PACKAGE)
                    }
            }.onFailure { PersistentDiagnosticLog.warn("GameExit", "读取游戏退出记录失败", it) }.getOrNull()
            if (exit != null) {
                reason = exit.reason
                exitTime = exit.timestamp
                memory = "status=${exit.status} pssKb=${exit.pss} rssKb=${exit.rss}"
                if (reason !in listOf(ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_ANR,
                        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE) &&
                    !(reason == ApplicationExitInfo.REASON_SIGNALED && exit.status in listOf(4, 6, 7, 8, 11))
                ) {
                    prefs.edit().putLong("seen", start).apply()
                    return null
                }
            }
        }
        val evidence = when (reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> GameExitHint.MEMORY
            ApplicationExitInfo.REASON_ANR -> GameExitHint.FROZEN
            else -> crashEvidence(pid, start, exitTime)
        }
        val hint = evidence ?: if (reason != null) GameExitHint.CRASH else return null
        if (start <= prefs.getLong("seen", 0L)) return null
        val report = "session=${Instant.ofEpochMilli(start)} pid=$pid slot=${session.vpid} " +
            "exit=${exitTime?.let(Instant::ofEpochMilli)} reason=$reason $memory " +
            "hint=$hint evidence=${evidence ?: "system-only"} ${prefs.getString("launch", "")}"
        prefs.edit().putLong("seen", start).putString("report", report).apply()
        PersistentDiagnosticLog.info("GameExit", report)
        return hint
    }

    // 只认本次游戏的异常栈，不用进程加载过的库名推断原因。旧系统也可以从 crash 缓冲区取证。
    private fun crashEvidence(pid: Int, start: Long, end: Long?): GameExitHint? = runCatching {
        val process = ProcessBuilder(
            "logcat", "-d", "-b", "crash", "-v", "epoch", "--uid=${Process.myUid()}", "-t", "350"
        ).redirectErrorStream(true).start()
        try {
            process.inputStream.bufferedReader().useLines { lines ->
                var nativeOwner: String? = null
                var hint: GameExitHint? = null
                for (line in lines) {
                    val fields = line.trimStart().split(WHITESPACE, limit = 6)
                    if (fields.size < 6) continue
                    val time = fields[0].toDoubleOrNull()?.times(1000)?.toLong() ?: continue
                    if (time < start || (end != null && kotlin.math.abs(time - end) > 30_000)) continue
                    // threadtime/epoch 都可能把短标签补齐成 "DEBUG   : pid: ..."。
                    val body = fields[5].removePrefix(":").trimStart()
                    if (fields[1] == pid.toString() && fields[4].startsWith("AndroidRuntime")) {
                        if ("FATAL EXCEPTION" in body) hint = GameExitHint.CRASH
                        if ("java.lang.OutOfMemoryError" in body) return@useLines GameExitHint.MEMORY
                    }
                    if (!fields[4].startsWith("DEBUG")) continue
                    if (body.startsWith("pid: ")) {
                        nativeOwner = fields[1].takeIf { body.startsWith("pid: $pid,") }
                        if (nativeOwner != null) hint = GameExitHint.CRASH
                    }
                    if (nativeOwner != fields[1] || !TOP_FRAME.containsMatchIn(body)) continue
                    if (GRAPHICS_LIB.containsMatchIn(body)) return@useLines GameExitHint.GRAPHICS
                    if (TRANSLATION_FRAME.containsMatchIn(body)) return@useLines GameExitHint.TRANSLATION
                }
                hint
            }
        } finally {
            process.destroy()
        }
    }.onFailure { PersistentDiagnosticLog.warn("GameExit", "读取游戏崩溃记录失败", it) }.getOrNull()

    private companion object {
        val WHITESPACE = Regex("\\s+")
        val TOP_FRAME = Regex("""^\s*#0[0-3]\s+pc\s""")
        val GRAPHICS_LIB = Regex("""/(?:vulkan[^/ ]*|libvulkan|libGLES[^/ ]*|libEGL[^/ ]*|libGSL|libadreno[^/ ]*|libmali)\.so\b""", RegexOption.IGNORE_CASE)
        val TRANSLATION_FRAME = Regex("LimbusTranslationRuntime|prepare_tmp_text|translate_managed_string|refresh_known_tmp_text_targets")
    }
}
