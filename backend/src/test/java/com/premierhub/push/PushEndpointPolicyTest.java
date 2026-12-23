package com.premierhub.push;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PushEndpointPolicyTest {
    private final PushEndpointPolicy policy = new PushEndpointPolicy();

    @ParameterizedTest
    @ValueSource(strings = {
            "https://fcm.googleapis.com/fcm/send/dGVzdA:APA91b",
            "https://fcm.googleapis.com:443/wp/abc",
            "https://updates.push.services.mozilla.com/wpush/v2/gAAAAAB",
            "https://web.push.apple.com/QOx3yzk",
            "https://api.push.apple.com/3/device/abc",
            "https://wns2-par02p.notify.windows.com/w/?token=BQYAAA",
            "https://FCM.googleapis.com/fcm/send/upper"
    })
    void allowsOfficialPushServices(String endpoint) {
        assertTrue(policy.parse(endpoint).isPresent(), endpoint);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://fcm.googleapis.com/fcm/send/x",                  // not https
            "https://localhost/push",                                // localhost
            "https://127.0.0.1/push",                                // loopback IP
            "https://10.0.0.5/push",                                 // private IP
            "https://192.168.1.10/push",
            "https://169.254.169.254/latest/meta-data",              // cloud metadata
            "https://[::1]/push",                                    // IPv6 loopback
            "https://fcm.googleapis.com:8443/fcm/send/x",            // odd port
            "https://fcm.googleapis.com:80/fcm/send/x",
            "https://fcm.googleapis.com.evil.example/fcm/send/x",    // look-alike suffix
            "https://evilfcm.googleapis.com/fcm/send/x",             // look-alike prefix
            "https://fcm-googleapis.com/x",
            "https://notify.windows.com/x",                          // bare suffix
            "https://evil.com#.notify.windows.com",                  // fragment trick
            "https://user@fcm.googleapis.com/x",                     // user info
            "https://fcm.googleapis.com./x",                         // trailing dot
            "https://xn--fcm-googleapis-ab.com/x",                   // IDN look-alike
            "ftp://fcm.googleapis.com/x",
            "fcm.googleapis.com/fcm/send/x",                         // relative
            "javascript:alert(1)",
            ""
    })
    void rejectsEverythingElse(String endpoint) {
        assertFalse(policy.parse(endpoint).isPresent(), endpoint);
    }

    @org.junit.jupiter.api.Test
    void rejectsOverlongEndpoints() {
        assertFalse(policy.parse("https://fcm.googleapis.com/" + "a".repeat(PushEndpointPolicy.MAX_LENGTH)).isPresent());
    }
}
