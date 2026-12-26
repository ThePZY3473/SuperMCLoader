package com.cutepzy.supermc.launcher;

import com.cutepzy.supermc.core.json.MiniJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 可选的 <gameDir>/.superloader/config.json：
 * {
 *   "launcherRoot": "手动指定启动器根目录",
 *   "versionsDir": "手动指定 versions 目录",
 *   "librariesDir": "手动指定 libraries 目录"
 * }
 * 相对路径相对于 gameDir 解析。
 */
public final class SuperMcConfig {
    public final Path file;
    public final Path launcherRoot;
    public final Path versionsDir;
    public final Path librariesDir;

    private SuperMcConfig(Path file, Path launcherRoot, Path versionsDir, Path librariesDir) {
        this.file = file;
        this.launcherRoot = launcherRoot;
        this.versionsDir = versionsDir;
        this.librariesDir = librariesDir;
    }

    public static Path configFile(Path gameDir) {
        return gameDir.resolve(".superloader").resolve("config.json");
    }

    public static SuperMcConfig load(Path gameDir) {
        Path file = configFile(gameDir);
        Path launcherRoot = null;
        Path versionsDir = null;
        Path librariesDir = null;
        if (Files.isRegularFile(file)) {
            try {
                Map<String, Object> root = MiniJson.asMap(MiniJson.parse(Files.readString(file, StandardCharsets.UTF_8)));
                if (root != null) {
                    launcherRoot = resolvePath(gameDir, MiniJson.str(root, "launcherRoot", null));
                    versionsDir = resolvePath(gameDir, MiniJson.str(root, "versionsDir", null));
                    librariesDir = resolvePath(gameDir, MiniJson.str(root, "librariesDir", null));
                }
            } catch (IOException | RuntimeException ignored) {
                // 配置损坏时忽略，使用自动探测
            }
        }
        return new SuperMcConfig(file, launcherRoot, versionsDir, librariesDir);
    }

    private static Path resolvePath(Path gameDir, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        Path p = Path.of(value);
        if (!p.isAbsolute()) {
            p = gameDir.resolve(p);
        }
        return p.toAbsolutePath().normalize();
    }
}
