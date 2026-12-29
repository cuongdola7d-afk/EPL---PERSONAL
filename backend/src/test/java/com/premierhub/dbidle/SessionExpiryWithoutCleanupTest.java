package com.premierhub.dbidle;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The session cleanup now runs once an hour (minute 01) instead of every minute. An expired session must still be
 * refused at once: Spring Session checks the expiry on every read, the cleanup only removes old rows.
 */
class SessionExpiryWithoutCleanupTest {
    @Test
    void anExpiredSessionIsRejectedBeforeAnyCleanupRuns() {
        IdleTestDatabase db = new IdleTestDatabase();
        @SuppressWarnings("unchecked")
        SessionRepository<Session> sessions = (SessionRepository<Session>) (SessionRepository<?>) new JdbcIndexedSessionRepository(db.jdbc,
                new TransactionTemplate(new DataSourceTransactionManager(db.dataSource)));

        Session live = sessions.createSession();
        live.setAttribute("user", 7L);
        sessions.save(live);
        Session stale = sessions.createSession();
        stale.setMaxInactiveInterval(Duration.ofMinutes(30));
        stale.setLastAccessedTime(Instant.now().minus(Duration.ofMinutes(31)));
        sessions.save(stale);
        assertEquals(2, db.jdbc.queryForObject("SELECT COUNT(*) FROM spring_session", Integer.class),
                "no cleanup has removed the expired row");

        assertNotNull(sessions.findById(live.getId()));
        assertNull(sessions.findById(stale.getId()), "expired: refused although the cleanup has not run");
    }
}
