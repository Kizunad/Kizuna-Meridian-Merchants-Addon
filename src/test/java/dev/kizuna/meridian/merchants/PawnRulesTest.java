package dev.kizuna.meridian.merchants;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class PawnRulesTest {
    @Test
    public void wornGoodsFetchLessButNeverNothing() {
        assertEquals(200, PawnRules.worth(200, 0, 250));
        assertEquals(100, PawnRules.worth(200, 125, 250));
        assertEquals("快断的也按两成半算", 50, PawnRules.worth(200, 249, 250));
        assertEquals("没有耐久的按足色", 60, PawnRules.worth(60, 0, 0));
        assertEquals(1, PawnRules.worth(1, 200, 250));
    }

    @Test
    public void redeemingWithoutTheTicketCostsATenthMore() {
        assertEquals(120, PawnRules.cost(100, 20, true));
        assertEquals(132, PawnRules.cost(100, 20, false));
        assertEquals("零头进上去", 2, PawnRules.cost(1, 20, true));
    }

    @Test
    public void onlyWellRegardedRegularsAreKnownByFace() {
        assertTrue(PawnRules.regular(true, 3));
        assertFalse(PawnRules.regular(true, 2));
        assertFalse(PawnRules.regular(false, 9));
    }
}
