package com.cutepzy.supermc.core.mod;

import com.cutepzy.supermc.core.LoaderType;
import com.cutepzy.supermc.core.json.MiniJson;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 读取三类加载器模组元数据：图标、名称、描述、版本、作者，并按语言文件本地化。
 * 本地化回退顺序：目标语言 -> en_us -> 元数据原文。
 *
 * 本地化键（尽力而为）：
 *  - Fabric/ModMenu 约定：modmenu.nameTranslation.&lt;id&gt; / modmenu.descriptionTranslation.&lt;id&gt;
 *  - 通用回退：mod.&lt;id&gt;.displayName / mod.&lt;id&gt;.description
 */
public final class ModMetadataReader {
    private ModMetadataReader() {
    }

    private static final String FABRIC_JSON = "fabric.mod.json";
    private static final String QUILT_JSON = "quilt.mod.json";
    private static final String NEO_TOML = "META-INF/neoforge.mods.toml";
    private static final String FML_TOML = "META-INF/mods.toml";
    private static final String LEGACY_INFO = "mcmod.info";

    public static ModInfo read(Path file, boolean active, String locale) {
        String loc = normalizeLocale(locale);
        ModClassifier.Result cls = ModClassifier.classify(file);
        ModInfo info = readInternal(file, cls, active, loc);
        // 多加载器模组（loader=Multi）需要保留 ModClassifier 识别出的支持加载器集合
        return info.withSupportedLoaders(cls.detected());
    }

    private static ModInfo readInternal(Path file, ModClassifier.Result cls, boolean active, String loc) {
        LoaderType loader = cls.loader();
        if (!cls.validZip()) {
            return fallback(file, loader, active, false, cls.reason());
        }
        try (ZipFile zip = new ZipFile(file.toFile())) {
            if (zip.getEntry(FABRIC_JSON) != null) {
                return readFabric(zip, file, loader, active, loc, FABRIC_JSON);
            }
            if (zip.getEntry(QUILT_JSON) != null) {
                return readFabric(zip, file, loader, active, loc, QUILT_JSON);
            }
            if (zip.getEntry(NEO_TOML) != null) {
                return readFml(zip, NEO_TOML, file, loader, active, loc, "neoforge.mods.toml");
            }
            if (zip.getEntry(FML_TOML) != null) {
                return readFml(zip, FML_TOML, file, loader, active, loc, "mods.toml");
            }
            if (zip.getEntry(LEGACY_INFO) != null) {
                return readLegacy(zip, file, loader, active, loc);
            }
            return fallback(file, loader, active, false, "未找到可解析的元数据");
        } catch (IOException | RuntimeException e) {
            return fallback(file, loader, active, false, "解析元数据失败: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Fabric / Quilt
    // ------------------------------------------------------------------

    private static ModInfo readFabric(ZipFile zip, Path file, LoaderType loader, boolean active,
                                      String locale, String metadataEntry) {
        try {
            String text = ModClassifier.readEntryText(zip, metadataEntry, 1024 * 1024);
            Map<String, Object> root = MiniJson.asMap(MiniJson.parse(text));
            if (root == null) {
                return fallback(file, loader, active, false, "元数据不是 JSON 对象");
            }
            String id = MiniJson.str(root, "id", stripName(file));
            String name = MiniJson.str(root, "name", id);
            String description = MiniJson.str(root, "description", "");
            String version = MiniJson.str(root, "version", "?");
            String authors = joinAuthors(root.get("authors"));

            String icon = null;
            Object iconObj = root.get("icon");
            if (iconObj instanceof String s) {
                icon = s;
            } else if (iconObj instanceof Map<?, ?> m && !m.isEmpty()) {
                // 形如 {"64": "assets/x/icon_64.png"}，取最大尺寸
                long best = -1;
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    long size;
                    try {
                        size = Long.parseLong(String.valueOf(e.getKey()));
                    } catch (NumberFormatException ex) {
                        size = 0;
                    }
                    if (size > best && e.getValue() instanceof String s && !s.isBlank()) {
                        best = size;
                        icon = s;
                    }
                }
            }
            if (icon != null && zip.getEntry(icon) == null) {
                icon = null;
            }

            Map<String, String> lang = loadLang(zip, id, locale);
            String localizedName = firstNonBlank(lang.get("modmenu.nameTranslation." + id),
                    lang.get("mod." + id + ".displayName"), name);
            String localizedDesc = firstNonBlank(lang.get("modmenu.descriptionTranslation." + id),
                    lang.get("mod." + id + ".description"), description);

            return new ModInfo(id, localizedName, localizedDesc, version, authors, icon, loader,
                    file, active, true, "fabric.mod.json");
        } catch (Exception e) {
            return fallback(file, loader, active, false, "解析 fabric/quilt 元数据失败: " + e.getMessage());
        }
    }

    private static String joinAuthors(Object authorsObj) {
        List<String> names = new ArrayList<>();
        if (authorsObj instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof String s) {
                    names.add(s);
                } else if (o instanceof Map<?, ?> m) {
                    Object n = m.get("name");
                    if (n instanceof String s && !s.isBlank()) {
                        names.add(s);
                    }
                }
            }
        } else if (authorsObj instanceof String s) {
            names.add(s);
        }
        return String.join(", ", names);
    }

