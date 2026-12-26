package com.cutepzy.supermc.core.mod;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 测试辅助：在临时目录生成 jar。 */
final class JarTestUtil {
    private JarTestUtil() {
    }

    static Path writeJar(Path dir, String name, Map<String, String> entries) throws IOException {
        Files.createDirectories(dir);
        Path jar = dir.resolve(name);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                ZipEntry ze = new ZipEntry(e.getKey());
                ze.setTime(0L); // 固定时间戳，保证同内容 jar 字节一致（便于去重测试）
                out.putNextEntry(ze);
                out.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return jar;
    }

    static Path writeBytes(Path dir, String name, byte[] data) throws IOException {
        Files.createDirectories(dir);
        Path file = dir.resolve(name);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            out.putNextEntry(new ZipEntry("data.bin"));
            out.write(data);
            out.closeEntry();
        }
        return file;
    }
}
