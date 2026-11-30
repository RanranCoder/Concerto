package com.pams.security;

/** Fixed window measured from the first counted event. */
public record RateWindow(int count, long expiresAt) {
    public static final RateWindow EMPTY = new RateWindow(0, 0);

    public RateWindow live(long now) {
        return expiresAt > now ? this : EMPTY;
    }

    public long remaining(long now) {
        return Math.max(0, expiresAt - now);
    }

    public RateWindow add(long now, long windowMillis) {
        RateWindow previous = live(now);
        return previous.count == 0 ? new RateWindow(1, now + windowMillis)
                : new RateWindow(previous.count + 1, previous.expiresAt);
    }

    static RateWindow fromRedis(long count, long ttl, long startedAt) {
        return count > 0 && ttl > 0 ? new RateWindow(Math.toIntExact(count), startedAt + ttl) : EMPTY;
    }
}
