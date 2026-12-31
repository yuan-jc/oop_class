package ripple.common.delivery;

import java.util.concurrent.ThreadLocalRandom;

/** Delay until an unconfirmed attempt is eligible again. */
@FunctionalInterface
public interface RetryPolicy {
    long delayMillis(int previousAttempts);

    static RetryPolicy exponential() {
        return n -> {
            long base = 1000L << Math.min(n, 3);
            return base + ThreadLocalRandom.current().nextLong(base / 4);
        };
    }
}