    // ------------------------------------------------------------------
    // Forge / NeoForge
    // ------------------------------------------------------------------

    private static ModInfo readFml(ZipFile zip, String entryName, Path file, LoaderType loader,
                                   boolean active, String locale, String label) {
        try {
            String text = ModClassifier.readEntryText(zip, entryName, 2 * 1024 * 1024);
            TomlLite.Result toml = TomlLite.parse(text);
            Map<String, String> mod = toml.mods.isEmpty() ? toml.top : toml.mods.get(0);

            String id = firstNonBlank(mod.get("modId"), mod.get("modid"), stripName(file));
            String name = firstNonBlank(mod.get("displayName"), id);
            String description = firstNonBlank(mod.get("description"), "");
            String version = firstNonBlank(mod.get("version"), "?");
            if (version.contains("${file.jarVersion}")) {
                version = version.replace("${file.jarVersion}", manifestVersion(zip));
            }
            String authors = firstNonBlank(mod.get("authors"), "");

            // NeoForge 26.2+：iconFile 作为列表图标，bannerFile/logoFile 作为横幅；Forge：logoFile
            String icon = null;
            String[] candidates = {mod.get("iconFile"), mod.get("logoFile"), mod.get("bannerFile")};
            for (String c : candidates) {
                if (c != null && !c.isBlank() && zip.getEntry(c) != null) {
                    icon = c;
                    break;
                }
            }

            Map<String, String> lang = loadLang(zip, id, locale);
            String localizedName = firstNonBlank(lang.get("modmenu.nameTranslation." + id),
                    lang.get("mod." + id + ".displayName"), name);
            String localizedDesc = firstNonBlank(lang.get("modmenu.descriptionTranslation." + id),
                    lang.get("mod." + id + ".description"), description);

            String reason = label + (toml.mods.isEmpty() ? " (无 [[mods]] 区块，使用顶层键)" : "");
            return new ModInfo(id, localizedName, localizedDesc, version, authors, icon, loader,
                    file, active, true, reason);
        } catch (Exception e) {
            return fallback(file, loader, active, false, "解析 " + label + " 失败: " + e.getMessage());
        }
    }

