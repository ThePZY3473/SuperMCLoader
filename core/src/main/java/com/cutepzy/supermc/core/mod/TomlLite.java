package com.cutepzy.supermc.core.mod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 面向 FML mods.toml / neoforge.mods.toml 的轻量 TOML 读取器。
 * 只解析 SuperMCLoader 需要的部分：顶层键值、[[mods]] 区块、[[dependencies.*]] 区块。
 * 支持基本字符串、字面量字符串、多行字符串（三引号）、数组原始文本、注释。
 */
public final class TomlLite {
    private TomlLite() {
    }

    public static final class Result {
        public final Map<String, String> top = new LinkedHashMap<>();
        public final List<Map<String, String>> mods = new ArrayList<>();
        public final List<Map<String, String>> dependencies = new ArrayList<>();
    }

    public static Result parse(String text) {
        Result result = new Result();
        if (text == null) {
            return result;
        }
        int n = text.length();
        int i = 0;
        Map<String, String> current = result.top;

        while (i < n) {
            while (i < n && isWs(text.charAt(i))) {
                i++;
            }
            if (i < n && text.charAt(i) == '#') {
                while (i < n && text.charAt(i) != '\n') {
                    i++;
                }
                continue;
            }
            if (i >= n) {
                break;
            }

            char c = text.charAt(i);
            if (c == '[') {
                boolean array = i + 1 < n && text.charAt(i + 1) == '[';
                String delimiter = array ? "]]" : "]";
                int close = text.indexOf(delimiter, i + (array ? 2 : 1));
                if (close < 0) {
                    break;
                }
                String name = text.substring(i + (array ? 2 : 1), close).trim();
                i = close + delimiter.length();
                while (i < n && text.charAt(i) != '\n') {
                    i++;
                }
                if (array && (name.equals("mods") || name.startsWith("mods."))) {
                    Map<String, String> m = new LinkedHashMap<>();
                    result.mods.add(m);
                    current = m;
                } else if (array && (name.equals("dependencies") || name.startsWith("dependencies."))) {
                    Map<String, String> m = new LinkedHashMap<>();
                    result.dependencies.add(m);
                    current = m;
                } else {
                    // 其余单表/数组表（mixins、accessTransformers 等）忽略内容
                    current = new LinkedHashMap<>();
                }
                continue;
            }

            // key = value
            int eq = -1;
            for (int j = i; j < n; j++) {
                char ch = text.charAt(j);
                if (ch == '=') {
                    eq = j;
                    break;
                }
                if (ch == '\n' || ch == '#') {
                    break;
                }
            }
            if (eq < 0) {
                while (i < n && text.charAt(i) != '\n') {
                    i++;
                }
                continue;
            }
            String key = text.substring(i, eq).trim();
            i = eq + 1;
            while (i < n && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) {
                i++;
            }
            if (i >= n) {
                break;
            }

            String value;
            if (text.startsWith("\"\"\"", i)) {
                int end = text.indexOf("\"\"\"", i + 3);
                if (end < 0) {
                    value = text.substring(i + 3);
                    i = n;
                } else {
                    value = text.substring(i + 3, end);
                    i = end + 3;
                }
            } else if (text.startsWith("'''", i)) {
                int end = text.indexOf("'''", i + 3);
                if (end < 0) {
                    value = text.substring(i + 3);
                    i = n;
                } else {
                    value = text.substring(i + 3, end);
                    i = end + 3;
                }
            } else if (text.charAt(i) == '"') {
                StringBuilder sb = new StringBuilder();
                i++;
                while (i < n) {
                    char ch = text.charAt(i++);
                    if (ch == '"') {
                        break;
                    }
                    if (ch == '\\' && i < n) {
                        char e = text.charAt(i++);
                        switch (e) {
                            case 'n' -> sb.append('\n');
                            case 't' -> sb.append('\t');
                            case 'r' -> sb.append('\r');
                            case 'b' -> sb.append('\b');
                            case 'f' -> sb.append('\f');
                            case '"' -> sb.append('"');
                            case '\\' -> sb.append('\\');
                            default -> sb.append('\\').append(e);
                        }
                    } else {
                        sb.append(ch);
                    }
                }
                value = sb.toString();
            } else if (text.charAt(i) == '\'') {
                int end = text.indexOf('\'', i + 1);
                if (end < 0) {
                    value = text.substring(i + 1);
                    i = n;
                } else {
                    value = text.substring(i + 1, end);
                    i = end + 1;
                }
            } else if (text.charAt(i) == '[') {
                int j = i;
                int depth = 0;
                boolean inStr = false;
                char quote = 0;
                while (j < n) {
                    char ch = text.charAt(j);
                    if (inStr) {
                        if (ch == '\\' && quote == '"') {
                            j++;
                        } else if (ch == quote) {
                            inStr = false;
                        }
                    } else if (ch == '"' || ch == '\'') {
                        inStr = true;
                        quote = ch;
                    } else if (ch == '[') {
                        depth++;
                    } else if (ch == ']') {
                        depth--;
                        if (depth == 0) {
                            j++;
                            break;
                        }
                    }
                    j++;
                }
                value = text.substring(i, Math.min(j, n)).trim();
                i = j;
            } else {
                int j = i;
                while (j < n && text.charAt(j) != '\n') {
                    j++;
                }
                String raw = text.substring(i, j);
                int hash = raw.indexOf('#');
                if (hash >= 0) {
                    raw = raw.substring(0, hash);
                }
                value = raw.trim();
                i = j;
            }

            if (!key.isEmpty()) {
                current.put(key, value);
            }
            while (i < n && text.charAt(i) != '\n') {
                i++;
            }
        }
        return result;
    }

    private static boolean isWs(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }
}
