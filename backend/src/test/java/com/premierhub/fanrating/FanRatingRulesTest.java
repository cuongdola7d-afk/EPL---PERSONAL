package com.premierhub.fanrating;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FanRatingRulesTest {
    @Test
    void scoresMustBeHalfStepsFromOneToTen() {
        for (String ok : List.of("1", "1.0", "1.5", "7.5", "7.50", "9.5", "10", "10.0")) {
            assertTrue(FanRatingService.validScore(new BigDecimal(ok)), ok);
        }
        for (String bad : List.of("0.5", "0.99", "7.3", "7.25", "10.5", "11", "-1", "0")) {
            assertFalse(FanRatingService.validScore(new BigDecimal(bad)), bad);
        }
        assertFalse(FanRatingService.validScore(null));
    }

    @Test
    void ballotInputIsNormalisedToOneDecimal() {
        var scores = FanRatingService.validScores(new FanRatingData.BallotRequest(List.of(
                new FanRatingData.ScoreInput(1, new BigDecimal("10")), new FanRatingData.ScoreInput(2, new BigDecimal("7.50")))));
        assertEquals("10.0", scores.get(0).score().toPlainString());
        assertEquals("7.5", scores.get(1).score().toPlainString());
        var nullPlayer = new FanRatingData.BallotRequest(List.of(new FanRatingData.ScoreInput(null, BigDecimal.ONE)));
        assertEquals("FAN_RATING_INPUT", assertThrows(FanRatingException.class, () -> FanRatingService.validScores(nullPlayer)).code());
        assertEquals("EMPTY_BALLOT", assertThrows(FanRatingException.class, () -> FanRatingService.validScores(null)).code());
    }

    @Test
    void enablingWithoutAValidGuestSecretFailsAtStartup() {
        var missing = new MockEnvironment().withProperty("premierhub.fan-rating.enabled", "true");
        var error = assertThrows(IllegalArgumentException.class, () -> new FanRatingSettings(missing));
        assertTrue(error.getMessage().contains("PREMIERHUB_FAN_RATING_GUEST_SECRET"));
        var shortSecret = new MockEnvironment().withProperty("premierhub.fan-rating.enabled", "true")
                .withProperty("PREMIERHUB_FAN_RATING_GUEST_SECRET", "abcd");
        assertThrows(IllegalArgumentException.class, () -> new FanRatingSettings(shortSecret));
        var disabled = new MockEnvironment();
        assertFalse(new FanRatingSettings(disabled).enabled());
        var valid = new MockEnvironment().withProperty("premierhub.fan-rating.enabled", "true")
                .withProperty("PREMIERHUB_FAN_RATING_GUEST_SECRET", "ab".repeat(32))
                .withProperty("premierhub.fan-rating.min-votes", "3");
        var settings = new FanRatingSettings(valid);
        assertTrue(settings.enabled());
        assertEquals(3, settings.minVotes());
        assertEquals(32, settings.guestSecret().length);
    }

    @Test
    void guestKeyIsAKeyedHashNotTheCookie() {
        var settings = new FanRatingSettings(new MockEnvironment().withProperty("premierhub.fan-rating.enabled", "true")
                .withProperty("PREMIERHUB_FAN_RATING_GUEST_SECRET", "ab".repeat(32)));
        var other = new FanRatingSettings(new MockEnvironment().withProperty("premierhub.fan-rating.enabled", "true")
                .withProperty("PREMIERHUB_FAN_RATING_GUEST_SECRET", "cd".repeat(32)));
        String value = "x".repeat(43);
        String hash = new GuestKeys(settings).hash(value);
        assertTrue(hash.matches("[0-9a-f]{64}"));
        assertEquals(hash, new GuestKeys(settings).hash(value));
        assertNotEquals(hash, new GuestKeys(other).hash(value), "a different server secret gives unrelated keys");
    }
}
