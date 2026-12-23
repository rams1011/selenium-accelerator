package com.accelerator.generator;

import java.util.List;

/**
 * What one scan looks at: inside which container ({@code scope}, null for the whole page), which kinds of element,
 * at most how many, and whether to look inside iframes and open shadow roots. Built from the command line once; a
 * caller that needs another scope makes a copy with {@link #within(String)} instead of changing shared options.
 */
record ScanRequest(String scope, List<String> include, int max, boolean frames, boolean shadow, String picked,
                   boolean withRoot) {

    ScanRequest {
        include = List.copyOf(include);
    }

    ScanRequest(String scope, List<String> include, int max, boolean frames, boolean shadow) {
        this(scope, include, max, frames, shadow, null, false);
    }

    ScanRequest(String scope, List<String> include, int max) {
        this(scope, include, max, true, true);
    }

    /** What the command line asked for: --scope, --include, --max, --no-frames, --no-shadow. */
    static ScanRequest of(Options o) {
        return new ScanRequest(o.scope, o.include, o.max, !o.noFrames, !o.noShadow);
    }

    /** The same request inside another container; null scans the whole page. */
    ScanRequest within(String otherScope) {
        return new ScanRequest(otherScope, include, max, frames, shadow, picked, withRoot);
    }

    /**
     * Only the elements the person picked in --watch, marked with {@code css}: each one is kept even where a scan
     * leaves elements out (inside a table, a repeated card, plain text). No iframes or shadow roots.
     */
    ScanRequest picked(String css) {
        return new ScanRequest(null, include, max, false, false, css, false);
    }

    /** Everything inside the container {@code css}, the container itself included (a picked container). */
    ScanRequest container(String css) {
        return new ScanRequest(css, include, max, false, shadow, null, true);
    }
}
