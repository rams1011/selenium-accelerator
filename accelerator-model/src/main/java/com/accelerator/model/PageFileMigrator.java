package com.accelerator.model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Brings page files to the current format version by editing their text, so comments, order and quoting stay as
 * they are. Version 1 files only need the {@code schemaVersion} line: everything else they hold is valid version 2.
 */
public final class PageFileMigrator {

    private PageFileMigrator() {
    }

    /** What happened to one file. */
    public record Result(Path file, boolean changed, String note) {
    }

    /** Migrates every .yaml/.yml file in the folder. */
    public static List<Result> migrate(Path pagesDir) throws IOException {
        List<Result> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(pagesDir)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".yaml") || p.toString().endsWith(".yml")).sorted().toList()) {
                out.add(migrateFile(f));
            }
        }
        return out;
    }

    public static Result migrateFile(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        String migrated = migrate(text);
        if (migrated.equals(text)) {
            return new Result(file, false, "already version " + PageModel.CURRENT_VERSION);
        }
        Files.writeString(file, migrated, StandardCharsets.UTF_8);
        return new Result(file, true, "now version " + PageModel.CURRENT_VERSION);
    }

    /**
     * The text with {@code schemaVersion: 2} set: added before the first top-level key (after the leading comments),
     * or an older value replaced. Unchanged if it is already current.
     */
    public static String migrate(String text) {
        String nl = text.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(List.of(text.split("\r?\n", -1)));
        String line = "schemaVersion: " + PageModel.CURRENT_VERSION;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).matches("schemaVersion\s*:.*")) {
                if (lines.get(i).replaceAll("\s*#.*$", "").trim().equals(line)) {
                    return text;
                }
                lines.set(i, line);
                return String.join(nl, lines);
            }
        }
        int at = 0;
        while (at < lines.size() && (lines.get(at).isBlank() || lines.get(at).startsWith("#") || lines.get(at).equals("---"))) {
            at++;
        }
        lines.add(at, line);
        return String.join(nl, lines);
    }
}
