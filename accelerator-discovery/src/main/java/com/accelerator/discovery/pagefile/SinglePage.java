package com.accelerator.discovery.pagefile;

import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.scan.ScanRequest;
import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.repository.ObjectRepository;
import org.openqa.selenium.WebDriver;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** --url ... --name ...: one page, with the table of what was found. A crawl writes each of its pages this way. */
public final class SinglePage {

    private SinglePage() {
    }

    /**
     * Scans the current page and writes (or merges, or prints) its page file as the command line asked, with the
     * console messages of a single-page run and a crawl. Returns what was written.
     */
    public static Capture.Result write(WebDriver driver, Options o, String pageName, Path file) throws IOException {
        Capture.Result r = Capture.capture(driver, pageName, file, ScanRequest.of(o), WritePolicy.of(o));
        if (r.rowHint() != null) {
            System.out.println("Note: " + r.rowHint());
        }
        if (r.nothingNew()) {
            System.out.println("Nothing new: every scanned element is already in " + file);
            return r;
        }
        if (!r.printed()) {
            System.out.printf("Fingerprints of %d element(s) saved to %s%n", r.fingerprints(),
                    Path.of(ConfigManager.get("healing.store", "src/test/resources/fingerprints"),
                            ObjectRepository.fileName(pageName) + ".json"));
        }
        summary(file, r.elements(), o, pageName);
        return r;
    }

    private static void summary(Path file, List<ScannedElement> elements, Options o, String pageName) {
        int nameWidth = Math.max(7, elements.stream().mapToInt(e -> e.name.length()).max().orElse(7));
        System.out.println();
        System.out.printf("%-" + nameWidth + "s  %-10s  %-7s  %s%n", "Element", "Kind", "Quality", "Primary locator (+fallbacks)");
        System.out.println("-".repeat(nameWidth + 60));
        for (ScannedElement e : elements) {
            String extra = e.locators.size() > 1 ? "  (+" + (e.locators.size() - 1) + ")" : "";
            System.out.printf("%-" + nameWidth + "s  %-10s  %-7s  %s%s%n", e.name, e.kind, e.quality, e.locators.get(0), extra);
        }
        long weak = elements.stream().filter(e -> "weak".equals(e.quality)).count();
        System.out.println();
        System.out.printf("%d element(s)%s, %d with fallback locators, %d position-based (REVIEW).%n",
                elements.size(), o.merge ? " added" : "", elements.stream().filter(e -> e.locators.size() > 1).count(), weak);
        if (!o.print) {
            System.out.println("Written: " + file.toAbsolutePath());
            System.out.println("Use it in a feature with:  Given I am on the \"" + pageName + "\" page");
        }
    }
}
