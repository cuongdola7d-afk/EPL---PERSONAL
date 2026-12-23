package com.premierhub.push;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * VAPID (RFC 8292): an ES256 JWT per push-service origin, sent as
 * {@code Authorization: vapid t=<jwt>, k=<public key>}. Tokens are cached per origin and renewed
 * an hour before they expire (lifetime 12 h, below the 24 h maximum).
 */
public class VapidSigner {
    static final Duration LIFETIME = Duration.ofHours(12);
    private static final Duration RENEW_BEFORE = Duration.ofHours(1);
    private static final String HEADER = WebPushCrypto.base64Url(
            "{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));

    private record Token(String value, Instant expiresAt) { }

    private final ECPrivateKey privateKey;
    private final String publicKey;
    private final String subject;
    private final Clock clock;
    private final Map<String, Token> cache = new ConcurrentHashMap<>();

    public VapidSigner(ECPrivateKey privateKey, byte[] publicKey, String subject, Clock clock) {
        this.privateKey = privateKey;
        this.publicKey = WebPushCrypto.base64Url(publicKey);
        this.subject = subject;
        this.clock = clock;
    }

    /** The Authorization header value for a push endpoint. */
    public String authorization(URI endpoint) {
        String audience = endpoint.getScheme() + "://" + endpoint.getHost()
                + (endpoint.getPort() == -1 ? "" : ":" + endpoint.getPort());
        Instant now = clock.instant();
        Token token = cache.get(audience);
        if (token == null || !now.isBefore(token.expiresAt().minus(RENEW_BEFORE))) {
            Instant expiresAt = now.plus(LIFETIME);
            token = new Token(sign(audience, expiresAt), expiresAt);
            cache.put(audience, token);
        }
        return "vapid t=" + token.value() + ", k=" + publicKey;
    }

    String sign(String audience, Instant expiresAt) {
        String claims = "{\"aud\":" + PushJson.string(audience) + ",\"exp\":" + expiresAt.getEpochSecond()
                + ",\"sub\":" + PushJson.string(subject) + "}";
        String unsigned = HEADER + "." + WebPushCrypto.base64Url(claims.getBytes(StandardCharsets.UTF_8));
        try {
            Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
            signature.initSign(privateKey);
            signature.update(unsigned.getBytes(StandardCharsets.US_ASCII));
            return unsigned + "." + WebPushCrypto.base64Url(signature.sign());
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("VAPID signing failed.", failure);
        }
    }

    /** True when the private and public key belong together (startup check). */
    static boolean matches(ECPrivateKey privateKey, ECPublicKey publicKey) {
        try {
            byte[] probe = "prismaxi-vapid-probe".getBytes(StandardCharsets.US_ASCII);
            Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
            signer.initSign(privateKey);
            signer.update(probe);
            byte[] signed = signer.sign();
            Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
            verifier.initVerify(publicKey);
            verifier.update(probe);
            return verifier.verify(signed);
        } catch (GeneralSecurityException failure) {
            return false;
        }
    }
}
