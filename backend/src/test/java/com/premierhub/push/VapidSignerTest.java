package com.premierhub.push;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class VapidSignerTest {
    private static final Instant NOW = Instant.parse("2026-12-26T12:00:00Z");

    @Test
    void producesAValidEs256TokenForTheEndpointOrigin() throws Exception {
        KeyPair pair = WebPushCrypto.generateKeyPair();
        byte[] publicKey = WebPushCrypto.encodePublic((ECPublicKey) pair.getPublic());
        VapidSigner signer = new VapidSigner((ECPrivateKey) pair.getPrivate(), publicKey, "mailto:ops@example.test",
                Clock.fixed(NOW, ZoneOffset.UTC));

        String header = signer.authorization(URI.create("https://fcm.googleapis.com/fcm/send/abc"));
        assertTrue(header.startsWith("vapid t="));
        String token = header.substring("vapid t=".length(), header.indexOf(", k="));
        assertEquals(WebPushCrypto.base64Url(publicKey), header.substring(header.indexOf(", k=") + 4));

        String[] parts = token.split("\\.");
        assertEquals(3, parts.length);
        assertEquals("{\"typ\":\"JWT\",\"alg\":\"ES256\"}", decode(parts[0]));
        String claims = decode(parts[1]);
        assertTrue(claims.contains("\"aud\":\"https://fcm.googleapis.com\""), claims);
        assertTrue(claims.contains("\"sub\":\"mailto:ops@example.test\""), claims);
        assertTrue(claims.contains("\"exp\":" + NOW.plus(VapidSigner.LIFETIME).getEpochSecond()), claims);

        byte[] signature = WebPushCrypto.base64Url(parts[2]);
        assertEquals(64, signature.length, "raw r||s, not DER");
        Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(WebPushCrypto.publicKey(publicKey));
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(verifier.verify(signature));
    }

    @Test
    void cachesPerOriginAndRenewsBeforeExpiry() {
        KeyPair pair = WebPushCrypto.generateKeyPair();
        AtomicReference<Instant> time = new AtomicReference<>(NOW);
        Clock clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return time.get(); }
        };
        VapidSigner signer = new VapidSigner((ECPrivateKey) pair.getPrivate(),
                WebPushCrypto.encodePublic((ECPublicKey) pair.getPublic()), "https://prismaxi.example", clock);
        URI fcm = URI.create("https://fcm.googleapis.com/fcm/send/a");
        String first = signer.authorization(fcm);
        assertEquals(first, signer.authorization(URI.create("https://fcm.googleapis.com/fcm/send/b")));
        assertNotEquals(first, signer.authorization(URI.create("https://updates.push.services.mozilla.com/wpush/v2/x")));
        time.set(NOW.plus(VapidSigner.LIFETIME).minus(java.time.Duration.ofMinutes(59)));
        assertNotEquals(first, signer.authorization(fcm), "renewed within the last hour of its lifetime");
    }

    @Test
    void detectsMismatchedKeyPairs() {
        KeyPair one = WebPushCrypto.generateKeyPair();
        KeyPair two = WebPushCrypto.generateKeyPair();
        assertTrue(VapidSigner.matches((ECPrivateKey) one.getPrivate(), (ECPublicKey) one.getPublic()));
        assertFalse(VapidSigner.matches((ECPrivateKey) one.getPrivate(), (ECPublicKey) two.getPublic()));
    }

    private static String decode(String part) {
        return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
    }
}
