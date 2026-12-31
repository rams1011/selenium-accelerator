package com.accelerator.discovery.watch;

import com.accelerator.config.ConfigManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The {@code auth.*} settings a project signs in with, written to its config file ({@code generator.auth.file}) by
 * {@link SignInSetup}. A file that has {@code auth.*} settings already is never changed. Holds no password.
 */
final class SignInSettings {

    private static final Pattern AUTH_LINE = Pattern.compile("(?m)^[ \\t]*auth\\.[\\w.]+[ \\t]*[=:]");

    private SignInSettings() {
    }

    /** Where they are written; null when turned off (generator.auth.file empty). */
    static Path file() {
        String f = ConfigManager.get("generator.auth.file");
        return f == null || f.isBlank() ? null : Path.of(f);
    }

    /** The file has auth.* settings of its own. */
    static boolean present(Path file) {
        try {
            return Files.isRegularFile(file) && AUTH_LINE.matcher(Files.readString(file, StandardCharsets.ISO_8859_1)).find();
        } catch (IOException e) {
            return true;   // can't be read: nothing is written to it either
        }
    }

    /**
     * Adds the settings at the end of {@code file}, which is made when only its folder is there. False, and nothing is
     * written, when it has auth.* settings already or there is no such folder (not a test project).
     *
     * @param settings key -> value; {@code null} for a setting the person must still fill in, written as a comment
     */
    static boolean write(Path file, String title, Map<String, String> settings) throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        if (present(file) || dir == null || !Files.isDirectory(dir)) {
            return false;
        }
        // property files are Latin-1: read and written as such, so the lines that are there stay byte for byte
        String old = Files.exists(file) ? Files.readString(file, StandardCharsets.ISO_8859_1) : "";
        String eol = old.contains("\r\n") ? "\r\n" : "\n";
        StringBuilder sb = new StringBuilder(old);
        if (!old.isEmpty()) {
            sb.append(old.endsWith("\n") ? eol : eol + eol);
        }
        sb.append(text(title, unset(old, settings)).replace("\n", eol));
        Files.writeString(file, sb.toString(), StandardCharsets.ISO_8859_1);
        return true;
    }

    /** Without the settings (the test user's name) the file has already. */
    private static Map<String, String> unset(String old, Map<String, String> settings) {
        Map<String, String> out = new LinkedHashMap<>(settings);
        out.keySet().removeIf(k -> Pattern.compile("(?m)^[ \\t]*" + Pattern.quote(k) + "[ \\t]*[=:]").matcher(old).find());
        return out;
    }

    static String text(String title, Map<String, String> settings) {
        StringBuilder sb = new StringBuilder("# ").append(title).append('\n');
        settings.forEach((k, v) -> sb.append(v == null ? "# " + k + "=" : k + "=" + escape(v)).append('\n'));
        return sb.toString();
    }

    /** As a property file needs it: DOMAIN\\user, and letters outside ASCII as {@code \\uXXXX}. */
    static String escape(String value) {
        StringBuilder sb = new StringBuilder();
        for (char c : value.toCharArray()) {
            if (c == '\\' || c == ' ' && sb.isEmpty()) {
                sb.append('\\').append(c);
            } else if (c < 0x20 || c > 0x7e) {
                sb.append(String.format("\\u%04X", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
