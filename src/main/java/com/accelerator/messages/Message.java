package com.accelerator.messages;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** An email or SMS received during a test, with helpers to get a one-time code or a link out of it. */
public record Message(String id, String from, List<String> to, String subject, String text, String html, Instant received) {

    private static final Pattern HREF = Pattern.compile("href\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern URL = Pattern.compile("https?://[^\\s\"'<>)\\]]+");

    /**
     * The one-time code: the first match of {@code message.code.pattern} (default: 6 digits, or 4 to 8 with
     * {@code \b\d{4,8}\b}). The first group is used if the pattern has one. Masked in reports from now on.
     */
    public String code() {
        return code(ConfigManager.get("message.code.pattern", "\\b(\\d{6})\\b"));
    }

    public String code(String regex) {
        Matcher m = Pattern.compile(regex).matcher(subject + "\n" + plain());
        if (!m.find()) {
            throw new AssertionError("No code matching " + regex + " in the message '" + subject + "': " + abbreviate(plain()));
        }
        String code = m.groupCount() > 0 ? m.group(1) : m.group();
        SecretMasker.register(code);
        return code;
    }

    /** Every link: href targets in HTML mail, plain urls otherwise. */
    public List<String> links() {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (html != null) {
            Matcher m = HREF.matcher(html);
            while (m.find()) {
                out.add(m.group(1).replace("&amp;", "&"));
            }
        }
        Matcher m = URL.matcher(plain());
        while (m.find()) {
            out.add(m.group());
        }
        return new ArrayList<>(out);
    }

    /** The first link containing the text, e.g. "/reset-password" or "verify". */
    public String link(String containing) {
        return links().stream().filter(l -> l.contains(containing)).findFirst().orElseThrow(() ->
                new AssertionError("No link containing '" + containing + "' in '" + subject + "'. Links: " + links()));
    }

    /** The text, or the HTML without tags if the message has no text part. */
    public String plain() {
        if (text != null && !text.isBlank()) {
            return text;
        }
        return html == null ? "" : html.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ")
                .replaceAll("<[^>]+>", " ").replace("&nbsp;", " ").replace("&amp;", "&").replaceAll("\\s+", " ").trim();
    }

    private static String abbreviate(String s) {
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }
}
