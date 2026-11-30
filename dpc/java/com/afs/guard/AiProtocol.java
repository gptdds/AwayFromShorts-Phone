package com.afs.guard;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** 随 APK 内置的 AI 调整协议文本。 */
final class AiProtocol {
    private static final String FILE = "ai_protocol.txt";

    private AiProtocol() {
    }

    static String read(Context c) {
        if (c == null) return fallback();
        try (InputStream in = c.getAssets().open(FILE)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            String text = out.toString("UTF-8").trim();
            return text.isEmpty() ? fallback() : text;
        } catch (Exception error) {
            return fallback();
        }
    }

    private static String fallback() {
        return T.s("真实修改受保护配置计 1 次，并按禁忌卡设置延长冻结、扣减时间限额；"
                + "升级、安装、预览和只读操作不计。");
    }
}
