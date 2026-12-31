package com.accelerator.discovery.heal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * {@code heal --pr}: the heals go to the page files on a branch of their own, as one commit, and become a pull
 * request for a person to review, instead of changing the files in place.
 * <ol>
 *   <li>Before: the page files (and {@code healing-history.json}) must have no uncommitted changes, so the commit
 *       holds the heals and nothing else.</li>
 *   <li>A branch ({@code --branch}, default {@code heal/<date>-<time>}) from the current one, the files healed, one
 *       commit of the page files and the healing history only.</li>
 *   <li>With a remote {@code origin}: push, then {@code gh pr create} against {@code --base} (default the branch you
 *       were on). Without GitHub's {@code gh}, the push still happens and you open the pull request.</li>
 *   <li>Back to the branch you were on: its files are as they were; the heals are on the new branch.</li>
 * </ol>
 */
final class HealPullRequest {

    private final Path repo;
    private List<String> paths;

    /**
     * @param repo  any folder in the git repository (the pages folder)
     * @param paths the files and folders the heal may change
     */
    HealPullRequest(Path repo, List<Path> paths) {
        this.repo = repo;
        this.paths = paths.stream().map(p -> p.toAbsolutePath().normalize().toString()).toList();
    }

    /** Fails unless this is a git repository whose page files have no uncommitted changes. */
    String check() throws IOException {
        Result top = run(false, "git", "rev-parse", "--show-toplevel");
        if (top.exit() != 0) {
            throw new IllegalArgumentException("--pr needs a git repository: " + repo.toAbsolutePath() + " is not in one");
        }
        Path root = real(Path.of(top.output().trim()));
        // only what is in the repository (a healing store may be elsewhere); real paths, as Windows has two spellings
        paths = paths.stream().map(p -> real(Path.of(p))).filter(p -> p.startsWith(root)).map(Path::toString).toList();
        if (paths.isEmpty()) {
            throw new IllegalArgumentException("--pr: the pages folder " + repo.toAbsolutePath() + " is not in the git repository " + root);
        }
        String dirty = status();
        if (!dirty.isBlank()) {
            throw new IllegalArgumentException("--pr: commit or stash these first, so the pull request holds only the heals:\n" + dirty);
        }
        return git("rev-parse", "--abbrev-ref", "HEAD").trim();
    }

    /** The changes of the page files and healing history, as {@code git status --short} shows them. */
    private String status() throws IOException {
        List<String> cmd = new ArrayList<>(List.of("git", "status", "--porcelain", "--"));
        cmd.addAll(paths);
        return git(cmd.toArray(String[]::new));
    }

    /**
     * Commits what the heal changed on a new branch, pushes it and opens the pull request when it can, and returns to
     * {@code from}. Returns what happened, for the console.
     */
    List<String> open(String from, String branch, String base, List<HealApplier.Change> changes) throws IOException {
        List<String> said = new ArrayList<>();
        if (status().isBlank()) {
            said.add("Nothing changed in the page files: no branch or pull request.");
            return said;
        }
        String name = branch != null ? branch
                : "heal/" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm"));
        long updated = changes.stream().filter(c -> c.outcome().startsWith("updated")).count();
        String title = "Heal " + updated + " locator(s) that stopped working";
        StringBuilder body = new StringBuilder("Elements the tests found only by a fallback locator or by their "
                + "fingerprint; `accelerator heal` made the locator that worked their primary.\n\n"
                + "| Page file | Element | Change |\n|---|---|---|\n");
        for (HealApplier.Change c : changes) {
            body.append("| ").append(c.page() == null ? "(code)" : c.page()).append(" | ").append(c.element().replace("|", "\\|"))
                    .append(" | ").append(c.outcome().replace("|", "\\|")).append(" |\n");
        }
        body.append("\nCheck each change against the application before merging.\n");

        git("checkout", "-b", name);
        try {
            List<String> add = new ArrayList<>(List.of("git", "add", "--"));
            add.addAll(paths);
            git(add.toArray(String[]::new));
            Path message = Files.createTempFile("heal-commit", ".txt");
            Files.writeString(message, title + "\n\n" + body, StandardCharsets.UTF_8);
            git("commit", "-q", "-F", message.toString());
            said.add("Committed on branch " + name + ": " + title);

            if (!git("remote").lines().map(String::trim).toList().contains("origin")) {
                said.add("No remote 'origin': push " + name + " and open a pull request yourself.");
                return said;
            }
            Result push = run(true, "git", "push", "-u", "origin", name);
            if (push.exit() != 0) {
                said.add("Push failed (" + push.output().trim() + "); the commit is on " + name + ".");
                return said;
            }
            said.add("Pushed " + name + " to origin.");
            Path bodyFile = Files.createTempFile("heal-pr", ".md");
            Files.writeString(bodyFile, body, StandardCharsets.UTF_8);
            Result pr;
            try {
                pr = run(true, "gh", "pr", "create", "--base", base, "--head", name, "--title", title, "--body-file",
                        bodyFile.toString());
            } catch (IOException e) {
                said.add("GitHub's gh isn't installed: open the pull request for " + name + " yourself.");
                return said;
            }
            said.add(pr.exit() == 0 ? "Pull request: " + pr.output().trim()
                    : "gh could not open the pull request (" + pr.output().trim() + "): open it for " + name + " yourself.");
            return said;
        } finally {
            git("checkout", "-q", from);
        }
    }

    /** The path with links and short names resolved, as far as it exists; the rest as given. */
    private static Path real(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        Path existing = abs;
        while (existing != null && !Files.exists(existing)) {
            existing = existing.getParent();
        }
        if (existing == null) {
            return abs;
        }
        try {
            return existing.toRealPath().resolve(existing.relativize(abs));
        } catch (IOException e) {
            return abs;
        }
    }

    private record Result(int exit, String output) {
    }

    private String git(String... cmd) throws IOException {
        String[] full = cmd[0].equals("git") ? cmd : prepend(cmd);
        Result r = run(false, full);
        if (r.exit() != 0) {
            throw new IOException(String.join(" ", full) + " failed: " + r.output().trim());
        }
        return r.output();
    }

    private static String[] prepend(String[] args) {
        String[] out = new String[args.length + 1];
        out[0] = "git";
        System.arraycopy(args, 0, out, 1, args.length);
        return out;
    }

    /** Runs a command in the repository; {@code network}: it may take a while (push, gh). */
    private Result run(boolean network, String... cmd) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(repo.toAbsolutePath().toFile()).redirectErrorStream(true);
        Process p = pb.start();
        try {
            p.getOutputStream().close();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(network ? 300 : 60, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return new Result(-1, cmd[0] + " " + cmd[1] + " timed out");
            }
            return new Result(p.exitValue(), out);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            return new Result(-1, "interrupted");
        }
    }
}
