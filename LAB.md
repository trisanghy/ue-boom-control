# UE BOOM LAB — independent protocol experiments
Base: c639f4d24279f1814cf36eef35a29a8272e4c686. Android package is separate from the installed stable app.
Source: user-supplied UE BOOM 7.22.0.355, classes4.dex: CenturionCommand,
LegacySPPDevice, DataPacker/DataUnpacker, DeviceImages; 71 color entries.
Implemented Android: read legacy color/name, infer model from exact color code,
cache verified identity per paired MAC, rename BOOM 3/MEGABOOM 3 only after
reading known color, wait for ACK then read back; no blind mutation retry.
Manual appearance remains available. Auto appearance only uses six known
existing BOOM 3 finishes; these are existing illustrative artwork, not official assets.
The 40 UTF-8-byte cap is a conservative lab limit, not the manufacturer limit.
No original manufacturer images or decompiled code committed.
Not yet implemented: CPP transport/commands,
advertisement model parsing, Android/macOS BLE ADK4/ADK3 color reads, macOS integration,
EQ/PartyUp/Magic Button/firmware/other feature commands. These need verified
transport/framing and physical testing. iOS Legacy SPP access is not assumed.
Lab must not publish an update to the normal mobile branch.

Android: import exact APK SHA-256 018e9d6159311034327780480ee3798a7cdf31c5e7d174b6c496bf2254410e76 through Settings or identity menu. 71 original entries, private app storage only. Existing 20 custom artworks remain available. Image hotspots disabled while original image geometry is uncalibrated; standard volume control remains. No release publication; independent package ID.

iOS lab: explicit BLE identity read (ADK4 then ADK3; big-endian), name read, color lookup and artwork selection. No iOS SPP write. Independent bundle ID and unsigned IPA CI. Android attempts identity once per selected speaker after confirmed volume, and supports manual retry.

Lab.3: physical report of SPP read ret -1. Rechecked APK DEX SPPConnection.openSocket (insecure RFCOMM UUID 1101), UtilsKt.twoBytesToInt (high byte first). Android reads identity over verified BLE first, uses independent partial results, uses confirmed color to bypass redundant SPP color before rename, and uses insecure SPP for identity only. No change to power/volume commands. Hardware verification pending.


Lab.4: APK signing continuity. The previous LAB workflow used a new ephemeral Gradle debug key per runner, so previously installed lab.2/lab.3 cannot be upgraded without the original private key. Keep the LAB application ID unchanged. A one-time disposable test key bootstrap is cached on the LAB branch; future builds must restore the same key or a matching BOOM_LAB_KEYSTORE_BASE64 repository secret. Never silently regenerate after loss. Pin mobile/android/lab-signer.sha256 to the successful bootstrap certificate; the workflow verifies the APK signature and uploads the public fingerprint and checksums, never the private key. Cache is not durable production key storage. No normal release publication.

Lab.5: identity/rename menu remains available while Bluetooth is busy. One explicit queued operation waits up to 60 seconds for the serialized connection, ahead of passive battery/volume reads; canceled on pause or speaker change. BLE failure falls back to SPP; verified model gate and rename readback remain unchanged. Public signing fingerprint pinned from successful lab.4 CI #5.

Lab.6: in-app updater restored with existing compact progress and Android installer. Only lab-android-v tags with matching versioned APK and SHA256SUMS assets are accepted. Strict package, version name/code, SHA256 and installed signature checks; no stable release or nightly.link fallback. CI publishes separately tagged prereleases, never latest, only from LAB branch after signing/tests. Earlier ephemeral lab.3 installs require one-time migration to the pinned signing identity (lab.4+); Android disallows cross-signed updates.

Lab.7: successful physical evidence from user: BOOM 3 Ultraviolet 0x113 and actual rename to NTS UE BOOM 5 in Android Bluetooth. Persist cached identity per paired address; automatically read only missing name/color, explicit manual refresh remains. After complete identity, wait 10 seconds and prompt once per speaker when foreground, connected and no dialog or interaction. Existing cached identity gets a one-time prompt on upgrade without re-reading. Keep image by default; auto/keep and manual finish are stored per speaker. Settings exposes identity, rename and image preference. Rename confirmation updates main title and feedback for 6 seconds only after verified readback. Existing transport/power/volume unchanged.

