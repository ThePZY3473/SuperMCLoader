package com.cutepzy.supermc.core.mod;

import com.cutepzy.supermc.core.LoaderType;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 扫描 <gameDir>/mods 根目录与 Forge/NeoForge/Fabric/Multi/Unknown 子目录中的模组，
 * 供模组菜单展示（含已收纳、未激活的 .jar.supermod）。
 */
public final class ModScanner {
    private ModScanner() {
    }

    public static List<ModInfo> scan(Path gameDir, String locale) {
        if (gameDir == null) {
            return new ArrayList<>();
        }
        return scanModsDir(gameDir.resolve("mods"), locale);
    }

    public static List<ModInfo> scanModsDir(Path modsDir, String locale) {
        List<ModInfo> out = new ArrayList<>();
        if (modsDir == null || !Files.isDirectory(modsDir)) {
            return out;
        }
        String loc = ModMetadataReader.normalizeLocale(locale);

        // 根目录：激活状态的 .jar（以及手工留下的 .jar.supermod）
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(modsDir)) {
            for (Path p : ds) {
                if (!Files.isRegularFile(p)) {
                    continue;
                }
                String name = p.getFileName().toString();
                if (name.endsWith(".jar")) {
                    out.add(ModMetadataReader.read(p, true, loc));
                } else if (name.endsWith(".jar" + LoaderType.SUPERMOD_SUFFIX)) {
                    out.add(ModMetadataReader.read(p, false, loc));
                }
            }
        } catch (IOException ignored) {
        }

        // 五个分类子目录（含 .jar.supermod 与可能误放的 .jar）
        for (LoaderType dirType : LoaderType.directoryOrder()) {
            Path dir = modsDir.resolve(dirType.directoryName());
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path p : ds) {
                    if (!Files.isRegularFile(p)) {
                        continue;
                    }
                    String name = p.getFileName().toString();
                    boolean active = name.endsWith(".jar");
                    if (active || name.endsWith(".jar" + LoaderType.SUPERMOD_SUFFIX)) {
                        out.add(ModMetadataReader.read(p, active, loc));
                    }
                }
            } catch (IOException ignored) {
            }
        }

        out.sort(Comparator.comparing((ModInfo m) -> m.name.toLowerCase())
                .thenComparing(m -> m.file == null ? "" : m.file.toString()));
        return out;
    }
}
