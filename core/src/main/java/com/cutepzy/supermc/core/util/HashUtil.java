package com.cutepzy.supermc.core.util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 文件哈希工具（SHA-1 用于校验加载器库，SHA-256 用于冲突去重）。 */
public final class HashUtil {
    private HashUtil() {
    }

    public static String sha1(Path file) throws IOException {
        return hash(file, "SHA-1");
    }

    public static String sha256(Path file) throws IOException {
        return hash(file, "SHA-256");
    }

    public static String sha1(byte[] bytes) {
        return hash(bytes, "SHA-1");
    }

    private static String hash(Path file, String algorithm) throws IOException {
        MessageDigest md = digest(algorithm);
        byte[] buf = new byte[64 * 1024];
        try (InputStream in = Files.newInputStream(file)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
        }
        return hex(md.digest());
    }

    private static String hash(byte[] bytes, String algorithm) {
        MessageDigest md = digest(algorithm);
        md.update(bytes);
        return hex(md.digest());
    }

    private static MessageDigest digest(String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    public static boolean sameContent(Path a, Path b) {
        try {
            if (Files.size(a) != Files.size(b)) {
                return false;
            }
            return sha256(a).equals(sha256(b));
        } catch (IOException e) {
            return false;
        }
    }
}
