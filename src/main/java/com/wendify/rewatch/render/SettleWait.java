package com.wendify.rewatch.render;

/**
 * How long an export holds one moment for the land to be ready. New land after a turn or a cut can take many frames, so
 * the limit is generous. Should something never finish, the moments after it wait only shortly, until one is ready
 * again, so that the export still gets done.
 */
final class SettleWait {
    static final long LIMIT_MS = 20_000;
    static final long LIMIT_AFTER_GIVING_UP_MS = 3_000;
    /** One frame can take longer than the limit when it builds much land at once, so time alone does not decide. */
    static final int MIN_TRIES = 3;

    private long since;
    private int tries;
    private boolean stuck;
    private int givenUp;

    /** A new moment begins. */
    void begin(long now) {
        since = now;
        tries = 0;
    }

    /** After a frame: whether to draw the same moment once more. */
    boolean hold(boolean ready, long now) {
        if (ready) {
            stuck = false;
            return false;
        }
        if (++tries < MIN_TRIES || now - since < (stuck ? LIMIT_AFTER_GIVING_UP_MS : LIMIT_MS)) {
            return true;
        }
        stuck = true;
        givenUp++;
        return false;
    }

    /** How many moments were taken although the land was not ready. */
    int givenUp() {
        return givenUp;
    }
}
