# AGENTS.md

Android app (see `applicationId` in `app/build.gradle.kts`): per-SIM preferred
network type via a ShizukuPlus user service. Keep changes small and verify them.

## Build / check

Requirements: JDK 21 (Gradle 8.9 does not accept newer JDKs) and Android SDK
with `platforms;android-35` + `build-tools;35.0.0`, configured in
`local.properties` (`sdk.dir=…`).

```sh
./gradlew --offline testDebugUnitTest assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`. No custom signing.

## Device rules

- adb is READ-ONLY. Never install, push, `cmd`-write or reboot.
- The user installs APKs and reports device behavior; use `adb logcat -d`,
  `dumpsys`, `cmd phone get-…`, `uiautomator dump` for observation only.

## Architecture

- `MainActivity.java` — UI, 2 s polling, per-SIM tabs, compose+apply, rotation state.
- `NetworkModeService.java` + `INetworkModeService.aidl` — privileged user service
  (uid 2000): reads supported/allowed masks, writes via `ITelephony`
  (`setAllowedNetworkTypesForReason`), falls back to `TelephonyManager`.
- `RatRegistry.java` — atoms/families, mask compose, preservation, description.
- `TelephonyAtoms.java` — reflection over `TelephonyManager.NETWORK_TYPE_BITMASK_*`.
- `ShizukuShell.java`, `Prefs.java`, `SettingsActivity`, `PermissionActivity`,
  `TriStateCheckBox`.
- `docs/research.md` — how the vendor block and mask behavior were established.

## Invariants

- Masks use network-type bit positions (`NETWORK_TYPE_BITMASK_*`), not RAF bit
  numbering.
- `LTE_CA` is derived from LTE, never a user choice; `TelephonyManager` rewrites
  it, so writes go through the `ITelephony` binder.
- Unknown/unexpressible bits (IWLAN, vendor) are preserved; a slot with an
  unreadable mask is not written.
- Service: caller-uid check, clamp to `expand(supported)`, bump `.version(n)`
  when its code changes.
- Bump `versionCode`/`versionName` for every user-visible build.
- Conventional Commits; do not commit `local.properties` or `app/build/`.
