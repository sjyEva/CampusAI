package edu.campusai.auth;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
public class RegistrationRateLimiter {
    private final Limits limits;
    private final LongSupplier nanoTime;
    private final long windowNanos;
    private final ArrayDeque<Attempt> attempts = new ArrayDeque<>();
    private final Map<String, ArrayDeque<Long>> byUsername = new HashMap<>();
    private final Map<String, ArrayDeque<Long>> byAddress = new HashMap<>();

    @Autowired
    public RegistrationRateLimiter(Limits limits) {
        this(limits, System::nanoTime);
    }

    RegistrationRateLimiter(Limits limits, LongSupplier nanoTime) {
        this.limits = limits;
        this.nanoTime = nanoTime;
        this.windowNanos = limits.window().toNanos();
    }

    /** Reserves both quotas together. A positive result is the wait before retrying. */
    synchronized Duration reserve(String username, String address) {
        long now = nanoTime.getAsLong();
        discardExpired(now);
        long waitNanos = Math.max(waitNanos(byAddress.get(address), limits.attemptsPerIp(), now),
                waitNanos(byUsername.get(username), limits.attemptsPerUsername(), now));
        if (waitNanos > 0) {
            return Duration.ofNanos(waitNanos);
        }

        attempts.addLast(new Attempt(username, address, now));
        byAddress.computeIfAbsent(address, key -> new ArrayDeque<>()).addLast(now);
        if (!username.isEmpty()) {
            byUsername.computeIfAbsent(username, key -> new ArrayDeque<>()).addLast(now);
        }
        return Duration.ZERO;
    }

    private long waitNanos(ArrayDeque<Long> history, int limit, long now) {
        return history != null && history.size() >= limit ? windowNanos - (now - history.getFirst()) : 0;
    }

    private void discardExpired(long now) {
        while (!attempts.isEmpty() && now - attempts.getFirst().time() >= windowNanos) {
            Attempt expired = attempts.removeFirst();
            removeOldest(byAddress, expired.address());
            if (!expired.username().isEmpty()) {
                removeOldest(byUsername, expired.username());
            }
        }
    }

    private static void removeOldest(Map<String, ArrayDeque<Long>> historyByKey, String key) {
        ArrayDeque<Long> history = historyByKey.get(key);
        history.removeFirst();
        if (history.isEmpty()) {
            historyByKey.remove(key);
        }
    }

    private record Attempt(String username, String address, long time) {}

    @ConfigurationProperties("campusai.registration")
    public record Limits(Duration window, int attemptsPerUsername, int attemptsPerIp) {
        public Limits {
            if (window == null || window.isZero() || window.isNegative()
                    || attemptsPerUsername < 1 || attemptsPerIp < 1) {
                throw new IllegalArgumentException("campusai.registration requires a positive window and attempt limits");
            }
        }
    }
}