    private static String manifestVersion(ZipFile zip) {
        ZipEntry me = zip.getEntry("META-INF/MANIFEST.MF");
        if (me == null) {
            return "NONE";
        }
        try (InputStream in = zip.getInputStream(me)) {
            String text = new String(in.readNBytes(256 * 1024), StandardCharsets.UTF_8);
            String[] lines = text.split("\\r?\\n");
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].startsWith("Implementation-Version:")) {
                    String v = lines[i].substring("Implementation-Version:".length()).trim();
                    // 处理 manifest 折行（续行以空格开头）
                    while (i + 1 < lines.length && lines[i + 1].startsWith(" ")) {
                        v += lines[i + 1].substring(1);
                        i++;
                    }
                    return v.isBlank() ? "NONE" : v;
                }
            }
        } catch (IOException ignored) {
        }
        return "NONE";
    }

    // ------------------------------------------------------------------
    // 旧版 Forge mcmod.info
    // ------------------------------------------------------------------

    private static ModInfo readLegacy(ZipFile zip, Path file, LoaderType loader, boolean active, String locale) {
        try {
            String text = ModClassifier.readEntryText(zip, LEGACY_INFO, 1024 * 1024);
            Object rootObj = MiniJson.parse(text);
            Map<String, Object> root = MiniJson.asMap(rootObj);
            Map<String, Object> mod = null;
            if (root != null) {
                Object listObj = root.get("modList");
                if (listObj instanceof List<?> list && !list.isEmpty()) {
                    mod = MiniJson.asMap(list.get(0));
                }
                if (mod == null) {
                    mod = root;
                }
            } else if (rootObj instanceof List<?> list && !list.isEmpty()) {
                mod = MiniJson.asMap(list.get(0));
            }
            if (mod == null) {
                return fallback(file, loader, active, false, "mcmod.info 为空");
            }
            String id = MiniJson.str(mod, "modid", MiniJson.str(mod, "modId", stripName(file)));
            String name = MiniJson.str(mod, "name", id);
            String desc = MiniJson.str(mod, "description", "");
            String version = MiniJson.str(mod, "version", "?");
            String authors = joinAuthors(mod.get("authorList") != null ? mod.get("authorList") : mod.get("authors"));
            String logo = MiniJson.str(mod, "logoFile", null);
            if (logo != null && (logo.isBlank() || zip.getEntry(logo) == null)) {
                logo = null;
            }
            Map<String, String> lang = loadLang(zip, id, locale);
            String localizedName = firstNonBlank(lang.get("modmenu.nameTranslation." + id),
                    lang.get("mod." + id + ".displayName"), name);
            String localizedDesc = firstNonBlank(lang.get("modmenu.descriptionTranslation." + id),
                    lang.get("mod." + id + ".description"), desc);
            return new ModInfo(id, localizedName, localizedDesc, version, authors, logo, loader,
                    file, active, true, "mcmod.info");
        } catch (Exception e) {
            return fallback(file, loader, active, false, "解析 mcmod.info 失败: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // 语言文件与回退
    // ------------------------------------------------------------------

    private static Map<String, String> loadLang(ZipFile zip, String modId, String locale) {
        Map<String, String> result = new LinkedHashMap<>();
        // 先读英文回退，再读目标语言覆盖
        readLangFile(zip, modId, "en_us", result);
        if (!locale.equals("en_us")) {
            readLangFile(zip, modId, locale, result);
        }
        return result;
    }

    private static void readLangFile(ZipFile zip, String modId, String locale, Map<String, String> out) {
        String entryName = "assets/" + modId + "/lang/" + locale + ".json";
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) {
            return;
        }
        try (InputStream in = zip.getInputStream(entry)) {
            String text = new String(in.readNBytes(2 * 1024 * 1024), StandardCharsets.UTF_8);
            Map<String, Object> map = MiniJson.asMap(MiniJson.parse(text));
            if (map != null) {
                for (Map.Entry<String, Object> e : map.entrySet()) {
                    if (e.getValue() instanceof String s) {
                        out.put(e.getKey(), s);
                    }
                }
            }
        } catch (Exception ignored) {
            // 语言文件损坏时忽略，继续使用回退
        }
    }

    private static ModInfo fallback(Path file, LoaderType loader, boolean active, boolean parsed, String reason) {
        String base = stripName(file);
        return new ModInfo(base, base, "", "?", "", null, loader, file, active, parsed, reason);
    }

    private static String stripName(Path file) {
        if (file == null) {
            return "unknown";
        }
        String n = file.getFileName().toString();
        if (n.endsWith(LoaderType.SUPERMOD_SUFFIX)) {
            n = n.substring(0, n.length() - LoaderType.SUPERMOD_SUFFIX.length());
        }
        if (n.endsWith(".jar")) {
            n = n.substring(0, n.length() - 4);
        }
        return n.isBlank() ? "unknown" : n;
    }

    public static String normalizeLocale(String locale) {
        if (locale == null || locale.isBlank()) {
            return "en_us";
        }
        return locale.toLowerCase().replace('-', '_');
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
    }

    /** 读取 jar 内图标字节（供游戏内菜单渲染，最大 2MB）。 */
    public static byte[] readIconBytes(Path file, String iconPath) {
        if (file == null || iconPath == null || iconPath.isBlank()) {
            return null;
        }
        try (ZipFile zip = new ZipFile(file.toFile())) {
            ZipEntry entry = zip.getEntry(iconPath);
            if (entry == null) {
                return null;
            }
            try (InputStream in = zip.getInputStream(entry)) {
                return in.readNBytes(2 * 1024 * 1024);
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
