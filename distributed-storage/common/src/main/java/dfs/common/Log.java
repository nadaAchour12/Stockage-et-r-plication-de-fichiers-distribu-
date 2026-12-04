package dfs.common;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** Journalisation minimaliste sur une ligne (horodatage + composant). */
public final class Log {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static volatile boolean quiet = false;

    private Log() {}

    public static void setQuiet(boolean q) { quiet = q; }

    public static void info(String component, String fmt, Object... args) {
        print("INFO ", component, fmt, args);
    }

    public static void warn(String component, String fmt, Object... args) {
        print("WARN ", component, fmt, args);
    }

    private static void print(String level, String component, String fmt, Object[] args) {
        if (quiet) return;
        String msg = args.length == 0 ? fmt : String.format(fmt, args);
        System.out.println(LocalTime.now().format(FMT) + " " + level + "[" + component + "] " + msg);
    }
}
