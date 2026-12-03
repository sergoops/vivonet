# Vivo Net Mode

Small Android app that switches the preferred network type per SIM without root.
It replaces the "Set Preferred Network Type" control that vivo disables in the
`*#*#4636#*#*` hidden menu.

## Requirements

- Android 8+ (`minSdk 26`), tested on vivo S50 Pro mini / OriginOS 7 (Android 17).
- [ShizukuPlus](https://github.com/thejaustin/ShizukuPlus) running (wireless debugging on
  Android 11+). The app changes telephony settings through a privileged
  ShizukuPlus user service.

## Build

```sh
# local.properties: sdk.dir=/path/to/android-sdk
./gradlew testDebugUnitTest assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk` (debug key).

## Use

1. Start ShizukuPlus, install the APK, open it and grant the permission request.
2. Pick a SIM with the bottom bar. Each SIM is configured separately.
3. Tick the network families you want; enable *Settings → Advanced mode* to
   select individual modes (HSDPA, HSUPA, HSPA+, …).
4. Tap **Apply**. The app re-reads the slot and reports what the modem accepted.

**Settings → Reset both SIMs to default** deletes the per-SIM
`preferred_network_mode1/2` overrides and reboots.

## Limits

- Modem capability is coarse; completeness is verified only by the read-back.
- Some carriers restrict `setAllowedNetworkTypesForReason`; errors are per SIM.
