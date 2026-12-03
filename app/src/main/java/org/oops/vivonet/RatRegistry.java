package org.oops.vivonet;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Registry of RAT atoms (one bit per NETWORK_TYPE_BITMASK_* constant) grouped
 * into families. The framework constants are discovered by reflection at
 * startup (see {@link TelephonyAtoms}); the values below are the same stable
 * public constants and act as the default/fallback table.
 *
 * <p>Pure Java on purpose: the mask arithmetic is unit-tested on the JVM.
 */
public final class RatRegistry {

    /** One access-technology bit, e.g. LTE or HSPA+. */
    public static final class Atom {
        public final String name;
        public final String constant;
        public final long bit;
        public final String familyId;
        /**
         * Whether the atom can be written through the public telephony API.
         * Derived atoms (LTE_CA) are reported by the framework but are
         * normalized away on every write, so they are shown but not offered.
         */
        public final boolean selectable;

        Atom(String name, String constant, long bit, String familyId, boolean selectable) {
            this.name = name;
            this.constant = constant;
            this.bit = bit;
            this.familyId = familyId;
            this.selectable = selectable;
        }
    }

    /** A selectable group of atoms (NR, LTE, UMTS, GSM, TD-SCDMA, CDMA/EVDO). */
    public static final class Family {
        public final String id;
        public final String label;
        public final String shortLabel;
        public final long baseBit;
        public final long allBits;
        public final int order;

        Family(String id, String label, String shortLabel, long baseBit, long allBits, int order) {
            this.id = id;
            this.label = label;
            this.shortLabel = shortLabel;
            this.baseBit = baseBit;
            this.allBits = allBits;
            this.order = order;
        }
    }

    /** Mirrors android.telephony.RadioAccessFamily: LTE = RAF_LTE | RAF_LTE_CA. */
    private static final long ATOM_LTE = 0x1000L;
    private static final long ATOM_LTE_CA = 0x40000L;

    private static final Map<String, Long> BITS = new LinkedHashMap<>();
    /** Constants the framework refuses to persist: TelephonyManager rewrites
     * NETWORK_TYPE_BITMASK_LTE_CA to NETWORK_TYPE_BITMASK_LTE on every set. */
    private static final Set<String> DERIVED = new HashSet<>();
    static {
        DERIVED.add("LTE_CA");
    }
    private static final Map<String, String> DISPLAY = new LinkedHashMap<>();
    private static final Map<String, String> FAMILY_OF = new LinkedHashMap<>();

    /** {id, label, short label, base constant, comma separated atom constants}. */
    private static final String[][] FAMILY_DEFS = {
            {"nr", "5G NR", "5G", "NR", "NR"},
            {"lte", "4G LTE", "4G", "LTE", "LTE,LTE_CA"},
            {"umts", "3G UMTS", "3G", "UMTS", "UMTS,HSDPA,HSUPA,HSPA,HSPAP"},
            {"tdscdma", "TD-SCDMA", "TD", "TD_SCDMA", "TD_SCDMA"},
            {"cdma", "CDMA/EVDO", "CDMA", "CDMA", "CDMA,1XRTT,EVDO_0,EVDO_A,EVDO_B,EHRPD"},
            {"gsm", "2G GSM", "2G", "GSM", "GSM,GPRS,EDGE"},
    };

    private static volatile List<Atom> atoms = new ArrayList<>();
    private static volatile List<Family> families = new ArrayList<>();
    private static volatile long knownMask;
    private static volatile long controllableMask;

