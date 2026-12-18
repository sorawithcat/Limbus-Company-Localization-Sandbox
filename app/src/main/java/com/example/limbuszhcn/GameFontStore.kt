package com.example.limbuszhcn

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.limbuszhcn.update.DefaultMultiSourceHttpTransport
import com.example.limbuszhcn.update.DownloadSession
import com.example.limbuszhcn.update.GeminiLangPackImporter
import com.example.limbuszhcn.update.LauncherSelfUpdatePolicy
import com.example.limbuszhcn.update.MultiSourceHttpRequest
import com.lody.virtual.client.LimbusFonts
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal data class GameFont(
    val name: String,
    val fileName: String,
    val url: String? = null,
    val bytes: Long = 0,
    val sample: Int? = null
)

internal data class GameFontState(
    val selected: GameFont,
    val choices: List<GameFont>,
    val packFont: Boolean,
    val downloaded: Set<GameFont>
) {
    fun label(font: GameFont): String = if (font.fileName.isEmpty() && !packFont) {
        "跟随汉化包（更纱黑体）"
    } else font.name
}

internal class GameFontStore(private val context: Context) {
    private val dir = context.filesDir.resolve("translation-cache/runtime-font")
    private val selection = dir.resolve("selected-font")
    private val pack = dir.resolve(GeminiLangPackImporter.CUSTOM_FONT_FILE_NAME)
    private val prefs = context.getSharedPreferences("limbus_settings", Context.MODE_PRIVATE)

    fun snapshot(): GameFontState {
        val active = if (selection.isFile) selection.readText() else ""
        val choices = buildList {
            add(FOLLOW)
            add(GameFont("更纱黑体 · 粗体", LimbusFonts.BOLD))
            add(GameFont("更纱黑体 · 常规", LimbusFonts.REGULAR))
            add(GameFont("思源黑体 · 中等", "SourceHanSansSC-Medium.otf",
                "https://raw.githubusercontent.com/adobe-fonts/source-han-sans/2.005R/OTF/SimplifiedChinese/SourceHanSansSC-Medium.otf",
                16_546_328, R.drawable.font_sample_sans))
            add(GameFont("霞鹜文楷 · 屏幕版", "LXGWWenKaiScreen.ttf",
                "https://github.com/lxgw/LxgwWenKai-Screen/releases/download/v1.522/LXGWWenKaiScreen.ttf",
                25_673_994, R.drawable.font_sample_wenkai))
            IMPORTS.firstOrNull { dir.resolve(it).isFile }?.let {
                add(GameFont(prefs.getString("imported_font_name", null) ?: "我的字体", it))
            }
        }
        val downloaded = choices.filterTo(mutableSetOf()) {
            it.url != null && dir.resolve(it.fileName).length() == it.bytes
        }
        return GameFontState(
            choices.firstOrNull { it.fileName == active && (it.url == null || it in downloaded) } ?: FOLLOW,
            choices, pack.length() > 100 * 1024, downloaded
        )
    }

    private fun file(font: GameFont): File = when (font.fileName) {
        "" -> if (pack.length() > 100 * 1024) pack else LimbusFonts.bundled(context, true)
        LimbusFonts.BOLD -> LimbusFonts.bundled(context, true)
        LimbusFonts.REGULAR -> LimbusFonts.bundled(context, false)
        else -> dir.resolve(font.fileName)
    }

    fun preview(font: GameFont): Typeface? = Typeface.Builder(file(font)).build()

    fun select(font: GameFont) {
        val target = file(font)
        if (font.url != null && target.length() != font.bytes) {
            val response = DefaultMultiSourceHttpTransport().execute(
                MultiSourceHttpRequest(font.url, allowRedirect = LauncherSelfUpdatePolicy::allowsAssetRedirect)
            )
            response.body.use { input ->
                check(response.statusCode == 200) { "字体下载失败（HTTP ${response.statusCode}）。" }
                install(input, font.bytes, target)
            }
        } else {
            check(preview(font) != null) { "这个字体打不开，请换一个。" }
        }
        saveChoice(font.fileName)
    }

    fun importFont(uri: Uri) {
        val name = DocumentFile.fromSingleUri(context, uri)?.name.orEmpty()
        val stream = context.contentResolver.openInputStream(uri) ?: error("打不开这个字体文件。")
        val target = stream.use { install(it, null, null) }
        saveChoice(target.name)
        prefs.edit().putString("imported_font_name", name.ifBlank { "我的字体" }).apply()
        IMPORTS.filterNot { it == target.name }.forEach { dir.resolve(it).delete() }
    }

    // 下载和导入都先写临时文件。确认能打开后才替换，避免中断时丢掉正在用的字体。
    private fun install(input: InputStream, size: Long?, destination: File?): File {
        Files.createDirectories(dir.toPath())
        val temp = dir.resolve("font-install.tmp")
        val session = DownloadSession(false, { false }) { LauncherTasks.download = it }
        try {
            session.start(temp.toPath(), size ?: 0)
            var bytes = 0L
            temp.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    bytes += n
                    require(bytes <= 64L * 1024 * 1024) { "请选择 64 MB 以内的字体。" }
                    out.write(buffer, 0, n)
                    session.report(bytes, size ?: 0)
                }
            }
            require(size == null || size == bytes) { "字体没下完整，请重试。" }
            require(bytes >= 12) { "字体文件不完整。" }
            val extension = when (DataInputStream(temp.inputStream()).use { it.readInt() }) {
                0x00010000, 0x74727565 -> "ttf"
                0x4f54544f -> "otf"
                else -> error("请选择 TTF 或 OTF 字体文件。")
            }
            check(Typeface.Builder(temp).build() != null) { "这个字体打不开，请换一个。" }
            val target = destination ?: dir.resolve("Imported.$extension")
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return target
        } finally {
            temp.delete()
            LauncherTasks.download = null
        }
    }

    // 游戏进程只读这个文件名。切换汉化包只会替换 CustomChineseFont.ttf。
    private fun saveChoice(fileName: String) {
        if (fileName.isEmpty()) {
            Files.deleteIfExists(selection.toPath())
        } else {
            val temp = dir.resolve("selected-font.tmp")
            temp.writeText(fileName)
            Files.move(temp.toPath(), selection.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
    }

    private companion object {
        val FOLLOW = GameFont("跟随汉化包", "")
        val IMPORTS = listOf("Imported.ttf", "Imported.otf")
    }
}
