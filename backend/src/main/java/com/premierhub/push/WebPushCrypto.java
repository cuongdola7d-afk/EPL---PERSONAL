package com.premierhub.push;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Web Push message encryption, RFC 8291 ("aes128gcm" content coding of RFC 8188), using only JDK crypto:
 * ECDH on P-256, HKDF-SHA-256 (built from HmacSHA256) and AES-128-GCM. One record, no padding.
 */
public final class WebPushCrypto {
    /** Record size written in the header; the whole message is a single record. */
    static final int RECORD_SIZE = 4096;
    /** Largest plaintext that fits one record: rs - 16 (GCM tag) - 1 (padding delimiter). */
    public static final int MAX_PLAINTEXT = RECORD_SIZE - 16 - 1;

    private static final ECParameterSpec P256 = p256();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final byte[] KEY_INFO = "WebPush: info\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] CEK_INFO = "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] NONCE_INFO = "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII);

    private WebPushCrypto() { }

    /** Encrypts with a fresh application-server key pair and a fresh 16-byte salt. */
    public static byte[] encrypt(byte[] plaintext, byte[] userAgentPublic, byte[] authSecret) {
        KeyPair pair = generateKeyPair();
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return encrypt(plaintext, userAgentPublic, authSecret,
                (ECPrivateKey) pair.getPrivate(), encodePublic((ECPublicKey) pair.getPublic()), salt);
    }

    /** Deterministic form used by the RFC 8291 test vectors. */
    static byte[] encrypt(byte[] plaintext, byte[] userAgentPublic, byte[] authSecret,
                          ECPrivateKey serverPrivate, byte[] serverPublic, byte[] salt) {
        if (plaintext.length > MAX_PLAINTEXT) throw new IllegalArgumentException("Push payload is too large.");
        if (authSecret.length != 16) throw new IllegalArgumentException("auth secret must be 16 bytes.");
        if (salt.length != 16) throw new IllegalArgumentException("salt must be 16 bytes.");
        try {
            byte[] ecdhSecret = ecdh(serverPrivate, publicKey(userAgentPublic));
            byte[][] keys = deriveKeys(ecdhSecret, authSecret, userAgentPublic, serverPublic, salt);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keys[0], "AES"), new GCMParameterSpec(128, keys[1]));
            byte[] padded = Arrays.copyOf(plaintext, plaintext.length + 1);
            padded[plaintext.length] = 0x02; // last-record delimiter, no padding
            byte[] ciphertext = cipher.doFinal(padded);
            ByteBuffer out = ByteBuffer.allocate(16 + 4 + 1 + serverPublic.length + ciphertext.length);
            out.put(salt).putInt(RECORD_SIZE).put((byte) serverPublic.length).put(serverPublic).put(ciphertext);
            return out.array();
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Web Push encryption failed.", failure);
        }
    }

    /** Returns {CEK (16 bytes), NONCE (12 bytes)} per RFC 8291 section 3.4 and RFC 8188 section 2.2. */
    static byte[][] deriveKeys(byte[] ecdhSecret, byte[] authSecret, byte[] userAgentPublic,
                               byte[] serverPublic, byte[] salt) {
        byte[] prkKey = hmac(authSecret, ecdhSecret);
        byte[] keyInfo = concat(KEY_INFO, userAgentPublic, serverPublic, new byte[] {1});
        byte[] ikm = hmac(prkKey, keyInfo);
        byte[] prk = hmac(salt, ikm);
        byte[] cek = Arrays.copyOf(hmac(prk, concat(CEK_INFO, new byte[] {1})), 16);
        byte[] nonce = Arrays.copyOf(hmac(prk, concat(NONCE_INFO, new byte[] {1})), 12);
        return new byte[][] {cek, nonce};
    }

    static byte[] ecdh(ECPrivateKey privateKey, ECPublicKey publicKey) throws GeneralSecurityException {
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(privateKey);
        agreement.doPhase(publicKey, true);
        return agreement.generateSecret();
    }

    // ---- P-256 key helpers (shared with VAPID) ----

    public static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("P-256 is unavailable.", impossible);
        }
    }

    /** Parses an uncompressed (0x04 || X || Y) P-256 point and checks that it lies on the curve. */
    public static ECPublicKey publicKey(byte[] uncompressed) {
        if (uncompressed == null || uncompressed.length != 65 || uncompressed[0] != 0x04) {
            throw new IllegalArgumentException("Public key must be an uncompressed P-256 point (65 bytes).");
        }
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(uncompressed, 1, 33));
        BigInteger y = new BigInteger(1, Arrays.copyOfRange(uncompressed, 33, 65));
        if (!onCurve(x, y)) throw new IllegalArgumentException("Public key is not a point on P-256.");
        try {
            return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), P256));
        } catch (GeneralSecurityException failure) {
            throw new IllegalArgumentException("Public key is not a valid P-256 key.", failure);
        }
    }

    public static ECPrivateKey privateKey(byte[] scalar) {
        if (scalar == null || scalar.length != 32) throw new IllegalArgumentException("Private key must be 32 bytes.");
        BigInteger d = new BigInteger(1, scalar);
        if (d.signum() == 0 || d.compareTo(P256.getOrder()) >= 0) {
            throw new IllegalArgumentException("Private key is out of range for P-256.");
        }
        try {
            return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(d, P256));
        } catch (GeneralSecurityException failure) {
            throw new IllegalArgumentException("Private key is not a valid P-256 key.", failure);
        }
    }

    public static byte[] encodePublic(ECPublicKey key) {
        byte[] out = new byte[65];
        out[0] = 0x04;
        copyUnsigned(key.getW().getAffineX(), out, 1);
        copyUnsigned(key.getW().getAffineY(), out, 33);
        return out;
    }

    public static byte[] encodePrivate(ECPrivateKey key) {
        byte[] out = new byte[32];
        copyUnsigned(key.getS(), out, 0);
        return out;
    }

    public static byte[] base64Url(String value) {
        if (value == null) throw new IllegalArgumentException("Missing base64url value.");
        String trimmed = value.trim();
        if (!trimmed.matches("[A-Za-z0-9_-]*={0,2}")) throw new IllegalArgumentException("Value is not base64url.");
        return Base64.getUrlDecoder().decode(trimmed.replace("=", ""));
    }

    public static String base64Url(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static boolean onCurve(BigInteger x, BigInteger y) {
        BigInteger p = ((ECFieldFp) P256.getCurve().getField()).getP();
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0) return false;
        BigInteger left = y.modPow(BigInteger.TWO, p);
        BigInteger right = x.pow(3).add(P256.getCurve().getA().multiply(x)).add(P256.getCurve().getB()).mod(p);
        return left.equals(right);
    }

    private static void copyUnsigned(BigInteger value, byte[] out, int offset) {
        byte[] bytes = value.toByteArray();
        int start = Math.max(0, bytes.length - 32);
        int length = bytes.length - start;
        System.arraycopy(bytes, start, out, offset + 32 - length, length);
    }

    static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HmacSHA256 is unavailable.", impossible);
        }
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.writeBytes(part);
        return out.toByteArray();
    }

    private static ECParameterSpec p256() {
        try {
            AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp256r1"));
            return parameters.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("P-256 is unavailable.", impossible);
        }
    }
}
