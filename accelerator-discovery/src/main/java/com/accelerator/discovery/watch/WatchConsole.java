package com.accelerator.discovery.watch;

import com.accelerator.discovery.options.ConsoleInput;
import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.pagefile.StartPage;
import com.accelerator.support.Text;
import org.openqa.selenium.WebDriver;

import java.io.IOException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * --watch on the command line: opens the panel and the start page, runs a {@link Watcher} step every half second, reads
 * p (pick), c (capture) and q (finish) from the console, and writes the report when the person finishes, closes the
 * browser or presses Ctrl+C.
 */
public final class WatchConsole {

    private WatchConsole() {
    }

    /** The panel, or null where there can't be one: the pages are written all the same. */
    private static PickPanel panel(WebDriver driver, Options o) throws IOException {
        try {
            return PickPanel.open(driver, o);
        } catch (IllegalArgumentException | IllegalStateException | org.openqa.selenium.WebDriverException e) {
            System.out.println("Watching without the panel (" + Text.brief(e) + ")");
            return null;
        }
    }

    /** --watch: steps every half second until q, a window is closed, or Ctrl+C. */
    public static int run(WebDriver driver, Options o, ConsoleInput console) throws IOException {
        try (PickPanel panel = panel(driver, o)) {
            Object lock = panel == null ? new Object() : panel;
            Watcher w;
            synchronized (lock) {   // the panel's questions wait until the page is there
                StartPage.open(driver, o, null);
                w = Watcher.start(driver, o);
                if (panel != null) {
                    w.with(panel);
                }
            }
            AtomicBoolean quit = new AtomicBoolean();
            System.out.println();
            System.out.println(">>> Watching. Use the application in the browser: each page you open is added to " + o.outDir);
            if (panel != null) {
                System.out.println(">>> The panel lists what was added. Pick or Capture adds anything else: Save to project puts it in the page file.");
                System.out.println(panel.whereItIs());
            }
            System.out.println(">>> Finish: close the browser, or type q and Enter here."
                    + (panel == null ? "" : " What isn't saved yet is saved then."));
            console.onLine(line -> {
                switch (line.toLowerCase(Locale.ROOT)) {
                    case "q", "quit", "exit" -> quit.set(true);
                    case "c", "capture" -> {
                        if (panel == null) {
                            w.capture();
                        } else {
                            panel.command("capture");
                        }
                    }
                    case "p", "pick" -> {
                        if (panel == null) {
                            System.out.println("  Pick needs the panel; c + Enter captures what is on screen");
                        } else {
                            panel.command("pick");
                        }
                    }
                    default -> System.out.println("  " + PickPanel.KEYS);
                }
            });
            // Ctrl+C: still write what was picked and the report, and close the browser
            Thread hook = new Thread(() -> {
                try {
                    finish(w, panel, lock);
                } catch (IOException | RuntimeException ignored) {
                    // best effort while the JVM stops
                }
                try {
                    driver.quit();
                } catch (RuntimeException ignored) {
                    // already gone
                }
                if (panel != null) {
                    panel.close();
                }
            }, "watch-shutdown");
            Runtime.getRuntime().addShutdownHook(hook);
            try {
                watch(w, panel, lock, quit);
                finish(w, panel, lock);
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

    private static void watch(Watcher w, PickPanel panel, Object lock, AtomicBoolean quit) {
        Set<String> errorsShown = new HashSet<>();
        long next = 0;
        while (!quit.get()) {
            try {
                synchronized (lock) {
                    if (System.currentTimeMillis() >= next) {
                        w.step();
                        next = System.currentTimeMillis() + 500;
                    }
                    if (panel != null) {
                        panel.step();   // more often: what is picked shows in the panel at once
                    }
                }
            } catch (WatchPage.BrowserClosed e) {
                System.out.println("The browser was closed.");
                return;
            } catch (PickPanel.Closed e) {
                System.out.println(e.getMessage());
                return;
            } catch (IOException | RuntimeException e) {
                // Anything else that goes wrong in one step ends neither the watch nor the report: say it once
                next = System.currentTimeMillis() + 500;
                String why = Text.brief(e);
                if (errorsShown.add(why)) {
                    System.out.println("  this step failed (" + why + "); still watching");
                }
            }
            try {
                w.pause(panel == null ? 500 : 150);   // a capture request wakes it at once
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static void finish(Watcher w, PickPanel panel, Object lock) throws IOException {
        synchronized (lock) {
            if (panel != null) {
                panel.saveRest();
            }
            w.finish();
        }
    }
}
