package org.oops.vivonet;

import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Runs inside a Shizuku user-service process (uid 2000, shell). From there the
 * public telephony APIs are allowed to read privileged state that a normal app
 * process cannot: the modem-supported mask, each slot's current allowed mask,
 * and the per-slot write.
 */
public final class NetworkModeService extends INetworkModeService.Stub {

    private static final String TAG = "VivoNetModeSvc";

    private final Context context;

    public NetworkModeService(Context context) {
        this.context = context;
        Log.d(TAG, "Service created, package=" + context.getPackageName()
                + ", uid=" + android.os.Process.myUid());
        ensureTelephonyServiceManager();
    }

    /**
     * TelephonyManager reaches its binder services through
     * TelephonyFrameworkInitializer, which ActivityThread only populates in
     * regular app processes. A Shizuku user service runs on app_process, so the
     * initializer is null here and every TelephonyManager call dies with an NPE
     * inside getITelephony(). Install the manager ourselves once.
     */
    private void ensureTelephonyServiceManager() {
        try {
            Class<?> initializer = Class.forName("android.telephony.TelephonyFrameworkInitializer");
            Method getter = initializer.getMethod("getTelephonyServiceManager");
            if (getter.invoke(null) != null) return;
            Class<?> managerClass = Class.forName("android.os.TelephonyServiceManager");
            Object manager = managerClass.getConstructor().newInstance();
            initializer.getMethod("setTelephonyServiceManager", managerClass)
                    .invoke(null, manager);
            Log.d(TAG, "telephony service manager initialized");
        } catch (Throwable t) {
            Log.e(TAG, "telephony service manager init failed", t);
        }
    }

    /** Only the owning app may drive the privileged process. */
    private boolean isCallerAllowed() {
        try {
            int caller = Binder.getCallingUid();
            int owner = context.getPackageManager()
                    .getPackageUid(context.getPackageName(), 0);
            return caller == owner;
        } catch (Throwable t) {
            Log.e(TAG, "caller check failed", t);
            return false;
        }
    }

    @Override
    public int[] getActiveSlots() {
        if (!isCallerAllowed()) return new int[0];
        List<Integer> slots = new ArrayList<>();
        try {
            SubscriptionManager subscriptionManager =
                    context.getSystemService(SubscriptionManager.class);
            List<SubscriptionInfo> infos = subscriptionManager == null
                    ? null : subscriptionManager.getActiveSubscriptionInfoList();
            if (infos != null) {
                for (SubscriptionInfo info : infos) {
                    if (info.getSimSlotIndex() >= 0) slots.add(info.getSimSlotIndex());
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "active slots failed", t);
        }
        Collections.sort(slots);
        int[] result = new int[slots.size()];
        for (int i = 0; i < slots.size(); i++) result[i] = slots.get(i);
        Log.d(TAG, "active slots=" + slots);
        return result;
    }

    @Override
    public long getSupportedMask(int slot) {
        if (!isCallerAllowed()) return -1L;
        try {
            TelephonyManager telephonyManager = telephonyManagerForSlot(slot);
            if (telephonyManager == null) return -1L;
            long mask = telephonyManager.getSupportedRadioAccessFamily();
            Log.d(TAG, "supported: slot=" + slot + " mask=0x" + Long.toHexString(mask));
            return mask > 0 ? mask : -1L;
        } catch (Throwable t) {
            Log.e(TAG, "supported: slot=" + slot + " failed", t);
            return -1L;
        }
    }

    @Override
    public long getAllowedMask(int slot) {
        if (!isCallerAllowed()) return -1L;
        try {
            SubscriptionInfo info = subscriptionForSlot(slot);
            if (info == null) return -1L;
            long mask = readAllowedMask(info.getSubscriptionId());
            Log.d(TAG, "allowed: slot=" + slot + " mask=0x" + Long.toHexString(mask));
            return mask;
        } catch (Throwable t) {
            Log.e(TAG, "allowed: slot=" + slot + " failed", t);
            return -1L;
        }
    }

    @Override
    public boolean setAllowedMask(int slot, long mask) {
        if (!isCallerAllowed()) return false;
        try {
            SubscriptionInfo info = subscriptionForSlot(slot);
            if (info == null || mask <= 0L) return false;
            int subId = info.getSubscriptionId();
            mask = clampToCapability(subId, mask);
            if (mask <= 0L) return false;
            // TelephonyManager.checkNetworkTypeBitmask() rewrites LTE_CA to LTE
            // before every public set, so the stock mask (mode 9 -> 0x4d387)
            // cannot be reproduced through the public API. Call the same
            // binder method the shell command uses instead; uid 2000 holds
            // MODIFY_PHONE_STATE and the service stores the mask verbatim.
            boolean exact = setViaTelephonyBinder(subId, mask);
            if (!exact) {
                // Hidden-API policy blocked the binder call; the public API
                // still applies everything except the LTE_CA bit.
                Log.w(TAG, "binder path unavailable, falling back to TelephonyManager");
                TelephonyManager telephonyManager = telephonyManagerForSlot(slot);
                if (telephonyManager == null) return false;
                telephonyManager.setAllowedNetworkTypesForReason(
                        TelephonyManager.ALLOWED_NETWORK_TYPES_REASON_USER, mask);
            }
            Log.d(TAG, "set: slot=" + slot + " subId=" + subId
                    + " mask=0x" + Long.toHexString(mask) + " exact=" + exact);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "set: slot=" + slot + " failed", t);
            return false;
        }
    }

