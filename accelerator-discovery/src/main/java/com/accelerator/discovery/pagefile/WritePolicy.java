package com.accelerator.discovery.pagefile;

import com.accelerator.discovery.options.Options;

/**
 * What a capture does with an existing page file: {@code merge} adds only the elements not in it yet (keeping the
 * person's edits), otherwise the file is written anew; {@code print} shows the result in the console instead of
 * writing it.
 */
public record WritePolicy(boolean merge, boolean print) {

    /** What the command line asked for: --merge, --print. */
    public static WritePolicy of(Options o) {
        return new WritePolicy(o.merge, o.print);
    }

    /** The same policy, merging or not. */
    public WritePolicy merging(boolean add) {
        return new WritePolicy(add, print);
    }
}
