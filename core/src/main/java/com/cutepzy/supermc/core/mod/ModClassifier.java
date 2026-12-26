package com.cutepzy.supermc.core.mod;

import com.cutepzy.supermc.core.LoaderType;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 按 jar 内容判定模组所属加载器。
 *
 * 规则（用户已确认）：
 *  - fabric.mod.json 或 quilt.mod.json → Fabric（Quilt 归 Fabric）
 *  - META-INF/neoforge.mods.toml → NeoForge
 *  - META-INF/mods.toml → 根据内容判断 Forge 或 NeoForge（含 neoforge 依赖判为 NeoForge，否则 Forge）
 *  - mcmod.info → Forge（旧版）
 *  - 同时命中多个不同加载器元数据（混合 jar）→ Unknown
 *  - 无匹配元数据 / 损坏文件 → Unknown
 */
public final class ModClassifier {
    private ModClassifier() {
    }

    public record Result(LoaderType loader, boolean validZip, Set<LoaderType> detected, String reason) {
    }

    private static final String FABRIC_JSON = "fabric.mod.json";
    private static final String QUILT_JSON = "quilt.mod.json";
    private static final String NEO_TOML = "META-INF/neoforge.mods.toml";
    private static final String FML_TOML = "META-INF/mods.toml";
    private static final String LEGACY_INFO = "mcmod.info";

    public static Result classify(Path file) {
        if (file == null) {
            return new Result(LoaderType.UNKNOWN, false, Set.of(), "文件为空");
        }
        try (ZipFile zip = new ZipFile(file.toFile())) {
            boolean hasFabric = zip.getEntry(FABRIC_JSON) != null;
            boolean hasQuilt = zip.getEntry(QUILT_JSON) != null;
            boolean hasNeo = zip.getEntry(NEO_TOML) != null;
            boolean hasFml = zip.getEntry(FML_TOML) != null;
            boolean hasLegacy = zip.getEntry(LEGACY_INFO) != null;

            Set<LoaderType> detected = EnumSet.noneOf(LoaderType.class);
            StringBuilder reason = new StringBuilder();
            if (hasFabric || hasQuilt) {
                detected.add(LoaderType.FABRIC);
                reason.append(hasFabric ? "fabric.mod.json " : "").append(hasQuilt ? "quilt.mod.json " : "");
            }
            if (hasNeo) {
                detected.add(LoaderType.NEOFORGE);
                reason.append("neoforge.mods.toml ");
            }
            if (hasFml) {
                LoaderType t = resolveFml(zip);
                detected.add(t);
                reason.append("mods.toml→").append(t.displayName()).append(' ');
            }
            if (hasLegacy) {
                detected.add(LoaderType.FORGE);
                reason.append("mcmod.info ");
            }

            if (detected.isEmpty()) {
                return new Result(LoaderType.UNKNOWN, true, Set.of(), "未找到任何加载器元数据");
            }
            if (detected.size() > 1) {
                return new Result(LoaderType.UNKNOWN, true, Collections.unmodifiableSet(detected),
                        "混合了多个加载器的元数据: " + detected + " (" + reason.toString().trim() + ")");
            }
            LoaderType loader = detected.iterator().next();
            return new Result(loader, true, Collections.unmodifiableSet(detected), reason.toString().trim());
        } catch (IOException | RuntimeException e) {
            return new Result(LoaderType.UNKNOWN, false, Set.of(), "无法读取 jar: " + e.getMessage());
        }
    }

    /** 读取 META-INF/mods.toml 内容判断是 Forge 还是 NeoForge。 */
    private static LoaderType resolveFml(ZipFile zip) {
        String content = readEntryText(zip, FML_TOML, 512 * 1024).toLowerCase();
        // NeoForge 的 mods.toml（1.20.1 等）通常包含对 neoforge 的依赖或 neoforged 命名空间
        if (content.contains("neoforge") || content.contains("neoforged")) {
            return LoaderType.NEOFORGE;
        }
        return LoaderType.FORGE;
    }

    public static String readEntryText(ZipFile zip, String name, int maxBytes) {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) {
            return "";
        }
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] data = in.readNBytes(maxBytes);
            return new String(data, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
