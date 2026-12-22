package io.replayguard.engine;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ControlKeyTest {
    @Test
    void blankRetainsLocalCompatibility() {
        var key = new ControlKey("");
        assertFalse(key.enabled());
        assertTrue(key.accepts(null));
    }

    @Test
    void configuredKeyRequiresExactValue() {
        var key = new ControlKey("a".repeat(64));
        assertTrue(key.enabled());
        assertTrue(key.accepts("a".repeat(64)));
        assertFalse(key.accepts(null));
        assertFalse(key.accepts(""));
        assertFalse(key.accepts("A".repeat(64)));
        assertFalse(key.accepts("b".repeat(64)));
        assertFalse(key.accepts("a".repeat(64) + ", " + "a".repeat(64)));
    }

    @Test
    void malformedConfiguredKeyFailsAtStartup() {
        assertThrows(IllegalArgumentException.class, () -> new ControlKey(" "));
        assertThrows(IllegalArgumentException.class, () -> new ControlKey("short"));
        assertThrows(IllegalArgumentException.class, () -> new ControlKey("z".repeat(64)));
    }
}
