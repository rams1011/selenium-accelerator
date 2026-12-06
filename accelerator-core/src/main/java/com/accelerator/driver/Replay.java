package com.accelerator.driver;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.devtools.Command;
import org.openqa.selenium.devtools.DevTools;
import org.openqa.selenium.devtools.Event;
import org.openqa.selenium.devtools.HasDevTools;
import org.openqa.selenium.json.Json;
import org.openqa.selenium.remote.Augmenter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A replay of the test for its report: what the browser showed (a screencast on Chrome and Edge, a screenshot after
 * each action on other browsers), every action with its timing and url, the requests the page made and its errors.
 * Attached as one HTML page ("Replay") to failed tests, or to every test.
 * <pre>
 *   replay=on-failure          on-failure (default) | always | off
 *   replay.max.frames=300      the most recent frames kept per browser (older ones are dropped)
 *   replay.quality=40          JPEG quality of screencast frames, 1..100
 * </pre>
 */
public final class Replay {

    private static final Logger LOG = LoggerFactory.getLogger(Replay.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<WebDriver, Recording> RECORDINGS = new ConcurrentHashMap<>();
    private static volatile String template;

    private record Frame(long t, String src) {
    }

    private record Action(String description, long start, long end, String url, String error) {
    }

    private static final class Recording {
        final Deque<Frame> frames = new ArrayDeque<>();
        final List<Action> actions = new ArrayList<>();
        final int maxFrames = ConfigManager.getInt("replay.max.frames", 300);
        DevTools devTools;   // null: screenshot after each action instead

        synchronized void add(Frame f) {
            frames.addLast(f);
            while (frames.size() > maxFrames) {
                frames.removeFirst();
            }
        }

        synchronized void add(Action a) {
            actions.add(a);
            if (actions.size() > 1000) {
                actions.remove(0);
            }
        }
    }

    private Replay() {
    }

    public static String mode() {
        return ConfigManager.get("replay", "on-failure").toLowerCase();
    }

    /** Starts recording a new browser. Called by DriverFactory. */
    static void start(WebDriver driver) {
        if ("off".equals(mode())) {
            return;
        }
        Recording rec = new Recording();
        RECORDINGS.put(driver, rec);
        try {
            WebDriver d = driver instanceof HasDevTools ? driver : new Augmenter().augment(driver);
            if (d instanceof HasDevTools hasDevTools) {
                DevTools devTools = hasDevTools.getDevTools();
                devTools.createSessionIfThereIsNotOne();
                devTools.addListener(new Event<>("Page.screencastFrame", input -> input.<Map<String, Object>>read(Json.MAP_TYPE)),
                        frame -> {
                            rec.add(new Frame(System.currentTimeMillis(), "data:image/jpeg;base64," + frame.get("data")));
                            try {
                                devTools.send(new Command<Void>("Page.screencastFrameAck", Map.of("sessionId", frame.get("sessionId"))));
                            } catch (RuntimeException ignored) {
                                // browser closing
                            }
                        });
                devTools.send(new Command<Void>("Page.startScreencast", Map.of("format", "jpeg",
                        "quality", ConfigManager.getInt("replay.quality", 40), "maxWidth", 1280, "maxHeight", 900,
                        "everyNthFrame", 1)));
                rec.devTools = devTools;
            }
        } catch (RuntimeException | LinkageError e) {
            LOG.debug("No screencast for this browser ({}); recording a screenshot per action", e.toString());
        }
    }

    /**
     * Before an action of the current browser (screenshot mode only: the state the previous action left). Taken here
     * rather than after an action: right after a click that opened a JavaScript alert, any browser command would
     * close the alert before the test could handle it. Called by SmartElement.
     */
    public static void beforeAction() {
        if (!DriverManager.hasDriver()) {
            return;
        }
        WebDriver driver = DriverManager.getDriver();
        Recording rec = RECORDINGS.get(driver);
        if (rec != null && rec.devTools == null) {
            snapshot(driver, rec);
        }
    }

    /**
     * Records an action of the current browser. Sends no command to the browser (see {@link #beforeAction()}).
     * Called by SmartElement and BasePage.
     */
    public static void action(String description, long start, long end, Throwable error) {
        if (!DriverManager.hasDriver()) {
            return;
        }
        Recording rec = RECORDINGS.get(DriverManager.getDriver());
        if (rec == null) {
            return;
        }
        rec.add(new Action(SecretMasker.mask(description), start, end, null,
                error == null ? null : SecretMasker.mask(String.valueOf(error.getMessage()).lines().findFirst().orElse(""))));
    }

    /** The replay of the current browser as a self-contained HTML page, or null if nothing was recorded. */
    public static String html(String title, String failure) {
        if (!DriverManager.hasDriver()) {
            return null;
        }
        WebDriver driver = DriverManager.getDriver();
        Recording rec = RECORDINGS.get(driver);
        if (rec == null) {
            return null;
        }
        if (rec.devTools == null) {
            snapshot(driver, rec);   // the state at the end
        } else {
            try {
                Thread.sleep(300);   // let the last screencast frame arrive
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("title", title);
        data.put("failure", failure);
        List<Frame> frames;
        synchronized (rec) {
            frames = List.copyOf(rec.frames);
            data.put("actions", List.copyOf(rec.actions));
        }
        data.put("requests", pageData(driver, "requests"));
        data.put("errors", pageData(driver, "errors"));
        try {
            // Text is masked; the images are added afterwards so masking never touches their base64 data.
            String text = SecretMasker.mask(JSON.writeValueAsString(data));
            String json = text.substring(0, text.length() - 1) + ",\"frames\":" + JSON.writeValueAsString(frames) + "}";
            return template().replace("/*DATA*/{}", json.replace("</", "<\\/"));
        } catch (IOException e) {
            LOG.warn("Could not build the replay: {}", e.getMessage());
            return null;
        }
    }

    /** Stops recording. Called when the browser closes. */
    static void release(WebDriver driver) {
        Recording rec = RECORDINGS.remove(driver);
        if (rec != null && rec.devTools != null) {
            try {
                rec.devTools.send(new Command<Void>("Page.stopScreencast", Map.of()));
                rec.devTools.clearListeners();
            } catch (RuntimeException ignored) {
                // browser already gone
            }
        }
    }

    private static void snapshot(WebDriver driver, Recording rec) {
        try {
            String png = ((TakesScreenshot) driver).getScreenshotAs(OutputType.BASE64);
            rec.add(new Frame(System.currentTimeMillis(), "data:image/png;base64," + png));
        } catch (RuntimeException ignored) {
            // alert open or browser gone
        }
    }

    private static Object pageData(WebDriver driver, String what) {
        try {
            return ((JavascriptExecutor) driver).executeScript("return window.__acc ? window.__acc." + what
                    + " : JSON.parse(sessionStorage.getItem('__acc_" + what + "') || '[]')");
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static String template() {
        String t = template;
        if (t == null) {
            try (InputStream in = Replay.class.getClassLoader().getResourceAsStream("accelerator/replay.html")) {
                if (in == null) {
                    throw new IllegalStateException("accelerator/replay.html missing from the accelerator jar");
                }
                t = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            template = t;
        }
        return t;
    }
}
