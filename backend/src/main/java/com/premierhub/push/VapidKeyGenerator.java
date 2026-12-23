package com.premierhub.push;

import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;

/**
 * Prints a new VAPID key pair (base64url) for PREMIERHUB_PUSH_VAPID_PUBLIC_KEY / _PRIVATE_KEY.
 * Run locally, copy the output straight into the secrets file outside the repository, never commit it:
 * {@code java -cp target/classes com.premierhub.push.VapidKeyGenerator}
 */
public final class VapidKeyGenerator {
    private VapidKeyGenerator() { }

    public static void main(String[] args) {
        KeyPair pair = WebPushCrypto.generateKeyPair();
        System.out.println("PREMIERHUB_PUSH_VAPID_PUBLIC_KEY="
                + WebPushCrypto.base64Url(WebPushCrypto.encodePublic((ECPublicKey) pair.getPublic())));
        System.out.println("PREMIERHUB_PUSH_VAPID_PRIVATE_KEY="
                + WebPushCrypto.base64Url(WebPushCrypto.encodePrivate((ECPrivateKey) pair.getPrivate())));
    }
}
