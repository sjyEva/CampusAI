package edu.campusai.auth;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
public class SessionTokens {
    private static final Duration TOKEN_LIFETIME = Duration.ofMinutes(30);

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Predicate<Accounts.ManagedUser> isCurrentAccount;
    private final InstantSource clock;

    @Autowired
    public SessionTokens(Accounts accounts) {
        this(InstantSource.system(), accounts::isCurrent);
    }

    SessionTokens(InstantSource clock, Predicate<Accounts.ManagedUser> isCurrentAccount) {
        this.isCurrentAccount = isCurrentAccount;
        this.clock = clock;
    }

    public String issue(Authentication authentication) {
        Instant now = clock.instant();
        sessions.values().removeIf(session -> session.isExpired(now));

        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.put(token, new Session(authentication, now.plus(TOKEN_LIFETIME)));
        return token;
    }

    public Authentication authenticate(String header) {
        String token = fromHeader(header);
        if (token == null) {
            return null;
        }

        Session session = sessions.get(token);
        if (session == null) {
            return null;
        }
        if (session.isExpired(clock.instant())
                || (session.authentication().getPrincipal() instanceof Accounts.ManagedUser user
                && !isCurrentAccount.test(user))) {
            sessions.remove(token, session);
            return null;
        }
        return session.authentication();
    }

    public void revoke(String header) {
        String token = fromHeader(header);
        if (token != null) {
            sessions.remove(token);
        }
    }

    private static String fromHeader(String header) {
        String prefix = "Bearer ";
        if (header != null && header.regionMatches(true, 0, prefix, 0, prefix.length())) {
            return header.substring(prefix.length());
        }
        return null;
    }

    private record Session(Authentication authentication, Instant expiresAt) {
        boolean isExpired(Instant now) {
            return !now.isBefore(expiresAt);
        }
    }
}
