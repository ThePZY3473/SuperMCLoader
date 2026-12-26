package com.cutepzy.supermc.core.config;

import com.cutepzy.supermc.core.json.MiniJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 配置编辑器核心：按 modid 查找 config/ 下配置文件，读取键值、写回修改，尽量保留注释和格式。
 *
 * 支持格式：TOML / JSON / YAML / Properties（.properties/.cfg/.conf）。其余或解析失败的内容按 RAW 逐行编辑。
 * 写回前会创建一次备份：&lt;file&gt;.supermc.bak。
 */
public final class ConfigEditor {
    private ConfigEditor() {
    }

    public enum Format {
        TOML, JSON, YAML, PROPERTIES, RAW
    }

    public record Entry(String key, String value) {
    }

    /** 一个已读取的配置文件；entries 为当前键值快照，save 时把 edits 写回原文件。 */
    public static final class Document {
        private final Path path;
        private final Format format;
        private final String originalText;
        private final Object jsonTree;
        private final List<Entry> entries;

        private Document(Path path, Format format, String originalText, Object jsonTree, List<Entry> entries) {
            this.path = path;
            this.format = format;
            this.originalText = originalText;
            this.jsonTree = jsonTree;
            this.entries = entries;
        }

        public Path path() {
            return path;
        }

        public Format format() {
            return format;
        }

        public List<Entry> entries() {
            return entries;
        }

        public String originalText() {
            return originalText;
        }

        public void save(Map<String, String> edits) throws IOException {
            if (edits == null || edits.isEmpty()) {
                return;
            }
            String newText;
            switch (format) {
                case TOML -> newText = rewriteToml(originalText, edits);
                case YAML -> newText = rewriteYaml(originalText, edits);
                case PROPERTIES -> newText = rewriteProperties(originalText, edits);
                case JSON -> newText = rewriteJson(jsonTree, edits);
                default -> newText = rewriteRaw(originalText, edits);
            }
            backupOnce(path);
            Files.writeString(path, newText, StandardCharsets.UTF_8);
        }
    }

    // ------------------------------------------------------------------
    // 对外入口
    // ------------------------------------------------------------------

