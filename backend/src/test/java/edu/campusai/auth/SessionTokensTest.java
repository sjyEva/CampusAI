package edu.campusai.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;

import static org.assertj.core.api.Assertions.assertThat;

class SessionTokensTest {
    @Test
    void readingJustBeforeExpiryDoesNotExtendTheThirtyMinuteLifetime() {
        Instant issued = Instant.parse("2026-12-01T00:00:00Z");
        var now = new AtomicReference<>(issued);
        var sessions = new SessionTokens(now::get, user -> false);
        var student = new TestingAuthenticationToken("fixture-student", null, "ROLE_STUDENT");
        String header = "Bearer " + sessions.issue(student);
        Instant expires = issued.plus(Duration.ofMinutes(30));

        now.set(expires.minusNanos(1));
        assertThat(sessions.authenticate(header)).isSameAs(student);
        now.set(expires);
        assertThat(sessions.authenticate(header)).isNull();
        now.set(expires.plusSeconds(1));
        assertThat(sessions.authenticate(header)).isNull();
    }
}
