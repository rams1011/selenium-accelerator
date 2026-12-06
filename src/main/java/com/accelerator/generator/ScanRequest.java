package com.accelerator.generator;

import java.util.List;

/**
 * What one scan looks at: inside which container ({@code scope}, null for the whole page), which kinds of element,
 * and at most how many. Built from the command line once; a caller that needs another scope makes a copy with
 * {@link #within(String)} instead of changing shared options.
 */
record ScanRequest(String scope, List<String> include, int max) {

    ScanRequest {
        include = List.copyOf(include);
    }

    /** What the command line asked for: --scope, --include, --max. */
    static ScanRequest of(Options o) {
        return new ScanRequest(o.scope, o.include, o.max);
    }

    /** The same request inside another container; null scans the whole page. */
    ScanRequest within(String otherScope) {
        return new ScanRequest(otherScope, include, max);
    }
}
