# Fast charging control — LAB evidence, 2026-12-14

Scope: official UE Android APK 7.22.0.355, user-supplied archive. SHA-256: 018e9d6159311034327780480ee3798a7cdf31c5e7d174b6c496bf2254410e76. Static DEX string and method table inspection of six DEX files; direct code-item inspection of classes4.dex. No physical test or firmware disassembly.

## Findings
- Legacy ChargingInfo exposes distinct predicates for charger attachment and actual fast charging. UtilsKt.getChargingState maps those predicates to FAST_CHARGE / SLOW_CHARGE / NOT_CHARGING.
- Important limitation: the 12-byte ChargingInfo constructor reads a single unsigned byte into chargingFlags; the actual-fast-charge predicate uses a higher-bit mask not representable in that byte. Do not infer actual fast charging from charger attachment, or invent a different packet layout.
- CenturionCommand contains QueryChargerRegister and ReturnChargerRegister; inspection found enum initializer/value-table references but no verified callable control operation. Argument semantics not established.
- Methods named setCharging in the inspected Centurion classes belong to BLE discovery/advertisement and grouping data objects; a similarly named method belongs to a battery image view. These names are not evidence of a charger hardware command.
- No verified fast-charge enable/disable command found in the examined APK. This negative finding is not proof that no firmware-internal command exists.

## LAB disposition
Keep the existing read-only battery telemetry and net charge-power calculation. Do not present an operative charging switch without verified command semantics and readback. Do not add unknown register operations or change charging voltage/current limits.

A physical comparison may use ordinary manufacturer-compatible power sources, comparable SOC and playback conditions, and an external USB meter. This can validate charging behavior, not establish that an app toggle exists.

No runtime code changes, no version bump, no release; LAB research only.
