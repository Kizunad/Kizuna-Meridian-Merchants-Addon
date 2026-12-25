package dev.kizuna.meridian.merchants;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

public final class SmithRulesTest {
    private static final SmithRules RULES = new SmithRules(30, 40, 240, 120, 480);

    @Test
    public void whettingRestoresAShareAndReforgingRestoresAll() {
        assertEquals(100, RULES.damageAfter(false, 200, 250));
        assertEquals("补过头也只到全好", 0, RULES.damageAfter(false, 60, 250));
        assertEquals("耐久再少也至少补一点", 0, RULES.damageAfter(false, 1, 1));
        assertEquals(0, RULES.damageAfter(true, 249, 250));
    }

    @Test
    public void badRulesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new SmithRules(0, 40, 240, 120, 480));
        assertThrows(IllegalArgumentException.class, () -> new SmithRules(30, 101, 240, 120, 480));
        assertThrows(IllegalArgumentException.class, () -> new SmithRules(30, 40, 240, 120, 0));
    }
}
