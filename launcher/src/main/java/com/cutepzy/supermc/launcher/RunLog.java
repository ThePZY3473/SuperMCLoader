package com.cutepzy.supermc.launcher;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** 同时输出到控制台与 &lt;gameDir&gt;/.superloader/logs/supermc-YYYYMMDD.log（按日滚动追加）的日志器。 */
public final class RunLog implements AutoCloseable {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private final PrintWriter file;

    private RunLog(PrintWriter file) {
        this.file = file;
    }

    public static RunLog open(Path logDir, String name) {
        PrintWriter pw = null;
        try {
            Files.createDirectories(logDir);
            String day = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
            Path file = logDir.resolve("supermc-" + day + ".log");
            pw = new PrintWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND), true);
        } catch (IOException e) {
            System.err.println("无法创建日志文件: " + e.getMessage());
        }
        return new RunLog(pw);
    }

    public void info(String msg) {
        String line = "[" + LocalTime.now().format(TIME) + "] " + msg;
        System.out.println(line);
        if (file != null) {
            file.println(line);
        }
    }

    public void error(String msg, Throwable t) {
        info(msg);
        if (t != null) {
            t.printStackTrace(System.out);
            if (file != null) {
                t.printStackTrace(file);
            }
        }
    }

    @Override
    public void close() {
        if (file != null) {
            file.close();
        }
    }
}