Lab.8: read-only standard Device Information Service serial, firmware, hardware, software and manufacturer on verified BLE. Show actual last battery, known volume and address. Missing values explicitly unavailable. Extra-info refresh does not reread name/model. No proprietary serial command guessed.

Lab.13 Magic Button: source APK classes4.dex CenturionCommand (0x0440 notification, 0x0444/0x0445 status), LegacyDeviceUtilsKt.setupLegacyDeviceNotificators, MagicButtonEvent.buildFromPaydata (press type, optional retry byte), PressType LONG=1, LONG_POWER=3, ADD_PLAYLIST_COMBINATION=4. Per-speaker opt-in foreground action; default does not open a listener. Serialized RFCOMM worker, bounded 30-second sessions, cancel on normal control/scan/selection/background, no firmware or LED writes. Ignore retry and other press types; deduplicate across sessions. Options: observe, battery announce, play/pause, next, mute, power off. Native single/double remain unchanged, native long behavior may still occur. No background or firmware remap claimed. Physical event delivery not verified. Tests use synthetic frames.

Lab.14: reopened original APK classes4/5.dex and independently implemented read-only diagnostics for 0x0170/71 hardware IDs, 0x0185/86 revision, 0x0175/76 charging information. Exact 12-byte parser, raw temperature and vendor conversion; raw voltage/current/time/counter because units/sign and vendor time offset are uncertain. APK flags constructor only reads one byte, so high flag masks cannot be inferred. Design specs for BOOM 3 only, source FCC S-00170 test report and Logitech official product page, serial date explicitly unverified estimate. OTA metadata query only: path from APK UEWebService, OTAInfoRepository, FirmwareUtilsKt; HowHigh/7.22.0.355/Android, model enum name, decimal color. Explicit consent, no serial/MAC, no update download/write. Strict JSON boolean, errors shown as unknown. Actual device/network validation pending. No change to main or mobile.

Lab.15: corrected vendor temperature formula to (raw - 273.15) * 0.1 after inspecting getTemperatureC instruction order, explicitly labeled unvalidated. Final diagnostics feedback no longer reports success just because an old serial is cached. Temperature units are not independently confirmed on hardware.

Lab.16: battery dashboard groups advanced telemetry and model reference. Capacity wear requires manually entered independently measured full-charge mAh, never SOC. Optional runtime baseline compares >=2h and >=15 percentage points comparable playback, not SOH. BOOM 3 reference FCC S-00170; MEGABOOM 3 iFixit teardown (https://www.ifixit.com/Guide/Logitech%2BUE%2BMegaBoom%2B3%2BBattery%2BReplacement/166955), BOOM 4 OEM pulled sample (https://www.joesge.com/products/ue-boom-4-boom-3-battery-533-000104-3200mah-oem-replacement-parts), latter two labeled revision-dependent. Other capacities unknown. Graph and normal BLE polling unchanged. LAB only.

Lab.17: simplify battery dashboard, move raw diagnostics into a copyable technical dialog, add manual read-only SoC variable query 0x0183/0184 and BAS 1.1 capability discovery/read on verified BLE. Health summary, cycles and temperature decoded only from valid 2BEA, not equated to capacity SOH. Voltage conversion labeled estimate, other vendor fields remain unverified. Hardware sample 018910225E08005D01C40000 used as regression fixture. No arbitrary charger-register request: argument/register map not established. No automatic Coulomb count until current units/sign and charge states confirmed. LAB only.

Lab.18: per-speaker opt-in local foreground research log (60 s, skip busy/off/interaction; use serialized passive SPP worker, bounded 8 s, no retry). Paired charging/SOC read on one socket with per-response elapsed time, partial failures, cached BLE age, volume and media before/after, route, raw fields, SOC match and optional human plug annotation. 240 rows retained; copy latest 100 as TSV without MAC/serial/song. Clear only research log. Flags 0x07 and 0x08 labeled experimental from actual plug/play samples, load raw not assumed mA. No automatic SOH or current integration until validated. Normal BLE graph unchanged. LAB only.
