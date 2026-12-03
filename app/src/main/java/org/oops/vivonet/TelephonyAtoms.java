package org.oops.vivonet;

import android.telephony.TelephonyManager;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;

/** Discovers NETWORK_TYPE_BITMASK_* constants on the running framework. */
final class TelephonyAtoms {

    private static final String PREFIX = "NETWORK_TYPE_BITMASK_";

    private TelephonyAtoms() {
    }

    static Map<String, Long> collect() {
        Map<String, Long> result = new LinkedHashMap<>();
        try {
            for (Field field : TelephonyManager.class.getFields()) {
                if (!Modifier.isStatic(field.getModifiers())) continue;
                if (field.getType() != long.class) continue;
                String name = field.getName();
                if (!name.startsWith(PREFIX)) continue;
                try {
                    result.put(name.substring(PREFIX.length()), field.getLong(null));
                } catch (Throwable ignored) {
                    // Skip inaccessible constants.
                }
            }
        } catch (Throwable ignored) {
            // Fall back to the built-in table in RatRegistry.
        }
        return result;
    }
}
