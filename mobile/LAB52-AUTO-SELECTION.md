# LAB.52 — automatic speaker selection and identity
Android only. Base 28d56da62a55d26e3cc31722ee9d114e43489726.
- Preserve current paired selection; otherwise prefer saved eligible speaker, exact active A2DP route (where Android provides it), or a unique eligible paired speaker. Never rank ambiguous speakers by RSSI. Multiple genuinely different speakers require intent; duplicate names require choosing audio route in Android, not guessing MAC.
- Replace arbitrary BLE list with bounded 12-second automatic scan. Only exact paired address or the existing scoped MEGABOOM3 advertisement decoder can establish new radio identity. GATT must expose an unambiguous power characteristic before storing a power binding. Exact paired-address direct fallback only, no guessed address.
- Different-address legacy mappings without new evidence marker are ignored in foreground and scheduled background. Battery-only links cannot authorize power writes. Verified saved bindings remain usable; no deletion of paired devices, history or schedules.
- User-initiated wake only; no power write on automatic selection. No complete CPP codec or universal hardware support claimed. The old on-wire power payload is unchanged. BLE state remains an observation, not physical power confirmation.
- Local pure Kotlin policy smoke: 18 assertions passed, exact Git blob expected 5078b85843de65932d5037ec11c06e9bdf9cf7aa. JUnit equivalents added. Full Android build and physical speaker validation separate.
- Evidence: V4 research and https://github.com/RaphaCrafts/Linux-Ultimate-Ears/blob/main/docs/implementation-protocol.md.

## Final review refinements
Power and battery evidence markers are separate and stored together with their validated binding. User-initiated wake/battery/verify with a stale saved connection retries discovery once only before any write has been submitted. Unique connected A2DP output is a fallback on Android versions without active media route. Opening the LAB protocol menu automatically attempts live read-only hardware/firmware identification when connected and idle; no automatic settings changes.
