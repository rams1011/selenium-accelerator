package com.accelerator.generator;

import org.openqa.selenium.WebDriver;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * --watch on the command line: runs a {@link Watcher} step every half second, reads c (capture) and q (finish) from
 * the console, and writes the report when the person finishes, closes the browser or presses Ctrl+C.
 */
final class WatchConsole {

    private WatchConsole() {
    }

    /** --watch: steps every half second until q, the browser is closed, or Ctrl+C. */
    static int run(WebDriver driver, Options o) throws IOException {
        Watcher w = Watcher.start(driver, o);
        Set<String> errorsShown = new HashSet<>();
        AtomicBoolean quit = new AtomicBoolean();
        System.out.println();
        if (o.pick) {
            System.out.println(">>> Go to a page, click Pick (bottom right), click the elements you want, then Add. Only those are added to "
                    + o.outDir);
            System.out.println(">>> Shift+click takes everything in a form or section. Finish: close the browser, or type q and Enter here.");
        } else {
            System.out.println(">>> Watching. Use the application in the browser: each page you open is added to " + o.outDir);
            System.out.println(">>> A dialog, tab or panel: click Capture (bottom right), press Alt+Shift+C, or type c and Enter here.");
            System.out.println(">>> Only some elements: click Pick, press Alt+Shift+P, or type p and Enter here; then click them and press Enter.");
            System.out.println(">>> Finish: type q and Enter here, or close the browser.");
        }
        Thread input = new Thread(() -> {
            try {
                BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
                for (String line; (line = in.readLine()) != null; ) {
                    String c = line.trim().toLowerCase();
                    if (c.equals("q") || c.equals("quit") || c.equals("exit")) {
                        quit.set(true);
                        return;
                    }
                    if (c.equals("c") || c.equals("capture")) {
                        w.capture();
                    } else if (c.equals("p") || c.equals("pick")) {
                        w.pick();
                    } else {
                        System.out.println("  " + (o.pick ? "" : "c + Enter: capture what is on screen; ") + "p + Enter: pick elements; q + Enter: finish");
                    }
                }
            } catch (IOException ignored) {
                // no console: finish by closing the browser
            }
        }, "watch-input");
        input.setDaemon(true);
        input.start();
        // Ctrl+C: still write the report and close the browser
        Thread hook = new Thread(() -> {
            try {
                w.finish();
            } catch (IOException | RuntimeException ignored) {
                // best effort while the JVM stops
            }
            try {
                driver.quit();
            } catch (RuntimeException ignored) {
                // already gone
            }
        }, "watch-shutdown");
        Runtime.getRuntime().addShutdownHook(hook);
        try {
            while (!quit.get()) {
                try {
                    w.step();
                } catch (WatchPage.BrowserClosed e) {
                    System.out.println("The browser was closed.");
                    break;
                } catch (RuntimeException e) {
                    // Anything else that goes wrong in one step ends neither the watch nor the report: say it once
                    String why = Cli.brief(e);
                    if (errorsShown.add(why)) {
                        System.out.println("  this step failed (" + why + "); still watching");
                    }
                }
                try {
                    w.pause(500);   // a capture request wakes it at once
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            w.finish();
            return 0;
        } finally {
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException ignored) {
                // the JVM is already stopping
            }
        }
    }
}
