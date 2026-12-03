package edu.campusai.auth;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RegistrationRateLimiterTest {
    private static final Duration WINDOW = Duration.ofMinutes(10);
    private final AtomicLong time = new AtomicLong();
    private final RegistrationRateLimiter limiter = new RegistrationRateLimiter(
            new RegistrationRateLimiter.Limits(WINDOW, 5, 600), time::get);

    @Test
    void campusAddressAdmitsSixHundredAttemptsAcrossDistinctUsernames() {
        for (int i = 0; i < 600; i++) {
            assertThat(limiter.reserve("student_" + i, "192.0.2.10")).isZero();
        }
        assertThat(limiter.reserve("student_600", "192.0.2.10")).isEqualTo(WINDOW);
        assertThat(limiter.reserve("student_600", "192.0.2.11")).isZero();
    }

    @Test
    void onlyTheOldestSlotReopensAtTheRollingWindowBoundary() {
        assertThat(limiter.reserve("shared", "192.0.2.10")).isZero();
        time.addAndGet(Duration.ofSeconds(5).toNanos());
        for (int i = 0; i < 4; i++) {
            assertThat(limiter.reserve("shared", "192.0.2.10")).isZero();
        }
        time.set(WINDOW.minusSeconds(1).toNanos());
        assertThat(limiter.reserve("shared", "192.0.2.11")).isEqualTo(Duration.ofSeconds(1));
        time.set(WINDOW.toNanos());
        assertThat(limiter.reserve("shared", "192.0.2.11")).isZero();
        assertThat(limiter.reserve("shared", "192.0.2.11")).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void reservesBothLimitsAtomicallyUnderConcurrentSubmissions() throws Exception {
        var pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Duration>> requests = new ArrayList<>();
            for (int i = 0; i < 24; i++) {
                requests.add(() -> limiter.reserve("shared", "192.0.2.10"));
            }
            List<Duration> results = new ArrayList<>();
            for (var result : pool.invokeAll(requests)) {
                results.add(result.get());
            }
            assertThat(results).filteredOn(Duration::isZero).hasSize(5);
            assertThat(results).filteredOn(wait -> !wait.isZero()).containsOnly(WINDOW);
        } finally {
            pool.shutdownNow();
        }
    }
}