    /**
     * Shizuku sends the reserved destroy transaction when it removes the
     * service record. Without this the app_process is never killed and every
     * bind leaks one ~50 MB process until the server restarts.
     */
    @Override
    public void destroy() {
        Log.i(TAG, "destroy requested, exiting");
        System.exit(0);
    }

    /**
     * The service is the privilege boundary, so it only accepts bits the slot
     * can actually use. Bits the UI cannot express (e.g. IWLAN) are kept from
     * the current mask; everything else must fit the reported capability.
     */
    private long clampToCapability(int subId, long mask) {
        try {
            TelephonyManager telephonyManager = context.getSystemService(TelephonyManager.class);
            if (telephonyManager == null) return mask;
            telephonyManager = telephonyManager.createForSubscriptionId(subId);
            long supported = telephonyManager.getSupportedRadioAccessFamily();
            if (supported <= 0L) return mask;
            long current = readAllowedMask(subId);
            if (current <= 0L) return mask; // Cannot preserve IWLAN/vendor bits safely.
            long preserved = current & ~RatRegistry.controllableMask();
            long clean = (mask & RatRegistry.expand(supported)) | preserved;
            if (clean != mask) {
                Log.d(TAG, "clamped 0x" + Long.toHexString(mask)
                        + " to 0x" + Long.toHexString(clean));
            }
            return clean;
        } catch (Throwable t) {
            Log.e(TAG, "clamp failed", t);
            return mask;
        }
    }

    private boolean setViaTelephonyBinder(int subId, long mask) {
        try {
            Class<?> serviceManager = Class.forName("android.os.ServiceManager");
            Object binder = serviceManager.getMethod("getService", String.class)
                    .invoke(null, "phone");
            if (binder == null) return false;
            Class<?> stub = Class.forName("com.android.internal.telephony.ITelephony$Stub");
            Object telephony = stub.getMethod("asInterface", IBinder.class)
                    .invoke(null, binder);
            telephony.getClass().getMethod("setAllowedNetworkTypesForReason",
                            int.class, int.class, long.class, String.class)
                    .invoke(telephony, subId,
                            TelephonyManager.ALLOWED_NETWORK_TYPES_REASON_USER, mask,
                            "com.android.shell");
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "binder set failed", t);
            return false;
        }
    }

    /** Reads the allowed mask from TelephonyManager, falling back to the ITelephony binder. */
    private long readAllowedMask(int subId) {
        TelephonyManager telephonyManager = context.getSystemService(TelephonyManager.class);
        if (telephonyManager != null) {
            try {
                long mask = telephonyManager.createForSubscriptionId(subId)
                        .getAllowedNetworkTypesForReason(
                                TelephonyManager.ALLOWED_NETWORK_TYPES_REASON_USER);
                if (mask >= 0L) return mask;
            } catch (Throwable t) {
                Log.w(TAG, "public allowed read failed, trying binder", t);
            }
        }
        return getViaTelephonyBinder(subId);
    }

    private long getViaTelephonyBinder(int subId) {
        try {
            Class<?> serviceManager = Class.forName("android.os.ServiceManager");
            Object binder = serviceManager.getMethod("getService", String.class)
                    .invoke(null, "phone");
            if (binder == null) return -1L;
            Class<?> stub = Class.forName("com.android.internal.telephony.ITelephony$Stub");
            Object telephony = stub.getMethod("asInterface", IBinder.class)
                    .invoke(null, binder);
            Object mask = telephony.getClass()
                    .getMethod("getAllowedNetworkTypesForReason", int.class, int.class)
                    .invoke(telephony, subId,
                            TelephonyManager.ALLOWED_NETWORK_TYPES_REASON_USER);
            return mask instanceof Long ? (Long) mask : -1L;
        } catch (Throwable t) {
            Log.e(TAG, "binder allowed read failed", t);
            return -1L;
        }
    }

    private SubscriptionInfo subscriptionForSlot(int slot) {
        SubscriptionManager subscriptionManager =
                context.getSystemService(SubscriptionManager.class);
        if (subscriptionManager == null) return null;
        SubscriptionInfo info =
                subscriptionManager.getActiveSubscriptionInfoForSimSlotIndex(slot);
        if (info == null) Log.d(TAG, "no active subscription for slot=" + slot);
        return info;
    }

    private TelephonyManager telephonyManagerForSlot(int slot) {
        SubscriptionInfo info = subscriptionForSlot(slot);
        if (info == null) return null;
        TelephonyManager base = context.getSystemService(TelephonyManager.class);
        if (base == null) return null;
        return base.createForSubscriptionId(info.getSubscriptionId());
    }
}
