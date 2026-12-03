package org.oops.vivonet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public final class RatRegistryTest {

    private static final long UMTS_CAPABILITY =
            0x4L | 0x1000L | 0x8000L | 0x80000L; // UMTS|LTE|GSM|NR

    @Test
    public void defaultsExposeAllAtoms() {
        assertEquals(19, RatRegistry.atoms().size());
        assertEquals(0xFFBFFL, RatRegistry.knownMask());
    }

    @Test
    public void lteCaIsReportedButNotSelectable() {
        boolean lteCa = false;
        for (RatRegistry.Atom atom : RatRegistry.atoms()) {
            if (atom.constant.equals("LTE_CA")) lteCa = atom.selectable;
        }
        assertFalse(lteCa);
        boolean selectable = false;
        for (RatRegistry.Atom atom : RatRegistry.selectableAtoms()) {
            if (atom.constant.equals("LTE_CA")) selectable = true;
        }
        assertFalse(selectable);
    }

    @Test
    public void expandAddsFamilyAtoms() {
        long expanded = RatRegistry.expand(UMTS_CAPABILITY);
        assertTrue((expanded & 0x80L) != 0L);   // HSDPA
        assertTrue((expanded & 0x200L) != 0L);  // HSPA
        assertTrue((expanded & 0x40000L) != 0L); // LTE_CA
        assertTrue((expanded & 0x3L) == 0x3L);  // GPRS|EDGE
        assertFalse((expanded & 0x10000L) != 0L); // TD-SCDMA is not implied
    }

    @Test
    public void composeLteOnlyKeepsLteCa() {
        long universe = RatRegistry.expand(UMTS_CAPABILITY) | 0x4d387L;
        long desired = RatRegistry.compose(Collections.singletonList("lte"),
                universe, 0x4d387L, RatRegistry.knownMask());
        assertEquals(0x41000L, desired);
    }

    @Test
    public void lteAtomImpliesLteCaLikeStockSettings() {
        long universe = RatRegistry.expand(UMTS_CAPABILITY) | 0x4d387L;
        long lteOnly = RatRegistry.composeAtoms(0x1000L, universe, 0L,
                RatRegistry.knownMask());
        assertEquals(0x41000L, lteOnly);
        long stockMode9 = RatRegistry.composeAtoms(0x1000L | 0x4384L | 0x8003L,
                universe, 0L, RatRegistry.knownMask());
        assertEquals(0x4d387L, stockMode9);
    }

    @Test
    public void composeAtomsSelectsExactBits() {
        long universe = RatRegistry.expand(UMTS_CAPABILITY) | 0x4d387L;
        long desired = RatRegistry.composeAtoms(0x80L | 0x200L, universe, 0x4d387L,
                RatRegistry.knownMask());
        assertEquals(0x80L | 0x200L, desired);
    }

    @Test
    public void composePreservesUnknownBits() {
        long allowed = 0x4d387L | 0x100000L;
        long universe = RatRegistry.expand(UMTS_CAPABILITY) | allowed;
        long desired = RatRegistry.compose(Arrays.asList("gsm"),
                universe, allowed, RatRegistry.knownMask());
        assertEquals(0x8003L | 0x100000L, desired);
    }

    @Test
    public void composePreservesFamilylessKnownBits() {
        long allowed = 0x4d387L | 0x20000L; // IWLAN has no family and cannot be toggled.
        long universe = RatRegistry.expand(UMTS_CAPABILITY) | allowed;
        long desired = RatRegistry.compose(Arrays.asList("gsm"),
                universe, allowed, RatRegistry.knownMask());
        assertEquals(0x8003L | 0x20000L, desired);
    }

    @Test
    public void composeRejectsUnsupportedFamily() {
        long desired = RatRegistry.compose(Collections.singletonList("cdma"),
                0x4L, 0x4L, RatRegistry.knownMask());
        assertEquals(0L, desired);
    }

    @Test
    public void describeRoundTripsGetterNames() {
        long mask = 0x4d387L;
        assertEquals(mask, RatRegistry.parse(RatRegistry.describe(mask)));
        assertTrue(RatRegistry.describe(mask).contains("HSPA+"));
        assertTrue(RatRegistry.describe(mask).contains("LTE_CA"));
    }
}