    static {
        register("GPRS", 0x1L);
        register("EDGE", 0x2L);
        register("UMTS", 0x4L);
        register("CDMA", 0x8L);
        register("EVDO_0", 0x10L);
        register("EVDO_A", 0x20L);
        register("1XRTT", 0x40L);
        register("HSDPA", 0x80L);
        register("HSUPA", 0x100L);
        register("HSPA", 0x200L);
        register("EVDO_B", 0x800L);
        register("LTE", 0x1000L);
        register("EHRPD", 0x2000L);
        register("HSPAP", 0x4000L);
        register("GSM", 0x8000L);
        register("TD_SCDMA", 0x10000L);
        register("IWLAN", 0x20000L);
        register("LTE_CA", 0x40000L);
        register("NR", 0x80000L);
        DISPLAY.put("HSPAP", "HSPA+");
        FAMILY_OF.put("NR", "nr");
        FAMILY_OF.put("LTE", "lte");
        FAMILY_OF.put("LTE_CA", "lte");
        FAMILY_OF.put("UMTS", "umts");
        FAMILY_OF.put("HSDPA", "umts");
        FAMILY_OF.put("HSUPA", "umts");
        FAMILY_OF.put("HSPA", "umts");
        FAMILY_OF.put("HSPAP", "umts");
        FAMILY_OF.put("GSM", "gsm");
        FAMILY_OF.put("GPRS", "gsm");
        FAMILY_OF.put("EDGE", "gsm");
        FAMILY_OF.put("TD_SCDMA", "tdscdma");
        FAMILY_OF.put("CDMA", "cdma");
        FAMILY_OF.put("1XRTT", "cdma");
        FAMILY_OF.put("EVDO_0", "cdma");
        FAMILY_OF.put("EVDO_A", "cdma");
        FAMILY_OF.put("EVDO_B", "cdma");
        FAMILY_OF.put("EHRPD", "cdma");
        rebuild();
    }

    private RatRegistry() {
    }

    private static void register(String constant, long bit) {
        BITS.put(constant, bit);
    }

