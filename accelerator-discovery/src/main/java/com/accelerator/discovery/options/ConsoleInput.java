package com.accelerator.discovery.options;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;

/**
 * What the person types while --watch or pick runs: each line goes to the current handler at once, and after that a
 * question can be asked. One reader for both, since a read that waits for a line can't be stopped and would take the answer.
 */
public final class ConsoleInput {

    private final boolean interactive;
    private final LinkedBlockingQueue<Optional<String>> answers = new LinkedBlockingQueue<>();
    /** Lines typed before anybody listened: a q while the browser still opens counts. */
    private final List<String> early = new ArrayList<>();
    private Consumer<String> handler;

    /** @param interactive a person can answer: false when the input is redirected (a pipeline, some IDE consoles) */
    public ConsoleInput(InputStream in, boolean interactive) {
        this.interactive = interactive;
        Thread reader = new Thread(() -> {
            try {
                BufferedReader lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                for (String line; (line = lines.readLine()) != null; ) {
                    take(line.trim());
                }
            } catch (IOException e) {
                // no console: as at its end
            }
            answers.add(Optional.empty());
        }, "console-input");
        reader.setDaemon(true);
        reader.start();
    }

    public static ConsoleInput start() {
        return new ConsoleInput(System.in, System.console() != null);
    }

    public boolean interactive() {
        return interactive;
    }

    private synchronized void take(String line) {
        if (handler == null) {
            early.add(line);
        } else {
            handler.accept(line);
        }
    }

    /** Where lines go from now on; the first one to listen also gets what was typed before. */
    public synchronized void onLine(Consumer<String> to) {
        handler = to;
        early.forEach(to);
        early.clear();
    }

    /** Shows the question and waits for a line: true for y or yes, false for anything else or when nobody can answer. */
    public boolean yes(String question) {
        if (!interactive) {
            return false;
        }
        onLine(line -> answers.add(Optional.of(line)));
        System.out.print(question + " [y/N] ");
        System.out.flush();
        try {
            String answer = answers.take().orElse("").toLowerCase(Locale.ROOT);
            return answer.equals("y") || answer.equals("yes");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
