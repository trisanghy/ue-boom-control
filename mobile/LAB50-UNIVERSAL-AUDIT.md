# LAB.50 — scope and evidence

Base: ee14c6d9bef4bda67832e9f8765050e8a71d91b7. Research V4: https://github.com/trisanghy/ue-boom-control/blob/5beeae28dcfdeae80e21a5ca48bdbf93eba6c018/research/ue-universal-protocol.json

Android only, existing signing/update channel unchanged. iOS source unchanged.

## 30-feature disposition

| # | Function | LAB.50 status |
|---|---|---|
|1|Model and firmware|New explicit live Hardware ID + firmware verification for new controls|
|2|Legacy / CPP selection|New profile classification; CPP commands blocked, no CPP transport yet|
|3|Capabilities|New operation-specific allowlist; not full firmware capability enumeration|
|4|Power|Existing LAB power path preserved; new standby tool, no new physical power test|
|5|Passive BLE state|Research V4 only; not added to runtime|
|6|Reconnect|Existing recovery retained; not redesigned|
|7|Volume16/32|New read-only diagnostic; explicit unsupported fallback; existing main volume path unchanged|
|8|System volume|Existing route control retained|
|9|Source takeover|Deferred; protocol semantics unverified|
|10|Temperature|Existing experimental raw/standard BLE display retained|
|11|Voltage|Existing dashboard retained|
|12|Charge/discharge|Existing firmware-scoped analytics retained|
|13|Runtime by volume|Existing analytics retained; no new calibration|
|14|Battery health/capacity|Existing supported BLE/raw analytics retained; no new claim of direct SOH|
|15|Standby drain|Existing logging/test framework; no new automatic measurement|
|16|Standby|New read/write with baseline and readback, BOOM2 fw2.4.7 only, explicit confirmation|
|17|Battery warnings|Existing low-battery warning retained; no new temperature/voltage thresholds|
|18|Charge cycles/history|Existing BLE health/history retained; no invented cycle count|
|19|Custom EQ|New 5 signed-byte read/draft/write/readback; experimental, exact profile|
|20|EQ presets|New read and preset write/readback; experimental, exact profile|
|21|Saved EQ|Three device-local band snapshots; open draft before write|
|22|Sound/language|New sound state read; existing sound control retained; language write deferred|
|23|Adaptive EQ / Outdoor Boost|Deferred; missing CPP function mapping|
|24|Multi-speaker|Existing single selected control context; independent simultaneous control deferred|
|25|PartyUp|New read-only config diagnostic on MEGABOOM3 1.6.45; add/remove deferred|
|26|Stereo / Double Up|Read raw group mode only; writes deferred|
|27|Balance|Deferred; group session validation needed|
|28|Group volume|Deferred; membership and group-level confirmation needed|
|29|Member battery/volume|Deferred; receiver proxy completion not verified|
|30|LAB research center|New menu + source reference, existing tests/logging/Git exchange retained|

New control writes are user-initiated and require fresh identity plus firmware and a live baseline. BOOM3 1.4.38 EQ writes are experimental (capture/static evidence plus cross-model community tests); MEGABOOM3 1.6.45 evidence includes community same-value writes, not universal acoustic verification. A failed/missing response never triggers a second write. New operations use the existing exclusive RFCOMM worker and socket timeout. No flash, OTA, charger-register, CPP or unknown writes. Existing paths are not claimed newly audited end-to-end.

Local pure Kotlin codec smoke test: 11 cases passed against fake streams; source Git blob d2fa2082d6d47d9b8d731f3080ff6fdc39ac10df. Android JVM tests added; Android CI and real device verification are separate. No new hardware testing performed.