    /**
     * Merges constants discovered via reflection from TelephonyManager. Unknown
     * names are kept as atoms without a family so their bits are preserved but
     * not offered in the UI.
     */
    public static synchronized void configure(Map<String, Long> discovered) {
        if (discovered == null || discovered.isEmpty()) return;
        for (Map.Entry<String, Long> entry : discovered.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && entry.getValue() > 0) {
                BITS.put(entry.getKey(), entry.getValue());
            }
        }
        rebuild();
    }

    private static void rebuild() {
        List<Atom> newAtoms = new ArrayList<>();
        Map<String, Atom> byConstant = new LinkedHashMap<>();
        long mask = 0L;
        for (Map.Entry<String, Long> entry : BITS.entrySet()) {
            String constant = entry.getKey();
            long bit = entry.getValue();
            String display = DISPLAY.containsKey(constant) ? DISPLAY.get(constant) : constant;
            Atom atom = new Atom(display, constant, bit, FAMILY_OF.get(constant),
                    !DERIVED.contains(constant));
            newAtoms.add(atom);
            byConstant.put(constant, atom);
            mask |= bit;
        }
        newAtoms.sort((a, b) -> Long.compare(a.bit, b.bit));
        BITS.clear();
        for (Atom atom : newAtoms) BITS.put(atom.constant, atom.bit);

        List<Family> newFamilies = new ArrayList<>();
        int order = 10;
        for (String[] def : FAMILY_DEFS) {
            long base = bitOf(byConstant, def[3]);
            long all = 0L;
            for (String name : def[4].split(",")) {
                all |= bitOf(byConstant, name.trim());
            }
            if (all == 0L) continue;
            newFamilies.add(new Family(def[0], def[1], def[2], base, all, order));
            order += 10;
        }
        long controllable = 0L;
        for (Atom atom : newAtoms) {
            if (atom.familyId != null) controllable |= atom.bit;
        }
        atoms = newAtoms;
        families = newFamilies;
        knownMask = mask;
        controllableMask = controllable;
    }

    private static long bitOf(Map<String, Atom> byConstant, String constant) {
        Atom atom = byConstant.get(constant);
        return atom == null ? 0L : atom.bit;
    }

    public static List<Atom> atoms() {
        return atoms;
    }

    /** Atoms that can be selected and written; derived atoms are excluded. */
    public static List<Atom> selectableAtoms() {
        List<Atom> result = new ArrayList<>();
        for (Atom atom : atoms) {
            if (atom.selectable) result.add(atom);
        }
        return result;
    }

    public static List<Family> families() {
        return families;
    }

    public static long knownMask() {
        return knownMask;
    }

    /** Bits the UI can control; everything else (e.g. IWLAN) must be kept. */
    public static long controllableMask() {
        return controllableMask;
    }

    /**
     * Expands a coarse modem capability mask to full families: a modem that
     * reports UMTS also accepts HSPA/HSPA+, one that reports LTE accepts
     * LTE_CA, and GSM implies GPRS/EDGE.
     */
    public static long expand(long capability) {
        long expanded = capability;
        for (Family family : families) {
            if ((expanded & family.allBits) != 0L) expanded |= family.allBits;
        }
        return expanded;
    }

    /**
     * Builds the mask to write for a selection: all atoms of the selected
     * families that the device can resolve, plus bits the UI cannot express
     * (vendor bits and family-less atoms such as IWLAN).
     *
     * @return 0 when the selection has no overlap with {@code universe}
     */
    public static long compose(List<String> selectedFamilyIds, long universe,
                               long allowed, long known) {
        long selected = 0L;
        for (Family family : families) {
            if (selectedFamilyIds.contains(family.id)) selected |= family.allBits;
        }
        return composeAtoms(selected, universe, allowed, known);
    }

    /**
     * Atom-level variant of {@link #compose}: the caller passes the exact bits
     * selected in the UI (UMTS, HSDPA, HSPA, ...). Unknown bits from the
     * current mask are preserved.
     *
     * @return 0 when the selection has no overlap with {@code universe}
     */
    public static long composeAtoms(long selectedAtoms, long universe,
                                    long allowed, long known) {
        long resolved = selectedAtoms & universe;
        if (resolved == 0L) return 0L;
        resolved = applyDerived(resolved);
        // Keep whatever the UI cannot express: vendor bits outside the known
        // table and known bits that belong to no family (IWLAN).
        return resolved | (allowed & ~(known & controllableMask));
    }

    /**
     * Adds the bits the platform treats as implied by a selection. AOSP
     * defines the LTE group as {@code RAF_LTE | RAF_LTE_CA}, and
     * {@code getRafFromNetworkType()} therefore sets the CA bit for every
     * LTE-containing mode; the stock Settings SIM menu writes those masks
     * verbatim (mode 9 -> 0x4d387). Reproduce that so the stored mask matches.
     */
    private static long applyDerived(long mask) {
        if ((mask & ATOM_LTE) != 0L) mask |= ATOM_LTE_CA;
        return mask;
    }

    /** Families present in the given mask, ordered 5G, 4G, 3G, 2G, TD, CDMA. */
    public static List<Family> availableFamilies(long mask) {
        List<Family> result = new ArrayList<>();
        for (Family family : families) {
            if ((mask & family.allBits) != 0L) result.add(family);
        }
        return result;
    }

    /** Decodes a mask using atom names, e.g. "GPRS|EDGE|UMTS|...". */
    public static String describe(long mask) {
        StringBuilder text = new StringBuilder();
        long remaining = mask;
        for (Atom atom : atoms) {
            if ((remaining & atom.bit) != 0L) {
                if (text.length() > 0) text.append('|');
                text.append(atom.name);
                remaining &= ~atom.bit;
            }
        }
        if (remaining != 0L) {
            if (text.length() > 0) text.append('|');
            text.append("0x").append(Long.toHexString(remaining));
        }
        return text.length() == 0 ? "0" : text.toString();
    }

    /** Parses the pipe separated names printed by `cmd phone`. */
    public static long parse(String names) {
        if (names == null) return 0L;
        Map<String, Long> lookup = new LinkedHashMap<>();
        for (Atom atom : atoms) {
            lookup.put(atom.name.toUpperCase(Locale.US), atom.bit);
            lookup.put(atom.constant.toUpperCase(Locale.US), atom.bit);
        }
        long mask = 0L;
        for (String token : names.split("\\|")) {
            Long bit = lookup.get(token.trim().toUpperCase(Locale.US));
            if (bit != null) mask |= bit;
        }
        return mask;
    }
}
