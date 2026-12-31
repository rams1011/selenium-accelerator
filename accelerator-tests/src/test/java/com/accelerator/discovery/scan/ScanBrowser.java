package com.accelerator.discovery.scan;

import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.pagefile.SinglePage;
import com.accelerator.discovery.pagefile.StartPage;
import com.accelerator.driver.DriverManager;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import com.accelerator.repository.ObjectRepository;
import org.openqa.selenium.WebDriverException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Page scans in one browser for all the tests of a class: starting Chrome takes several times as long as a scan. Does
 * what {@code generate-page --url} does once its browser is open. Only for pages the tests read: a test about the
 * command line itself, sign-in or the browser calls {@code PageGenerator#run}. The class calls {@link #close} in its
 * {@code @AfterClass}; the browser belongs to the thread, so mark it {@code @Test(singleThreaded = true)}.
 */
public final class ScanBrowser {

    private static final Map<String, PageModel> READ = new ConcurrentHashMap<>();

    private ScanBrowser() {
    }

    /** The page file of {@code url}, scanned at most once: for tests that only look at it. */
    public static PageModel page(String url, String name) throws Exception {
        PageModel known = READ.get(url);
        if (known == null) {
            known = scan(Files.createTempDirectory("scan"), url, name);
            READ.put(url, known);
        }
        return known;
    }

    /** Scans {@code url} into {@code dir}, with more options if given, and reads the page file. */
    public static PageModel scan(Path dir, String url, String name, String... more) throws Exception {
        List<String> args = new ArrayList<>(List.of("--url", url, "--name", name, "--out", dir.toString(), "--no-shots"));
        args.addAll(List.of(more));
        Options o = Options.parse(args.toArray(new String[0]));
        Path file = dir.resolve(ObjectRepository.fileName(name) + ".yaml");
        String update = System.setProperty("healing.store.update", "false");
        try {
            start();
            StartPage.open(DriverManager.getDriver(), o, null);
            SinglePage.write(DriverManager.getDriver(), o, name, file);
        } finally {
            if (update == null) {
                System.clearProperty("healing.store.update");
            } else {
                System.setProperty("healing.store.update", update);
            }
        }
        return PageFileReader.read(file.getFileName().toString(), Files.readString(file), file.toString());
    }

    /** The class's browser, with no cookies; a new one when there is none or it no longer answers. */
    public static void start() {
        if (DriverManager.hasDriver()) {
            try {
                DriverManager.getDriver().manage().deleteAllCookies();
                return;
            } catch (WebDriverException e) {
                DriverManager.quit();
            }
        }
        DriverManager.start();
    }

    public static void close() {
        READ.clear();
        DriverManager.quit();
    }
}
