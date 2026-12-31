package dev.tellus.lod.report;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Takes out of the lines what tells who the player is or lets someone in: the user's folder and name, tokens, addresses. */
final class Scrub {
    private static final Pattern IP = Pattern.compile("(?<!Java )\\b\\d{1,3}(\\.\\d{1,3}){3}\\b");
    private static final Pattern TOKEN = Pattern.compile("(?i)(access_?token|session_?id|--uuid|--username|--xuid|--clientId)([\\s=:\"']+)\\S+");
    private static final Pattern JWT = Pattern.compile("eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]+");
    private static final Pattern HOME = Pattern.compile("(?i)([A-Z]:\\\\Users\\\\|/home/|/Users/)[^\\\\/\\s\"']+");

    private Scrub() {}

    static List<String> clean(List<String> lines) {
        return clean(lines, System.getProperty("user.name"), System.getProperty("user.home"));
    }

    static List<String> clean(List<String> lines, String user, String home) {
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (home != null && home.length() > 3) line = line.replace(home, "<home>");
            line = HOME.matcher(line).replaceAll("$1<user>");
            if (user != null && user.length() > 2) line = line.replaceAll("(?i)\\b" + Pattern.quote(user) + "\\b", "<user>");
            line = TOKEN.matcher(line).replaceAll("$1$2<hidden>");
            line = JWT.matcher(line).replaceAll("<hidden>");
            line = IP.matcher(line).replaceAll("<address>");
            out.add(line);
        }
        return out;
    }
}
