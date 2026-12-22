package io.replayguard.engine;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;

/** Optional single-operator authentication for the local engine control plane. */
final class ControlKey {
    private static final Pattern FORMAT = Pattern.compile("[a-fA-F0-9]{64}");
    private final byte[] expected;

    ControlKey(String configured) {
        if (configured.isEmpty()) {
            expected = null;
        } else {
            if (!FORMAT.matcher(configured).matches()) {
                throw new IllegalArgumentException("rg.api-key must be 64 hexadecimal characters");
            }
            expected = configured.getBytes(StandardCharsets.US_ASCII);
        }
    }

    boolean enabled() {
        return expected != null;
    }

    boolean accepts(String presented) {
        if (!enabled()) return true;
        if (presented == null || !FORMAT.matcher(presented).matches()) return false;
        return MessageDigest.isEqual(expected, presented.getBytes(StandardCharsets.US_ASCII));
    }
}
