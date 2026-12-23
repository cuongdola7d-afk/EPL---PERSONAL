package com.premierhub.push;

import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** RFC 8291 section 5 and appendix A test vectors, plus a receiver-side decryption round trip. */
class WebPushCryptoTest {
    private static final String PLAINTEXT = "When I grow up, I want to be a watermelon";
    private static final String AS_PUBLIC = "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    private static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
    private static final String UA_PUBLIC = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    private static final String UA_PRIVATE = "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94";
    private static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";
    private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
    private static final String ECDH_SECRET = "kyrL1jIIOHEzg3sM2ZWRHDRB62YACZhhSlknJ672kSs";
    private static final String CEK = "oIhVW04MRdy2XN9CiKLxTg";
    private static final String NONCE = "4h_95klXJ5E_qnoN";
    private static final String HEADER = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml"
            + "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    private static final String MESSAGE = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml"
            + "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPT"
            + "pK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN";

    @Test
    void rfc8291IntermediateValuesMatch() throws Exception {
        byte[] ecdh = WebPushCrypto.ecdh(WebPushCrypto.privateKey(b64(AS_PRIVATE)), WebPushCrypto.publicKey(b64(UA_PUBLIC)));
        assertEquals(ECDH_SECRET, WebPushCrypto.base64Url(ecdh));
        byte[][] keys = WebPushCrypto.deriveKeys(ecdh, b64(AUTH), b64(UA_PUBLIC), b64(AS_PUBLIC), b64(SALT));
        assertEquals(CEK, WebPushCrypto.base64Url(keys[0]));
        assertEquals(NONCE, WebPushCrypto.base64Url(keys[1]));
    }

    @Test
    void rfc8291ExampleMessageIsReproducedExactly() {
        byte[] message = WebPushCrypto.encrypt(PLAINTEXT.getBytes(StandardCharsets.US_ASCII), b64(UA_PUBLIC), b64(AUTH),
                WebPushCrypto.privateKey(b64(AS_PRIVATE)), b64(AS_PUBLIC), b64(SALT));
        assertEquals(MESSAGE, WebPushCrypto.base64Url(message));
        assertEquals(HEADER, WebPushCrypto.base64Url(Arrays.copyOf(message, 86)));
        // 86-byte header + 41-byte text + 1 delimiter + 16-byte tag. (The RFC's "Content-Length: 145" line does not
        // match its own base64 body, which decodes to 144 bytes; the body is what is compared above.)
        assertEquals(144, message.length);
        assertEquals(144, b64(MESSAGE).length);
    }

    @Test
    void receiverDecryptsTheRfcMessageWithItsPrivateKey() throws Exception {
        assertEquals(PLAINTEXT, decrypt(b64(MESSAGE), WebPushCrypto.privateKey(b64(UA_PRIVATE)), b64(UA_PUBLIC), b64(AUTH)));
    }

    @Test
    void freshKeysRoundTripAndDifferEveryMessage() throws Exception {
        KeyPair receiver = WebPushCrypto.generateKeyPair();
        byte[] receiverPublic = WebPushCrypto.encodePublic((ECPublicKey) receiver.getPublic());
        byte[] auth = new byte[16];
        new java.security.SecureRandom().nextBytes(auth);
        String text = "{\"type\":\"GOAL\",\"title\":\"Bàn thắng! Man Utd 1 – 0 Nottingham Forest\"}";
        byte[] first = WebPushCrypto.encrypt(text.getBytes(StandardCharsets.UTF_8), receiverPublic, auth);
        byte[] second = WebPushCrypto.encrypt(text.getBytes(StandardCharsets.UTF_8), receiverPublic, auth);
        assertFalse(Arrays.equals(first, second), "new salt and server key for each message");
        assertEquals(text, decrypt(first, (ECPrivateKey) receiver.getPrivate(), receiverPublic, auth));
        assertEquals(text, decrypt(second, (ECPrivateKey) receiver.getPrivate(), receiverPublic, auth));
    }

    @Test
    void rejectsInvalidKeysAndOversizedPayloads() {
        byte[] notOnCurve = b64(UA_PUBLIC);
        notOnCurve[64] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> WebPushCrypto.publicKey(notOnCurve));
        assertThrows(IllegalArgumentException.class, () -> WebPushCrypto.publicKey(new byte[33]));
        assertThrows(IllegalArgumentException.class, () -> WebPushCrypto.privateKey(new byte[32]));
        assertThrows(IllegalArgumentException.class,
                () -> WebPushCrypto.encrypt(new byte[1], b64(UA_PUBLIC), new byte[15]));
        assertThrows(IllegalArgumentException.class,
                () -> WebPushCrypto.encrypt(new byte[WebPushCrypto.MAX_PLAINTEXT + 1], b64(UA_PUBLIC), b64(AUTH)));
        assertThrows(IllegalArgumentException.class, () -> WebPushCrypto.base64Url("not base64!"));
    }

    /** Receiver side of RFC 8291, written independently of the sender code path. */
    static String decrypt(byte[] message, ECPrivateKey receiverPrivate, byte[] receiverPublic, byte[] auth) throws Exception {
        ByteBuffer in = ByteBuffer.wrap(message);
        byte[] salt = new byte[16];
        in.get(salt);
        int recordSize = in.getInt();
        assertEquals(4096, recordSize);
        byte[] senderPublic = new byte[in.get() & 0xff];
        in.get(senderPublic);
        byte[] ciphertext = new byte[in.remaining()];
        in.get(ciphertext);
        byte[] ecdh = WebPushCrypto.ecdh(receiverPrivate, WebPushCrypto.publicKey(senderPublic));
        byte[][] keys = WebPushCrypto.deriveKeys(ecdh, auth, receiverPublic, senderPublic, salt);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keys[0], "AES"), new GCMParameterSpec(128, keys[1]));
        byte[] padded = cipher.doFinal(ciphertext);
        int end = padded.length - 1;
        while (end >= 0 && padded[end] == 0) end--;
        assertEquals(2, padded[end], "last-record delimiter");
        return new String(padded, 0, end, StandardCharsets.UTF_8);
    }

    private static byte[] b64(String value) { return WebPushCrypto.base64Url(value); }
}
