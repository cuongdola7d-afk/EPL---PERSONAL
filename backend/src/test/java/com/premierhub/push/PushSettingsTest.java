package com.premierhub.push;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.*;

class PushSettingsTest {
    private static final String SECRET = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";

    @Test
    void offAndDryRunByDefault() {
        PushSettings settings = new PushSettings(new MockEnvironment());
        assertFalse(settings.enabled());
        assertTrue(settings.dryRun());
        assertEquals("", settings.vapidPublicKey());
    }

    @Test
    void nightWindowBoundariesInVietnamTime() {
        PushSettings settings = new PushSettings(new MockEnvironment());
        assertFalse(settings.isNight(LocalTime.of(1, 59)));
        assertTrue(settings.isNight(LocalTime.of(2, 0)));
        assertTrue(settings.isNight(LocalTime.of(6, 59)));
        assertFalse(settings.isNight(LocalTime.of(7, 0)));
    }

    @Test
    void nightWindowIsConfigurableAndMayWrapMidnight() {
        PushSettings settings = new PushSettings(new MockEnvironment()
                .withProperty("premierhub.push.night-start", "23:00").withProperty("premierhub.push.night-end", "06:00"));
        assertTrue(settings.isNight(LocalTime.of(23, 0)));
        assertTrue(settings.isNight(LocalTime.of(0, 30)));
        assertFalse(settings.isNight(LocalTime.of(6, 0)));
        assertFalse(settings.isNight(LocalTime.of(22, 59)));
    }

    @Test
    void enabledWithAllKeysStarts() {
        PushSettings settings = new PushSettings(valid());
        assertTrue(settings.enabled());
        assertFalse(settings.vapidPublicKey().isEmpty());
    }

    @Test
    void enabledWithAMissingOrBrokenKeyFailsClearly() {
        assertFailure(valid().withProperty("PREMIERHUB_PUSH_DEVICE_SECRET", ""), "PREMIERHUB_PUSH_DEVICE_SECRET");
        assertFailure(valid().withProperty("PREMIERHUB_PUSH_VAPID_PUBLIC_KEY", ""), "PREMIERHUB_PUSH_VAPID_PUBLIC_KEY");
        assertFailure(valid().withProperty("PREMIERHUB_PUSH_VAPID_PRIVATE_KEY", "abc"), "PREMIERHUB_PUSH_VAPID_PRIVATE_KEY");
        assertFailure(valid().withProperty("PREMIERHUB_PUSH_VAPID_SUBJECT", "ops@example.test"), "PREMIERHUB_PUSH_VAPID_SUBJECT");
        KeyPair other = WebPushCrypto.generateKeyPair();
        assertFailure(valid().withProperty("PREMIERHUB_PUSH_VAPID_PUBLIC_KEY",
                WebPushCrypto.base64Url(WebPushCrypto.encodePublic((ECPublicKey) other.getPublic()))), "not one key pair");
    }

    private static void assertFailure(MockEnvironment environment, String expected) {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> new PushSettings(environment));
        assertTrue(failure.getMessage().contains(expected), failure.getMessage());
    }

    private static MockEnvironment valid() {
        KeyPair pair = WebPushCrypto.generateKeyPair();
        return new MockEnvironment()
                .withProperty("premierhub.push.enabled", "true")
                .withProperty("PREMIERHUB_PUSH_DEVICE_SECRET", SECRET)
                .withProperty("PREMIERHUB_PUSH_VAPID_PUBLIC_KEY",
                        WebPushCrypto.base64Url(WebPushCrypto.encodePublic((ECPublicKey) pair.getPublic())))
                .withProperty("PREMIERHUB_PUSH_VAPID_PRIVATE_KEY",
                        WebPushCrypto.base64Url(WebPushCrypto.encodePrivate((ECPrivateKey) pair.getPrivate())))
                .withProperty("PREMIERHUB_PUSH_VAPID_SUBJECT", "mailto:ops@example.test");
    }
}
