# LAB.51 — scoped passive BLE discovery

Evidence: https://github.com/RaphaCrafts/Linux-Ultimate-Ears/blob/main/docs/implementation-protocol.md (BLE sleeping-speaker discovery and wake, two physical MEGABOOM 3 units). Secondary context: https://github.com/milliamp/pyueboom (BOOM 3, not assumed to share every layout detail).

- Decode only selected MEGABOOM 3, FE61, manufacturer data 0003, length 19, final 22, known finish code and exact paired Classic address at offsets 12–17.
- Battery raw 0–100 only; invalid battery value omitted. Power mask E0 and audio bit 40 are observation labels, not command completion.
- Do not identify a speaker from FE9F or an arbitrary embedded MAC (could be the host). Preserve weak MAC hint for manual GATT verification. Existing exact address or saved verified BLE behavior retained. A newly observed beacon never grants automatic linking or power actions; it remains a manually verified candidate.
- Display passive data in the existing scan UI, no extra scan or connection, no automatic update to power/volume state or battery history. Observations expire from newly rendered rows after 45 seconds.
- Android only; existing signing, workflow and iOS unchanged. No new physical tests.
- Pure Kotlin decoder smoke: 16 assertions passed locally; expected source blob 1b774ce743922ddbc72fbb300c1b3b5f4bd3e874. Equivalent JUnit checks added, full Android CI not yet verified.
- Previous LAB.50 Android CI failed before compilation resolving Android Gradle plugin 8.7.3 in offline mode; workflow write unavailable in prior turn. Do not claim this app change fixes the build infrastructure.

