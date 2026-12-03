# Research notes

How the vivo network-mode block was diagnosed and which facts the app relies on.
Target: vivo S50 Pro mini (V2527A / PD2527), OriginOS 7, Android 17, dual SIM.

## How the data was obtained

- adb, read-only: `pm path`, `dumpsys package/telephony.registry/isub`,
  `settings get`, `getprop`, `cmd phone …`, `logcat`, `uiautomator dump`.
- APK pulled from `/system/priv-app/TeleService/TeleService.apk`; decompiled with
  jadx 1.5.2 (Java) and apktool 2.11.1 (smali), resources decoded with
  `jadx --no-src` + `aapt2 dump`.
- AOSP reference sources fetched from `android.googlesource.com` (gitiles),
  branches `android17-release` / `android16-release`.
- Direct binder probes from uid 2000 (shell) via `service call phone …`, to
  separate permission problems from client bugs.
- Runtime checks through a ShizukuPlus user service, plus `cmd phone` and
  `dumpsys` cross-checks.

## Why the hidden-menu controls are disabled

Not a runtime restriction: vivo patched the UI calls in.

- `RadioInfo.java:2557` (jadx): `this.Y0.setEnabled(false)` right after the
  spinner is created; no `setEnabled(true)` exists in the class.
- `i2/p.java:1076-1083`: all six V2 filter controls get `setEnabled(false)`
  (NR/LTE/WCDMA/GSM, All, Apply); none is re-enabled.
- `SimInfoSettings.java:2959`: the SIM-menu entry is disabled when the carrier
  config `carrier_support_4.5g_bool` is on.
- Upstream AOSP (`android17-release`, `android16-release`) has no such calls.

The underlying API is intact: the hidden menu itself calls
`setAllowedNetworkTypesForReason(0, …)`, and the shell holds
`MODIFY_PHONE_STATE`, so `cmd phone set-allowed-network-types-for-users -s N <mask>`
works.

## Masks and capabilities

- Masks use network-type bit positions (`NETWORK_TYPE_BITMASK_*`), not RAF bit
  numbering: GPRS=1, EDGE=2, UMTS=4, HSDPA=0x80, HSUPA=0x100, HSPA=0x200,
  LTE=0x1000, HSPAP=0x4000, GSM=0x8000, TD_SCDMA=0x10000, IWLAN=0x20000,
  LTE_CA=0x40000, NR=0x80000.
- Stock state before any change: mode 9 on both SIMs → `0x4d387`
  (GPRS|EDGE|UMTS|HSDPA|HSUPA|HSPA|HSPA+|LTE|LTE_CA|GSM).
- Modem capability: `0x89004` (UMTS|LTE|GSM|NR) — coarse, no HSPA/CA bits.
  `RadioAccessFamily.getRafFromNetworkType()` expands LTE modes with
  `RAF_LTE | RAF_LTE_CA`, which is where the stock CA bit comes from.
- `getSupportedRadioAccessFamily()` / `getAllowedNetworkTypesForReason()` need
  `READ_PRIVILEGED_PHONE_STATE` (signature|privileged); a normal app cannot call
  them even with `READ_PHONE_STATE`.

## LTE_CA and the write path

- `TelephonyManager.checkNetworkTypeBitmask()` rewrites LTE_CA to LTE before
  any public set, so writes must go through `ITelephony` directly (the path
  `cmd phone` and the stock SIM settings use).
- The modem filters the mask against capability before RIL
  (`Phone.updateAllowedNetworkTypes`), so CA is stored but never sent alone.
- Stock Settings writes the raw `0x4d387` through
  `Phone.setAllowedNetworkTypes` and persists it per subscription.

## Persistence

- Allowed masks live in the subscription DB (`allowed_network_types_for_reasons`)
  and survive reboot; `Settings.Global.preferred_network_mode` stayed `26,26`.
- `Settings → Reset` deletes `preferred_network_mode1/2`; the system re-derives
  mode 9 per SIM after reboot.

## ShizukuPlus specifics

- The user service runs on `app_process` (uid 2000), where
  `TelephonyFrameworkInitializer.sTelephonyServiceManager` is null → NPEs.
  The service installs it via reflection before touching TelephonyManager.
- `Shizuku.newProcess` is public only in `api:13.1.0`; newer AARs hide it.
- User service code changes need a `.version(n)` bump to get a fresh process.

## Other observations

- ShizukuPlus (thejaustin fork) is the recommended distribution; it keeps the
  `moe.shizuku.privileged.api` package and the Shizuku API/protocol.

- The `*#*#2288#*#*` menu only edits the default-data SIM and offers five
  presets (99/100/101/104/102), so it cannot configure both SIMs.
- Custom drawable states must be referenced with a resource id
  (`app:state_partial`); an unprefixed attribute compiles without an id and
  becomes an unconditional selector item.
- Reading UI text without screenshots:
  `adb shell -t -t 'uiautomator dump --compressed /dev/stdout'`.
