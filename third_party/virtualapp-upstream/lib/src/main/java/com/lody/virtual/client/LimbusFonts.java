package com.lody.virtual.client;

import android.content.Context;
import android.util.Log;

import org.tukaani.xz.XZInputStream;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** 启动器预览和游戏进程共用同一份内置字体。 */
public final class LimbusFonts {
    public static final String REGULAR = "ChineseFont-6541a94a.ttf";
    public static final String BOLD = "ChineseFontBold-a56a06f1.ttf";

    private LimbusFonts() {}

    static void prepare(Context context) {
        for (boolean bold : new boolean[]{false, true}) {
            try {
                bundled(context, bold);
            } catch (IOException e) {
                Log.w("LimbusVA", "Unable to prepare bundled font, bold=" + bold, e);
            }
        }
    }

    public static synchronized File bundled(Context context, boolean bold) throws IOException {
        File directory = new File(context.getFilesDir(), "translation-cache/runtime-font");
        File font = new File(directory, bold ? BOLD : REGULAR);
        long size = bold ? 23870096L : 24047784L;
        if (font.isFile() && font.length() == size) return font;

        Files.createDirectories(directory.toPath());
        String asset = bold ? "runtime/ChineseFontBold.ttf.xz" : "runtime/ChineseFont.ttf.xz";
        File temp = File.createTempFile("bundled-", ".tmp", directory);
        try {
            try (InputStream compressed = context.getAssets().open(asset);
                 InputStream input = new XZInputStream(compressed);
                 FileOutputStream output = new FileOutputStream(temp)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                output.getFD().sync();
            }
            if (temp.length() != size) throw new IOException("内置字体不完整。");
            Files.move(temp.toPath(), font.toPath(), StandardCopyOption.ATOMIC_MOVE);
            return font;
        } finally {
            temp.delete();
        }
    }
}
