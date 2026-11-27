package ua.kpi.musicplayer;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

public class ServerLogger {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static void info(String message) {
        System.out.println(format("INFO", message));
    }

    public static void warn(String message) {
        System.err.println(format("WARN", message));
    }

    public static void error(String message) {
        System.err.println(format("ERROR", message));
    }

    private static String format(String level, String message) {
        return "[" + LocalTime.now().format(TIME_FORMAT) + "] [" + level + "] " + message;
    }
}
