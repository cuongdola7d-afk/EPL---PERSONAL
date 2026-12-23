package com.premierhub.push;

import com.premierhub.push.FakePushServer.Behaviour;
import com.premierhub.push.FakePushServer.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class PushSenderIntegrationTest extends PushIntegrationSupport {
    @org.springframework.beans.factory.annotation.Autowired PushEvents events;

    private long follower(String name) {
        long id = device(name, server.endpoint(name));
        follow(id, HOME);
        return id;
    }

    /** One GOAL event for every follower of HOME, created at KICKOFF + 25 minutes. */
    private void goal() {
        at(KICKOFF.plus(Duration.ofMinutes(25)));
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
    }

    private Map<String, Object> delivery(long deviceId) {
        return jdbc.queryForMap("SELECT * FROM push_deliveries WHERE device_id = ?", deviceId);
    }

    private Instant nextAttempt(long deviceId) {
        return ((Timestamp) delivery(deviceId).get("next_attempt_at")).toInstant();
    }

    @Test
    void eachPushServiceAnswerIsHandled(CapturedOutput output) throws Exception {
        long ok = follower("ok");
        long notFound = follower("notFound");
        long gone = follower("gone");
        long tooMany = follower("tooMany");
        long forbidden = follower("forbidden");
        long unauthorized = follower("unauthorized");
        long broken = follower("broken");
        long slow = follower("slow");
        long redirect = follower("redirect");
        server.behave("notFound", Behaviour.status(404));
        server.behave("gone", Behaviour.status(410));
        server.behave("tooMany", new Behaviour(429, "30", 0, null));
        server.behave("forbidden", Behaviour.status(403));
        server.behave("unauthorized", Behaviour.status(401));
        server.behave("broken", Behaviour.status(500));
        server.behave("slow", new Behaviour(201, null, 3_000, null));
        server.behave("redirect", new Behaviour(301, null, 0, server.endpoint("redirectTarget")));
        goal();

        long started = System.nanoTime();
        assertEquals(9, sender.drain(Duration.ofSeconds(30)));
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
        assertTrue(elapsedMillis < 2_900, "the slow device does not hold up the others beyond its timeout: " + elapsedMillis);

        assertEquals("SENT", delivery(ok).get("status"));
        assertEquals(201, delivery(ok).get("last_status_code"));
        Received received = server.received.stream().filter(r -> r.name().equals("ok")).findFirst().orElseThrow();
        assertEquals("aes128gcm", received.header("Content-Encoding"));
        assertEquals("application/octet-stream", received.header("Content-Type"));
        assertEquals("high", received.header("Urgency"));
        assertEquals("match700", received.header("Topic"));
        assertEquals("600", received.header("TTL"));
        assertTrue(received.header("Authorization").startsWith("vapid t="), "VAPID header");
        String payload = WebPushCryptoTest.decrypt(received.body(), receiverPrivate(), RECEIVER_PUBLIC, AUTH);
        assertEquals("{\"type\":\"GOAL\",\"title\":\"Bàn thắng! Bruno Fernandes ghi bàn\",\"body\":\"Man Utd 1 \u2013 0 Nottingham Forest \u00b7 24\u2019\","
                + "\"url\":\"/#matches/700?season=2026\",\"tag\":\"match-700\"}", payload);

        for (long id : new long[] {notFound, gone}) {
            assertEquals("GONE", delivery(id).get("status"));
            Map<String, Object> device = jdbc.queryForMap("SELECT status, endpoint, p256dh FROM push_devices WHERE id = ?", id);
            assertEquals("GONE", device.get("status"));
            assertNull(device.get("endpoint"), "subscription deleted");
            assertNull(device.get("p256dh"));
        }

        assertEquals("PENDING", delivery(tooMany).get("status"));
        assertEquals(now().plusSeconds(30), nextAttempt(tooMany), "Retry-After is followed");

        for (long id : new long[] {forbidden, unauthorized}) {
            assertEquals("FAILED", delivery(id).get("status"));
            assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM push_devices WHERE id = ?", String.class, id),
                    "VAPID problems never delete the device");
        }
        assertTrue(output.getOut().contains("PUSH_VAPID_REJECTED status=403"));

        assertEquals("PENDING", delivery(broken).get("status"));
        assertEquals(now().plusSeconds(10), nextAttempt(broken), "first backoff step");
        assertEquals("PENDING", delivery(slow).get("status"), "timeout is retried");

        assertEquals("FAILED", delivery(redirect).get("status"));
        assertEquals(0, server.hits("redirectTarget"), "redirects are never followed");

        assertFalse(output.getOut().contains(server.endpoint("ok")), "endpoints are never logged");
        assertFalse(output.getOut().contains(WebPushCrypto.base64Url(RECEIVER_PUBLIC)), "keys are never logged");
    }

    @Test
    void serverErrorsBackOffExponentiallyUpToFiveAttempts() {
        long broken = follower("broken");
        server.behave("broken", Behaviour.status(503));
        goal();
        Instant start = now();
        long[] expectedDelays = {10, 20, 40, 80};
        for (long delay : expectedDelays) {
            sender.drain(Duration.ofSeconds(10));
            assertEquals("PENDING", delivery(broken).get("status"));
            assertEquals(now().plusSeconds(delay), nextAttempt(broken));
            at(nextAttempt(broken));
        }
        sender.drain(Duration.ofSeconds(10));
        assertEquals("FAILED", delivery(broken).get("status"));
        assertEquals(5, delivery(broken).get("attempts"));
        assertEquals(5, server.hits("broken"));
        assertTrue(Duration.between(start, now()).compareTo(Duration.ofMinutes(10)) < 0);
    }

    @Test
    void tooManyRequestsThenSuccessOnRetry() {
        long busy = follower("busy");
        server.behave("busy", new Behaviour(429, "5", 0, null));
        goal();
        sender.drain(Duration.ofSeconds(10));
        server.behave("busy", Behaviour.status(201));
        at(now().plusSeconds(4));
        assertEquals(0, sender.drain(Duration.ofSeconds(10)), "not before Retry-After");
        at(now().plusSeconds(1));
        assertEquals(1, sender.drain(Duration.ofSeconds(10)));
        assertEquals("SENT", delivery(busy).get("status"));
        assertEquals(2, server.hits("busy"));
    }

    @Test
    void crashAfterClaimResumesWhenTheLeaseExpires() {
        long fan = follower("fan");
        goal();
        // A sender claims and then dies before recording anything.
        assertEquals(1, repository.claim("crashed0000000000000000000000000", now(), now().plusSeconds(90), 100).size());
        assertEquals("SENDING", delivery(fan).get("status"));
        assertEquals(0, sender.drain(Duration.ofSeconds(5)), "the lease is still held");
        assertEquals(0, server.hits("fan"));
        at(now().plusSeconds(90));
        assertEquals(1, sender.drain(Duration.ofSeconds(5)));
        assertEquals("SENT", delivery(fan).get("status"));
        assertEquals(1, server.hits("fan"));
        assertEquals(2, delivery(fan).get("attempts"), "the lost attempt still counts");
    }

    @Test
    void pastTheDeadlineIsDroppedNeverSentLate() {
        long fan = follower("fan");
        goal();
        at(now().plus(Duration.ofMinutes(10)));
        assertEquals(1, sender.drain(Duration.ofSeconds(5)));
        assertEquals("EXPIRED", delivery(fan).get("status"));
        assertEquals(0, server.hits("fan"));
    }

    @Test
    void retryThatWouldLandAfterTheDeadlineExpiresInstead() {
        long busy = follower("busy");
        server.behave("busy", new Behaviour(429, "900", 0, null));
        goal();
        sender.drain(Duration.ofSeconds(5));
        assertEquals("EXPIRED", delivery(busy).get("status"));
    }

    @Test
    void ttlMatchesTheRemainingTimeToKickoff() throws Exception {
        long fan = follower("fan");
        at(KICKOFF.minus(Duration.ofMinutes(30)));
        detect(scheduled(KICKOFF, "SCHEDULED"));
        at(KICKOFF.minus(Duration.ofMinutes(29)));
        sender.drain(Duration.ofSeconds(5));
        Received received = server.received.peek();
        assertNotNull(received);
        assertEquals(Integer.toString(29 * 60), received.header("TTL"));
        assertEquals("normal", received.header("Urgency"));
        assertEquals("SENT", delivery(fan).get("status"));
        assertTrue(WebPushCryptoTest.decrypt(received.body(), receiverPrivate(), RECEIVER_PUBLIC, AUTH)
                .contains("\"body\":\"30 phút nữa\""));
    }

    @Test
    void unsubscribedDeviceBetweenEventAndSendIsSkipped() {
        long fan = follower("fan");
        goal();
        repository.clearSubscription(fan, now());
        sender.drain(Duration.ofSeconds(5));
        assertEquals("GONE", delivery(fan).get("status"));
        assertEquals(0, server.hits("fan"));
    }

    @Test
    void retryAfterAcceptsSecondsAndHttpDates() {
        Instant now = Instant.parse("2026-12-26T12:00:00Z");
        assertEquals(Duration.ofSeconds(120), PushSender.retryAfter(Optional.of("120"), now));
        assertEquals(Duration.ofSeconds(90), PushSender.retryAfter(Optional.of("Sat, 26 Dec 2026 12:01:30 GMT"), now));
        assertEquals(Duration.ofSeconds(60), PushSender.retryAfter(Optional.empty(), now));
        assertEquals(Duration.ofSeconds(60), PushSender.retryAfter(Optional.of("soon"), now));
        assertEquals(Duration.ofHours(1), PushSender.retryAfter(Optional.of("999999"), now));
    }

    private String sentTitle(String name, int index) throws Exception {
        Received received = server.received.stream().filter(r -> r.name().equals(name)).skip(index).findFirst().orElseThrow();
        String payload = WebPushCryptoTest.decrypt(received.body(), receiverPrivate(), RECEIVER_PUBLIC, AUTH);
        return payload.substring(payload.indexOf("\"title\":\"") + 9, payload.indexOf("\",\"body\""));
    }

    /** The score line of the notification ("Man Utd 2 – 0 Nottingham Forest"), without the minute. */
    private String sentScore(String name, int index) throws Exception {
        Received received = server.received.stream().filter(r -> r.name().equals(name)).skip(index).findFirst().orElseThrow();
        String payload = WebPushCryptoTest.decrypt(received.body(), receiverPrivate(), RECEIVER_PUBLIC, AUTH);
        String body = payload.substring(payload.indexOf("\"body\":\"") + 8, payload.indexOf("\",\"url\""));
        return body.replaceAll(" \u00b7 .*", "");
    }

    /** Status of the delivery of the GOAL event with this score line. */
    private String status(long deviceId, String score) {
        return jdbc.queryForObject("SELECT d.status FROM push_deliveries d JOIN push_events e ON e.id = d.event_id "
                + "WHERE d.device_id = ? AND e.type = 'GOAL' AND e.body LIKE ?", String.class, deviceId, score + "%");
    }

    private static final String ONE_NIL = "Man Utd 1 \u2013 0 Nottingham Forest";
    private static final String TWO_NIL = "Man Utd 2 \u2013 0 Nottingham Forest";

    @Test
    void aRetriedOlderEventIsDroppedOnceANewerOneForTheSameMatchWasSent() throws Exception {
        long fan = follower("fan");
        server.behave("fan", Behaviour.status(500));
        goal();
        assertEquals(1, sender.drain(Duration.ofSeconds(5)));
        assertEquals("PENDING", status(fan, ONE_NIL), "1-0 waits for a retry");
        server.behave("fan", Behaviour.status(201));
        at(now().plusSeconds(5));
        detect(live(2, 0, 29));
        assertEquals(1, sender.drain(Duration.ofSeconds(5)), "only 2-0 is due");
        assertEquals("SENT", status(fan, TWO_NIL));
        at(now().plusSeconds(10));
        sender.drain(Duration.ofSeconds(5));
        assertEquals("EXPIRED", status(fan, ONE_NIL), "1-0 must not replace 2-0 on the screen");
        assertEquals(2, server.hits("fan"), "the 500 and the 2-0, never 1-0 again");
    }

    @Test
    void inOneBatchOnlyTheNewestEventOfAMatchIsSent() throws Exception {
        long fan = follower("fan");
        goal();
        detect(live(2, 0, 29));
        assertEquals(2, sender.drain(Duration.ofSeconds(5)));
        assertEquals(1, server.hits("fan"));
        assertEquals(TWO_NIL, sentScore("fan", 0));
        assertEquals("EXPIRED", status(fan, ONE_NIL));
        assertEquals("SENT", status(fan, TWO_NIL));
    }

    @Test
    void anOlderEventIsStillSentWhenTheDeviceDoesNotGetTheNewerOne() throws Exception {
        long all = follower("all");
        long goalsOnly = device("goalsOnly", server.endpoint("goalsOnly"), true, true, false, false);
        follow(goalsOnly, HOME);
        goal();
        org.mockito.Mockito.when(ratings.open(MATCH)).thenReturn(true);
        at(now().plus(Duration.ofMinutes(1)));
        detect(fullTime(1, 0));
        assertEquals(3, sender.drain(Duration.ofSeconds(5)));
        assertEquals(1, server.hits("all"));
        assertEquals("Hết trận: Man Utd 1 \u2013 0 Nottingham Forest", sentTitle("all", 0));
        assertEquals(1, server.hits("goalsOnly"), "no newer event for this device: the goal is sent");
        assertEquals(ONE_NIL, sentScore("goalsOnly", 0));
        assertEquals("EXPIRED", status(all, ONE_NIL));
    }

    @Test
    void testNotificationsAreNeverDropped() {
        long fan = follower("fan");
        events.createTest(fan, now());
        at(now().plusSeconds(1));
        events.createTest(fan, now());
        assertEquals(2, sender.drain(Duration.ofSeconds(5)));
        assertEquals(2, server.hits("fan"));
    }
}