    public static Format detect(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".toml")) {
            return Format.TOML;
        }
        if (name.endsWith(".json") || name.endsWith(".json5")) {
            return Format.JSON;
        }
        if (name.endsWith(".yaml") || name.endsWith(".yml")) {
            return Format.YAML;
        }
        if (name.endsWith(".properties") || name.endsWith(".cfg") || name.endsWith(".conf")) {
            return Format.PROPERTIES;
        }
        return Format.RAW;
    }

    public static Document read(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        Format format = detect(file);
        if (format == Format.JSON) {
            try {
                Object tree = MiniJson.parse(text);
                List<Entry> entries = new ArrayList<>();
                flattenJson("", tree, entries);
                return new Document(file, Format.JSON, text, tree, entries);
            } catch (RuntimeException e) {
                // JSON 解析失败时回退为逐行编辑，避免无法修改
                format = Format.RAW;
            }
        }
        List<Entry> entries = switch (format) {
            case TOML -> parseToml(text);
            case YAML -> parseYaml(text);
            case PROPERTIES -> parseProperties(text);
            default -> parseRaw(text);
        };
        return new Document(file, format, text, null, entries);
    }

    /** 按 modid 在 config/ 下查找可能的配置文件（文件名或一级子目录名匹配 modid）。 */
    public static List<Path> findConfigFiles(Path gameDir, String modId) {
        List<Path> out = new ArrayList<>();
        if (gameDir == null || modId == null || modId.isBlank()) {
            return out;
        }
        Path configDir = gameDir.resolve("config");
        if (!Files.isDirectory(configDir)) {
            return out;
        }
        String id = modId.toLowerCase(Locale.ROOT);
        try (Stream<Path> stream = Files.walk(configDir, 2)) {
            stream.filter(Files::isRegularFile).forEach(p -> {
                String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                boolean match = name.equals(id)
                        || name.startsWith(id + ".")
                        || name.startsWith(id + "-")
                        || name.startsWith(id + "_");
                if (!match) {
                    String rel = configDir.relativize(p).toString().replace('\\', '/').toLowerCase(Locale.ROOT);
                    int slash = rel.indexOf('/');
                    if (slash > 0) {
                        String top = rel.substring(0, slash);
                        match = top.equals(id) || top.startsWith(id + "-") || top.startsWith(id + "_")
                                || top.startsWith(id + ".");
                    }
                }
                if (match) {
                    out.add(p);
                }
            });
        } catch (IOException ignored) {
        }
        out.sort((a, b) -> a.toString().compareToIgnoreCase(b.toString()));
        return out;
    }

    private static void backupOnce(Path file) throws IOException {
        Path bak = file.resolveSibling(file.getFileName().toString() + ".supermc.bak");
        if (Files.isRegularFile(file) && !Files.exists(bak)) {
            Files.copy(file, bak);
        }
    }

    // ------------------------------------------------------------------
    // 通用工具
    // ------------------------------------------------------------------

    private static String[] lines(String text) {
        return text.split("\n", -1);
    }

    private static String joinLines(String[] lines) {
        return String.join("\n", lines);
    }

    private static int indexOutsideQuotes(String s, char target) {
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == '\\' && quote == '"') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == target) {
                return i;
            }
        }
        return -1;
    }

    private static final class ValueToken {
        final int start; // 相对传入子串的起点
        final int end;
        final String display;
        final char quote;

        ValueToken(int start, int end, String display, char quote) {
            this.start = start;
            this.end = end;
            this.display = display;
            this.quote = quote;
        }
    }

    /** 解析行内值：引号字符串或到注释/行尾的非引号值。 */
    private static ValueToken parseValueToken(String rest) {
        int i = 0;
        int n = rest.length();
        while (i < n && Character.isWhitespace(rest.charAt(i))) {
            i++;
        }
        if (i >= n || rest.charAt(i) == '#') {
            return null;
        }
        char first = rest.charAt(i);
        if (first == '"' || first == '\'') {
            int start = i;
            char quote = first;
            StringBuilder sb = new StringBuilder();
            i++;
            boolean closed = false;
            while (i < n) {
                char c = rest.charAt(i);
                if (c == '\\' && quote == '"' && i + 1 < n) {
                    char e = rest.charAt(i + 1);
                    switch (e) {
                        case 'n' -> sb.append('\n');
                        case 't' -> sb.append('\t');
                        case 'r' -> sb.append('\r');
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        default -> sb.append('\\').append(e);
                    }
                    i += 2;
                    continue;
                }
                if (c == quote) {
                    closed = true;
                    i++;
                    break;
                }
                sb.append(c);
                i++;
            }
            if (!closed) {
                return null;
            }
            return new ValueToken(start, i, sb.toString(), quote);
        }
        int start = i;
        int hash = rest.indexOf('#', i);
        int end = hash >= 0 ? hash : n;
        while (end > start && Character.isWhitespace(rest.charAt(end - 1))) {
            end--;
        }
        if (end <= start) {
            return null;
        }
        return new ValueToken(start, end, rest.substring(start, end), (char) 0);
    }

    private static String formatValue(String value, char quote) {
        String v = value == null ? "" : value;
        if (quote == 0) {
            return v;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(quote);
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (quote == '"') {
                switch (c) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> sb.append(c);
                }
            } else {
                if (c == '\'') {
                    sb.append("\\'");
                } else {
                    sb.append(c);
                }
            }
        }
        sb.append(quote);
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // TOML
    // ------------------------------------------------------------------

    private static List<Entry> parseToml(String text) {
        List<Entry> entries = new ArrayList<>();
        String section = "";
        String multilineDelim = null;
        for (String line : lines(text)) {
            if (multilineDelim != null) {
                if (line.contains(multilineDelim)) {
                    multilineDelim = null;
                }
                continue;
            }
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            if (t.startsWith("[") && t.endsWith("]")) {
                String inner = t.substring(1, t.length() - 1).trim();
                if (inner.startsWith("[")) {
                    continue; // 数组表内容忽略
                }
                section = inner;
                continue;
            }
            int eq = indexOutsideQuotes(line, '=');
            if (eq < 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            if (key.isEmpty() || key.contains(" ")) {
                continue;
            }
            String rest = line.substring(eq + 1);
            String stripped = rest.stripLeading();
            if (stripped.startsWith("\"\"\"") || stripped.startsWith("'''")) {
                String delim = stripped.substring(0, 3);
                if (stripped.indexOf(delim, 3) < 0) {
                    multilineDelim = delim;
                }
                continue;
            }
            ValueToken vt = parseValueToken(rest);
            if (vt == null) {
                continue;
            }
            String fullKey = section.isEmpty() ? key : section + "." + key;
            entries.add(new Entry(fullKey, vt.display));
        }
        return entries;
    }

    private static String rewriteToml(String text, Map<String, String> edits) {
        String[] lines = lines(text);
        String section = "";
        String multilineDelim = null;
        for (int idx = 0; idx < lines.length; idx++) {
            String line = lines[idx];
            if (multilineDelim != null) {
                if (line.contains(multilineDelim)) {
                    multilineDelim = null;
                }
                continue;
            }
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            if (t.startsWith("[") && t.endsWith("]")) {
                String inner = t.substring(1, t.length() - 1).trim();
                if (!inner.startsWith("[")) {
                    section = inner;
                }
                continue;
            }
            int eq = indexOutsideQuotes(line, '=');
            if (eq < 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            if (key.isEmpty() || key.contains(" ")) {
                continue;
            }
            String rest = line.substring(eq + 1);
            String stripped = rest.stripLeading();
            if (stripped.startsWith("\"\"\"") || stripped.startsWith("'''")) {
                String delim = stripped.substring(0, 3);
                if (stripped.indexOf(delim, 3) < 0) {
                    multilineDelim = delim;
                }
                continue;
            }
            String fullKey = section.isEmpty() ? key : section + "." + key;
            String newValue = edits.get(fullKey);
            if (newValue == null) {
                continue;
            }
            ValueToken vt = parseValueToken(rest);
            if (vt == null) {
                continue;
            }
            int base = eq + 1;
            lines[idx] = line.substring(0, base + vt.start) + formatValue(newValue, vt.quote) + line.substring(base + vt.end);
        }
        return joinLines(lines);
    }

    // ------------------------------------------------------------------
    // YAML
    // ------------------------------------------------------------------

    private record YamlFrame(int indent, String key) {
    }

    private static int leadingSpaces(String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    private static List<Entry> parseYaml(String text) {
        List<Entry> entries = new ArrayList<>();
        Deque<YamlFrame> stack = new ArrayDeque<>();
        for (String line : lines(text)) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            if (t.startsWith("- ") || t.equals("-")) {
                continue; // 列表项不编辑
            }
            int indent = leadingSpaces(line);
            int colon = indexOutsideQuotes(t, ':');
            if (colon < 0) {
                continue;
            }
            String keyPart = t.substring(0, colon).trim();
            if (keyPart.isEmpty()) {
                continue;
            }
            while (!stack.isEmpty() && stack.peek().indent >= indent) {
                stack.pop();
            }
            String rest = t.substring(colon + 1);
            String restStrip = rest.stripLeading();
            if (restStrip.isEmpty() || restStrip.startsWith("#")) {
                stack.push(new YamlFrame(indent, keyPart));
                continue;
            }
            ValueToken vt = parseValueToken(rest);
            if (vt == null) {
                continue;
            }
            // 多行块标量（| / >）不纳入简单键值编辑
            if (vt.quote == 0 && (vt.display.equals("|") || vt.display.equals(">")
                    || vt.display.equals("|-") || vt.display.equals(">-") || vt.display.equals("|+") || vt.display.equals(">+"))) {
                continue;
            }
            StringBuilder full = new StringBuilder();
            List<YamlFrame> frames = new ArrayList<>(stack);
            for (int i = frames.size() - 1; i >= 0; i--) {
                full.append(frames.get(i).key).append('.');
            }
            full.append(keyPart);
            entries.add(new Entry(full.toString(), vt.display));
        }
        return entries;
    }

    private static String rewriteYaml(String text, Map<String, String> edits) {
        String[] lines = lines(text);
        Deque<YamlFrame> stack = new ArrayDeque<>();
        for (int idx = 0; idx < lines.length; idx++) {
            String line = lines[idx];
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            if (t.startsWith("- ") || t.equals("-")) {
                continue;
            }
            int indent = leadingSpaces(line);
            int colonInTrimmed = indexOutsideQuotes(t, ':');
            if (colonInTrimmed < 0) {
                continue;
            }
            int colon = indent + colonInTrimmed;
            String keyPart = t.substring(0, colonInTrimmed).trim();
            if (keyPart.isEmpty()) {
                continue;
            }
            while (!stack.isEmpty() && stack.peek().indent >= indent) {
                stack.pop();
            }
            String rest = line.substring(colon + 1);
            String restStrip = rest.stripLeading();
            if (restStrip.isEmpty() || restStrip.startsWith("#")) {
                stack.push(new YamlFrame(indent, keyPart));
                continue;
            }
            ValueToken vt = parseValueToken(rest);
            if (vt == null) {
                continue;
            }
            if (vt.quote == 0 && (vt.display.equals("|") || vt.display.equals(">")
                    || vt.display.equals("|-") || vt.display.equals(">-") || vt.display.equals("|+") || vt.display.equals(">+"))) {
                continue;
            }
            StringBuilder full = new StringBuilder();
            List<YamlFrame> frames = new ArrayList<>(stack);
            for (int i = frames.size() - 1; i >= 0; i--) {
                full.append(frames.get(i).key).append('.');
            }
            full.append(keyPart);
            String newValue = edits.get(full.toString());
            if (newValue == null) {
                continue;
            }
            int base = colon + 1;
            lines[idx] = line.substring(0, base + vt.start) + formatValue(newValue, vt.quote) + line.substring(base + vt.end);
        }
        return joinLines(lines);
    }

    // ------------------------------------------------------------------
    // Properties / cfg / conf
    // ------------------------------------------------------------------

    private static int propertiesSeparator(String line) {
        int eq = line.indexOf('=');
        int colon = line.indexOf(':');
        if (eq < 0) {
            return colon;
        }
        if (colon < 0) {
            return eq;
        }
        return Math.min(eq, colon);
    }

    private static List<Entry> parseProperties(String text) {
        List<Entry> entries = new ArrayList<>();
        for (String line : lines(text)) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("!")) {
                continue;
            }
            int sep = propertiesSeparator(line);
            if (sep <= 0) {
                continue;
            }
            String key = line.substring(0, sep).trim();
            String value = line.substring(sep + 1).trim();
            if (!key.isEmpty()) {
                entries.add(new Entry(key, value));
            }
        }
        return entries;
    }

    private static String rewriteProperties(String text, Map<String, String> edits) {
        String[] lines = lines(text);
        for (int idx = 0; idx < lines.length; idx++) {
            String line = lines[idx];
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("!")) {
                continue;
            }
            int sep = propertiesSeparator(line);
            if (sep <= 0) {
                continue;
            }
            String key = line.substring(0, sep).trim();
            String newValue = edits.get(key);
            if (newValue == null) {
                continue;
            }
            String after = line.substring(sep + 1);
            int lead = leadingSpaces(after);
            // 保留换行结尾的 \r（若原文件为 CRLF）
            String cr = after.endsWith("\r") ? "\r" : "";
            String valuePart = after.substring(lead);
            if (cr.isEmpty() && valuePart.endsWith("\r")) {
                valuePart = valuePart.substring(0, valuePart.length() - 1);
                cr = "\r";
            }
            lines[idx] = line.substring(0, sep + 1) + after.substring(0, lead)
                    + (newValue == null ? "" : newValue) + cr;
        }
        return joinLines(lines);
    }

    // ------------------------------------------------------------------
    // JSON
    // ------------------------------------------------------------------

    private static void flattenJson(String prefix, Object value, List<Entry> out) {
        if (value instanceof Map<?, ?> map) {
            if (map.isEmpty() && !prefix.isEmpty()) {
                out.add(new Entry(prefix, "{}"));
                return;
            }
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String key = prefix.isEmpty() ? String.valueOf(e.getKey()) : prefix + "." + e.getKey();
                flattenJson(key, e.getValue(), out);
            }
        } else if (value instanceof String s) {
            if (!prefix.isEmpty()) {
                out.add(new Entry(prefix, s));
            }
        } else {
            if (!prefix.isEmpty()) {
                out.add(new Entry(prefix, MiniJson.stringify(value)));
            }
        }
    }

    private static String rewriteJson(Object tree, Map<String, String> edits) {
        if (!(tree instanceof Map<?, ?>)) {
            return MiniJson.stringify(tree, true);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) tree;
        for (Map.Entry<String, String> e : edits.entrySet()) {
            String[] path = e.getKey().split("\\.", -1);
            Map<String, Object> current = root;
            boolean ok = true;
            for (int i = 0; i < path.length - 1; i++) {
                Object next = current.get(path[i]);
                if (next instanceof Map<?, ?> m) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> nm = (Map<String, Object>) m;
                    current = nm;
                } else {
                    ok = false;
                    break;
                }
            }
            if (!ok) {
                continue;
            }
            String leaf = path[path.length - 1];
            if (!current.containsKey(leaf)) {
                continue;
            }
            Object old = current.get(leaf);
            Object newVal;
            if (old instanceof String) {
                newVal = e.getValue();
            } else {
                try {
                    newVal = MiniJson.parse(e.getValue());
                } catch (RuntimeException ex) {
                    newVal = e.getValue();
                }
            }
            current.put(leaf, newVal);
        }
        return MiniJson.stringify(root, true) + "\n";
    }

    // ------------------------------------------------------------------
    // RAW
    // ------------------------------------------------------------------

    private static List<Entry> parseRaw(String text) {
        List<Entry> entries = new ArrayList<>();
        String[] lines = lines(text);
        for (int i = 0; i < lines.length; i++) {
            entries.add(new Entry("line-" + (i + 1), lines[i]));
        }
        return entries;
    }

    private static String rewriteRaw(String text, Map<String, String> edits) {
        String[] lines = lines(text);
        for (Map.Entry<String, String> e : edits.entrySet()) {
            String key = e.getKey();
            if (!key.startsWith("line-")) {
                continue;
            }
            int n;
            try {
                n = Integer.parseInt(key.substring(5));
            } catch (NumberFormatException ex) {
                continue;
            }
            if (n >= 1 && n <= lines.length) {
                lines[n - 1] = e.getValue() == null ? "" : e.getValue();
            }
        }
        return joinLines(lines);
    }
}
