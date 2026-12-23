package com.accelerator.reporting;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Counts for the whole run, written to {@code target/run-summary.json} and {@code .md} and sent to chat by
 * {@link Notifier}. Filled by the framework's TestNG listener.
 */
public final class RunSummary {

    public record Entry(String name, String detail) {
    }

    private static final RunSummary INSTANCE = new RunSummary();

    private final Instant started = Instant.now();
    private final AtomicInteger passed = new AtomicInteger();
    private final AtomicInteger failed = new AtomicInteger();
    private final AtomicInteger skipped = new AtomicInteger();
    private final List<Entry> failures = Collections.synchronizedList(new ArrayList<>());
    private final List<Entry> flaky = Collections.synchronizedList(new ArrayList<>());
    private final List<Entry> quarantined = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Integer> retries = new ConcurrentHashMap<>();

    private RunSummary() {
    }

    public static RunSummary get() {
        return INSTANCE;
    }

    /** Clears every count. Only for the framework's own tests, which start nested TestNG runs. */
    public void reset() {
        passed.set(0);
        failed.set(0);
        skipped.set(0);
        failures.clear();
        flaky.clear();
        quarantined.clear();
        retries.clear();
    }

    public void passed() {
        passed.incrementAndGet();
    }

    public void failed(String name, String message) {
        failed.incrementAndGet();
        failures.add(new Entry(name, firstLine(message)));
    }

    public void skipped() {
        skipped.incrementAndGet();
    }

    /** Passed only after being retried: a flaky test. */
    public void flaky(String name, int attempts) {
        flaky.add(new Entry(name, "passed on attempt " + attempts));
    }

    /** Failed, but quarantined: reported as skipped. */
    public void quarantined(String name, String reason, String message) {
        quarantined.add(new Entry(name, reason + ": " + firstLine(message)));
    }

    /** Records a retry of the test with this key; returns how many retries it has had. */
    public int retried(String key) {
        return retries.merge(key, 1, Integer::sum);
    }

    public int retriesOf(String key) {
        return retries.getOrDefault(key, 0);
    }

    public int getPassed() {
        return passed.get();
    }

    public int getFailed() {
        return failed.get();
    }

    public int getSkipped() {
        return skipped.get();
    }

    public int getTotal() {
        return passed.get() + failed.get() + skipped.get();
    }

    public List<Entry> getFailures() {
        return List.copyOf(failures);
    }

    public List<Entry> getFlaky() {
        return List.copyOf(flaky);
    }

    public List<Entry> getQuarantined() {
        return List.copyOf(quarantined);
    }

    /** Elements found only through a fallback or their fingerprint during this run. */
    public List<Entry> getHealed() {
        return com.accelerator.healing.HealingReport.events().stream()
                .map(e -> new Entry((e.page() == null ? "" : e.page() + " > ") + e.element(),
                        "use " + e.working() + " (" + e.method() + ")"))
                .toList();
    }

    public long getDurationSeconds() {
        return Duration.between(started, Instant.now()).toSeconds();
    }

    @JsonIgnore
    public boolean isSuccess() {
        return failed.get() == 0;
    }

    public String markdown(String title, String reportUrl) {
        StringBuilder sb = new StringBuilder();
        sb.append("## ").append(isSuccess() ? "PASSED" : "FAILED").append(": ").append(title).append("\n\n");
        sb.append(getPassed()).append(" passed, ").append(getFailed()).append(" failed, ").append(getSkipped())
                .append(" skipped, ").append(getFlaky().size()).append(" flaky, ").append(getQuarantined().size())
                .append(" quarantined failures, ").append(getHealed().size()).append(" self-healed elements (")
                .append(minutes()).append(")\n");
        section(sb, "Failed", getFailures());
        section(sb, "Flaky (passed only on retry)", getFlaky());
        section(sb, "Quarantined failures (not counted)", getQuarantined());
        section(sb, "Self-healed elements (update the page files: generate-page --heal)", getHealed());
        if (reportUrl != null && !reportUrl.isBlank()) {
            sb.append("\nReport: ").append(reportUrl).append('\n');
        }
        return sb.toString();
    }

    String minutes() {
        long s = getDurationSeconds();
        return s < 60 ? s + "s" : (s / 60) + "m " + (s % 60) + "s";
    }

    private static void section(StringBuilder sb, String heading, List<Entry> entries) {
        if (entries.isEmpty()) {
            return;
        }
        sb.append("\n### ").append(heading).append('\n');
        entries.stream().limit(25).forEach(e -> sb.append("- ").append(e.name())
                .append(e.detail() == null || e.detail().isBlank() ? "" : ": " + e.detail()).append('\n'));
        if (entries.size() > 25) {
            sb.append("- ... and ").append(entries.size() - 25).append(" more\n");
        }
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        String line = s.lines().findFirst().orElse("");
        return line.length() > 200 ? line.substring(0, 200) + "..." : line;
    }
}
