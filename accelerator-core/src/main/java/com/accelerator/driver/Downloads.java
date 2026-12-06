package com.accelerator.driver;

import com.accelerator.config.ConfigManager;
import org.openqa.selenium.HasDownloads;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.support.ui.FluentWait;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Files the browser downloads. Each browser gets its own folder under {@code target/downloads}, so parallel tests
 * never see each other's files. On a Selenium Grid the files stay on the node; they are copied here when
 * {@link #waitFor} finds them (Grid nodes need {@code --enable-managed-downloads true}).
 * <pre>
 *   page.exportButton.click();
 *   Path csv = Downloads.waitFor("orders-*.csv");
 *   List&lt;Map&lt;String, Object&gt;&gt; rows = DataSource.rows(csv.toString());
 * </pre>
 */
public final class Downloads {

    private static final Map<WebDriver, Folder> FOLDERS = new ConcurrentHashMap<>();
    private static final List<String> PARTIAL = List.of(".crdownload", ".part", ".tmp", ".download");

    private record Folder(Path path, boolean remote) {
    }

    private Downloads() {
    }

    /** Waits up to {@code timeout.download} seconds (default 30) for a finished file matching the glob. */
    public static Path waitFor(String glob) {
        return waitFor(glob, Duration.ofSeconds(ConfigManager.getInt("timeout.download", 30)));
    }

    public static Path waitFor(String glob, Duration timeout) {
        WebDriver driver = DriverManager.getDriver();
        Folder folder = folder(driver);
        PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + glob);
        return new FluentWait<>(folder)
                .withTimeout(timeout)
                .pollingEvery(Duration.ofMillis(500))
                .withMessage(() -> "no downloaded file matching '" + glob + "' in " + folder.path()
                        + (folder.remote() ? " (Grid node: is --enable-managed-downloads set?)" : "")
                        + "; found: " + names(driver, folder))
                .until(f -> f.remote() ? fetchRemote(driver, f, matcher) : findLocal(f, matcher));
    }

    /** This browser's downloads folder (local runs; on a Grid, files appear here once fetched). */
    public static Path dir() {
        return folder(DriverManager.getDriver()).path();
    }

    // ------------------------------------------------------------------ framework

    static Path newFolder() {
        Path dir = Path.of(ConfigManager.get("downloads.dir", "target/downloads"), UUID.randomUUID().toString());
        try {
            return Files.createDirectories(dir).toAbsolutePath();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not create the downloads folder " + dir, e);
        }
    }

    static void register(WebDriver driver, Path dir, boolean remote) {
        FOLDERS.put(driver, new Folder(dir, remote));
    }

    static void release(WebDriver driver) {
        FOLDERS.remove(driver);
    }

    private static Folder folder(WebDriver driver) {
        Folder f = FOLDERS.get(driver);
        if (f == null) {
            throw new IllegalStateException("This browser was not started by DriverFactory, so it has no downloads folder");
        }
        return f;
    }

    private static Path findLocal(Folder f, PathMatcher matcher) {
        try (Stream<Path> files = Files.list(f.path())) {
            Optional<Path> match = files
                    .filter(p -> matcher.matches(p.getFileName()))
                    .filter(p -> PARTIAL.stream().noneMatch(s -> p.getFileName().toString().endsWith(s)))
                    .max(Comparator.comparingLong(p -> p.toFile().lastModified()));
            // A file that is still being written changes size between two polls.
            if (match.isPresent()) {
                long size = Files.size(match.get());
                Thread.sleep(300);
                if (size > 0 && size == Files.size(match.get())) {
                    return match.get();
                }
            }
            return null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static Path fetchRemote(WebDriver driver, Folder f, PathMatcher matcher) {
        HasDownloads remote = (HasDownloads) driver;
        for (String name : remote.getDownloadableFiles()) {
            if (matcher.matches(Path.of(name)) && PARTIAL.stream().noneMatch(name::endsWith)) {
                try {
                    remote.downloadFile(name, f.path());
                } catch (IOException e) {
                    throw new UncheckedIOException("Could not copy " + name + " from the Grid node", e);
                }
                return f.path().resolve(name);
            }
        }
        return null;
    }

    private static String names(WebDriver driver, Folder f) {
        try {
            if (f.remote()) {
                return String.valueOf(((HasDownloads) driver).getDownloadableFiles());
            }
            try (Stream<Path> files = Files.list(f.path())) {
                return files.map(p -> p.getFileName().toString()).toList().toString();
            }
        } catch (Exception e) {
            return "?";
        }
    }
}
