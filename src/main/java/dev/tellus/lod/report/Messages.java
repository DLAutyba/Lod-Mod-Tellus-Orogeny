package dev.tellus.lod.report;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Warnings and errors of the game and its mods, each said once with how often it came; and all that Tellus mods say. */
final class Messages {
    private static final int MOST = 200;
    private final Map<String, int[]> seen = new LinkedHashMap<>();

    void listen() {
        AbstractAppender appender = new AbstractAppender("TellusReport", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent e) {
                String from = e.getLoggerName();
                boolean ours = from != null && from.startsWith("tellus");
                if (!ours && e.getLevel().intLevel() > Level.WARN.intLevel()) return;
                StringBuilder text = new StringBuilder("[" + e.getLevel() + "] [" + from + "] " + e.getMessage().getFormattedMessage());
                Throwable t = e.getThrown();
                // (The first lines of a failure and of what caused it say where it happened.)
                for (int depth = 0; t != null && depth < 4; depth++, t = t.getCause()) {
                    text.append("\n    ").append(depth > 0 ? "caused by " : "").append(t);
                    StackTraceElement[] at = t.getStackTrace();
                    for (int i = 0; i < Math.min(8, at.length); i++) text.append("\n        at ").append(at[i]);
                }
                add(text.toString());
            }
        };
        appender.start();
        ((Logger) LogManager.getRootLogger()).addAppender(appender);
    }

    private synchronized void add(String text) {
        int[] n = seen.get(text);
        if (n != null) n[0]++;
        else if (seen.size() < MOST) seen.put(text, new int[] {1});
    }

    synchronized List<String> lines() {
        List<String> out = new ArrayList<>();
        seen.forEach((text, n) -> out.add(n[0] > 1 ? text + "  (x" + n[0] + ")" : text));
        if (out.isEmpty()) out.add("none");
        return out;
    }
}
