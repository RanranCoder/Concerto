package com.pams.common;

/** Shared bounds for API pages backed by SQL or by a bounded in-memory slice. */
public final class PageBounds {
    private static final int MAX_SIZE = 100;
    // Hibernate passes SQL offsets as an int.
    private static final int MAX_PAGE = Integer.MAX_VALUE / MAX_SIZE + 1;

    private PageBounds() {}

    public static int page(int page) {
        return Math.clamp(page, 1, MAX_PAGE);
    }

    public static int size(int size) {
        return Math.clamp(size, 1, MAX_SIZE);
    }
}
