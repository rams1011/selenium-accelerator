package com.accelerator.discovery.scan;

import com.accelerator.discovery.options.Options;
import java.util.List;

/**
 * What one scan looks at: inside which container ({@code scope}, null for the whole page), which kinds of element,
 * at most how many, and whether to look inside iframes and open shadow roots. Built from the command line once; a
 * caller that needs another scope makes a copy with {@link #within(String)} instead of changing shared options.
 */
public record ScanRequest(String scope, List<String> include, int max, boolean frames, boolean shadow, String picked) {

    public ScanRequest {
        include = List.copyOf(include);
    }

    public ScanRequest(String scope, List<String> include, int max, boolean frames, boolean shadow) {
        this(scope, include, max, frames, shadow, null);
    }

    public ScanRequest(String scope, List<String> include, int max) {
        this(scope, include, max, true, true);
    }

    /** What the command line asked for: --scope, --include, --max, --no-frames, --no-shadow. */
    public static ScanRequest of(Options o) {
        return new ScanRequest(o.scope, o.include, o.max, !o.noFrames, !o.noShadow);
    }

    /** The same request inside another container; null scans the whole page. */
    public ScanRequest within(String otherScope) {
        return new ScanRequest(otherScope, include, max, frames, shadow, picked);
    }

    /**
     * Only the elements marked with {@code css}: each one is kept even where a scan
     * leaves elements out (inside a table, a repeated card, plain text). No iframes or shadow roots.
     */
    public ScanRequest picked(String css) {
        return new ScanRequest(null, include, max, false, false, css);
    }
}
