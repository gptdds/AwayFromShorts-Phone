package com.afs.guard;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 内置协议必须随 APK 打包，并覆盖计数、例外与通道。 */
final class AiProtocolTest {
    private static int checks;

    private static void ok(boolean condition, String what) {
        checks++;
        if (!condition) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        File file = new File("assets/ai_protocol.txt");
        ok(file.isFile(), "protocol asset exists");
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        ok(text.length() > 400, "protocol is substantive");
        for (String token : new String[]{
                "真实", "不计数", "禁忌", "冻结", "时间限额",
                "content://com.afs.guard.ai", "com.afs.guard.MASTER_OFF",
                "afs-command.json", "agent.md", "AGENTS.md"}) {
            ok(text.contains(token), "protocol mentions " + token);
        }
        System.out.println("AI protocol: " + checks + " checks passed");
    }
}
