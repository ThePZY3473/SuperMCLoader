package net.minecraft.client.gui.screens;

import com.cutepzy.supermc.core.mod.ModInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** 菜单 UI 通用工具（由游戏类加载器加载）。 */
public final class SuperMcUiUtil {
    private SuperMcUiUtil() {
    }

    public static Path gameDir() {
        String prop = System.getProperty("supermc.gameDir");
        if (prop != null && !prop.isBlank()) {
            return Path.of(prop).toAbsolutePath().normalize();
        }
        try {
            return Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize();
        } catch (Throwable t) {
            return Path.of("").toAbsolutePath().normalize();
        }
    }

    public static String locale() {
        try {
            String code = Minecraft.getInstance().getLanguageManager().getSelected();
            if (code != null && !code.isBlank()) {
                return code;
            }
        } catch (Throwable ignored) {
        }
        return "en_us";
    }

    /** 按像素宽度截断文本，超出部分用 ... 代替。 */
    public static String trimToWidth(Font font, String text, int maxWidth) {
        if (text == null) {
            return "";
        }
        String single = text.replace("\r", "").replace("\n", " ");
        if (maxWidth <= 0) {
            return "";
        }
        if (font.width(single) <= maxWidth) {
            return single;
        }
        String dots = "...";
        int available = Math.max(0, maxWidth - font.width(dots));
        return font.plainSubstrByWidth(single, available) + dots;
    }

    /** 自动换行（支持英文按词、中文/无空格长串按字符切断）。 */
    public static List<String> wrap(String text, Font font, int maxWidth) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return lines;
        }
        int width = Math.max(20, maxWidth);
        for (String paragraph : text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            if (paragraph.isEmpty()) {
                lines.add("");
                continue;
            }
            StringBuilder current = new StringBuilder();
            String[] words = paragraph.split(" ");
            for (String word : words) {
                String candidate = current.length() == 0 ? word : current + " " + word;
                if (font.width(candidate) <= width) {
                    current = new StringBuilder(candidate);
                    continue;
                }
                if (current.length() > 0) {
                    lines.add(current.toString());
                    current = new StringBuilder();
                }
                if (font.width(word) <= width) {
                    current = new StringBuilder(word);
                    continue;
                }
                StringBuilder piece = new StringBuilder();
                for (int i = 0; i < word.length(); i++) {
                    char ch = word.charAt(i);
                    if (!piece.isEmpty() && font.width(piece.toString() + ch) > width) {
                        lines.add(piece.toString());
                        piece = new StringBuilder();
                    }
                    piece.append(ch);
                }
                current = piece;
            }
            if (current.length() > 0) {
                lines.add(current.toString());
            }
        }
        return lines;
    }

    public static void log(String message, Throwable t) {
        String line = "[SuperMCLoader/agent] " + LocalDateTime.now() + " " + message + (t == null ? "" : ": " + t);
        System.err.println(line);
        if (t != null) {
            t.printStackTrace();
        }
        try {
            Path logDir = gameDir().resolve(".superloader").resolve("logs");
            Files.createDirectories(logDir);
            String day = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
            Files.writeString(logDir.resolve("supermc-" + day + ".log"), line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }

    public static String describe(ModInfo mod) {
        return mod.name + " [" + mod.modId + "] " + mod.loader.displayName();
    }
}
