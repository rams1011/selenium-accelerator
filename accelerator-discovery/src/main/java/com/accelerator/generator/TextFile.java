package com.accelerator.generator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Writes the tools' reports and generated files. */
final class TextFile {

    private TextFile() {
    }

    /** Writes the text in UTF-8, creating the file's folder. */
    static void write(Path file, String text) throws IOException {
        makeFolder(file);
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    /** Creates the folder the file goes into. */
    static void makeFolder(Path file) throws IOException {
        Path folder = file.toAbsolutePath().getParent();
        if (folder != null) {
            Files.createDirectories(folder);
        }
    }
}
