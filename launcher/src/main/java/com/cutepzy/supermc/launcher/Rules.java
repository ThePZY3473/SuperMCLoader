package com.cutepzy.supermc.launcher;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Minecraft 版本 json 的 rules 求值（OS / 架构 / 特性开关）。 */
public final class Rules {
    private Rules() {
    }

    /** 库或参数条目的 rules 列表求值：空规则默认允许。 */
    public static boolean allows(List<?> rules) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        boolean allowed = false;
        for (Object o : rules) {
            if (o instanceof Map<?, ?> m) {
                @SuppressWarnings("unchecked")
                Map<String, Object> rule = (Map<String, Object>) m;
                if (matches(rule)) {
                    allowed = "allow".equals(rule.get("action") == null ? "allow" : String.valueOf(rule.get("action")));
                }
            }
        }
        return allowed;
    }

    public static boolean matches(Map<String, Object> rule) {
        Object osObj = rule.get("os");
        if (osObj instanceof Map<?, ?> osMap) {
            Object name = osMap.get("name");
            if (name instanceof String s && !s.equalsIgnoreCase(currentOs())) {
                return false;
            }
            Object arch = osMap.get("arch");
            if (arch instanceof String s && !s.equalsIgnoreCase(currentArch())) {
                return false;
            }
            Object version = osMap.get("version");
            if (version instanceof String s && !s.isBlank()) {
                try {
                    if (!Pattern.compile(s).matcher(System.getProperty("os.version", "")).find()) {
                        return false;
                    }
                } catch (RuntimeException ignored) {
                    // 无效正则视为匹配
                }
            }
        }
        Object featuresObj = rule.get("features");
        if (featuresObj instanceof Map<?, ?> features) {
            for (Map.Entry<?, ?> e : features.entrySet()) {
                boolean expected;
                if (e.getValue() instanceof Boolean b) {
                    expected = b;
                } else {
                    expected = Boolean.parseBoolean(String.valueOf(e.getValue()));
                }
                if (featureValue(String.valueOf(e.getKey())) != expected) {
                    return false;
                }
            }
        }
        return true;
    }

    /** SuperMCLoader 委托启动时不使用这些启动特性。 */
    private static boolean featureValue(String feature) {
        return false;
    }

    public static String currentOs() {
        String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (name.contains("win")) {
            return "windows";
        }
        if (name.contains("mac") || name.contains("darwin")) {
            return "osx";
        }
        return "linux";
    }

    public static String currentArch() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            return "arm64";
        }
        if (arch.equals("x86") || arch.equals("i386") || arch.equals("i686")) {
            return "x86";
        }
        return "amd64";
    }
}
