package com.accelerator.discovery.scan;

import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a page shows now, apart from its url: its main heading and the fields on it, and a hash of its structure
 * (headings, fields, landmarks). One url can have several states: the steps of a wizard, the views of a single-page
 * app. A state is another page when its heading changed and most of the fields that were there are gone.
 *
 * @param heading the first visible h1 (else h2), "" if none
 * @param fields  the visible fields, by name, id or label
 * @param hash    the structure's hash: the same for the same state, whatever data it shows
 */
public record PageState(String heading, Set<String> fields, String hash) {

    private static final String READ = """
            const v = e => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0
              && getComputedStyle(e).visibility !== 'hidden'; };
            const text = e => (e.textContent || '').replace(/\\s+/g, ' ').trim();
            const heading = [...document.querySelectorAll('h1')].find(v) || [...document.querySelectorAll('h2')].find(v);
            const fields = [...document.querySelectorAll('input:not([type=hidden]), select, textarea')].filter(v)
              .map(f => f.name || f.id || (f.labels && f.labels[0] ? text(f.labels[0]) : '') || f.type).filter(Boolean);
            const parts = [...document.querySelectorAll('h1, h2, h3, form, main, nav, aside, [role=dialog], [role=tablist]')]
              .filter(v).map(e => e.tagName + (/^H[1-3]$/.test(e.tagName) ? ':' + text(e).replace(/\\d+/g, '#') : ''));
            const s = parts.concat(fields.slice().sort()).join('|');
            let h = 5381;
            for (let i = 0; i < s.length; i++) h = ((h << 5) + h + s.charCodeAt(i)) | 0;
            return { heading: heading ? text(heading).slice(0, 60) : '', fields, hash: (h >>> 0).toString(16) };
            """;

    /** The state of the page that is open. */
    @SuppressWarnings("unchecked")
    public static PageState of(WebDriver driver) {
        Map<String, Object> r = (Map<String, Object>) ((JavascriptExecutor) driver).executeScript(READ);
        return new PageState(String.valueOf(r.get("heading")), new HashSet<>((List<String>) r.get("fields")),
                String.valueOf(r.get("hash")));
    }

    /**
     * True if {@code after} is another state of the page rather than more of this one: a different main heading, and
     * fewer than half of this state's fields still there (an opened panel or dialog keeps them).
     */
    public boolean replacedBy(PageState after) {
        if (after.heading.isEmpty() || after.heading.equalsIgnoreCase(heading)) {
            return false;
        }
        if (fields.isEmpty()) {
            return !after.fields.isEmpty();
        }
        long kept = fields.stream().filter(after.fields::contains).count();
        return kept * 2 < fields.size();
    }
}
