# Model compatibility audit — Android 0.4.61

Official UE BOOM app compatibility: BOOM 2/3/4, MEGABOOM 3/4, EVERBOOM, EPICBOOM, HYPERBOOM.
Source: https://support.logi.com/hc/en-sg/articles/23464799729943-Which-speakers-are-compatible-with-the-UE-BOOM-app-by-Ultimate-Ears

Existing LabIdentity catalog cites APK 7.22.0.355 classes4.dex and has color codes for every official model. This audit did not re-open the proprietary APK itself.
Independent BoomSwitch power-only evidence: BOOM/BOOM 2/BOOM 3/MEGABOOM/MEGABOOM 3 listed as supported; newer models unconfirmed, HYPERBOOM unconfirmed unsupported.
Source: https://github.com/Shingyx/BoomSwitch

Implemented: standard BLE model-number text recognition on the existing verified identity path; existing numeric color codes take precedence. Bluetooth-name hints are not proof. Official model list and evidence status in settings. No new wire writes, battery capacities, or artwork claims. BOOM 3 verified direct-volume firmware policy remains unchanged.

Next validation: actual devices and firmware for each model; confirm wake/off, volume read/write/readback, battery percentage, identity, reconnect and optional EQ/PartyUp. Never infer wire compatibility solely from names or official app compatibility.

## Cross-model protocol evidence — Android 0.4.62

- BOOM 2: public reverse-engineering of an earlier official APK lists BLECommand, including power C6D6DC0D, battery 2A19, name, firmware and two color characteristics. Physical BOOM 2 GATT dump confirms these identifiers.
  https://github.com/kancelott/ue-boom-2-bt-le-reverse-engineering
- BOOM 3: independent APK reverse engineering and GATT captures confirm matching power/battery UUIDs.
  https://skilo.sh/articles/reversing-ue-boom/
- MEGABOOM 3: independent physical tests confirm seven-byte BLE power payload and explicitly report that historical Classic 02 01 B6 did not power off the tested speaker.
  https://github.com/cordedmink2/ue-speaker-power-control
- BoomSwitch lists working power for BOOM, BOOM 2/3, MEGABOOM/3, and uses the same automatic-host payload for its supported devices; newer models are unconfirmed and HYPERBOOM is listed as unconfirmed unsupported.
  https://github.com/Shingyx/BoomSwitch
  Source pinned at af303e0644b016f6e88db17694eb2c181176e090, BoomClient.kt.
- Older official APK SPP command extraction: https://github.com/countableSet/ue-boom-re
  This is not evidence of identical SPP support on all models.

No original APK bytes or recent decompilation were available in this execution. The existing repo identity catalog is not proof of transport compatibility.
Runtime change: select shared BLE characteristic by exact UUID, required property and preferred service; support battery 2A19 under either standard BAS or legacy UE service, including background sampling. Foreground and scheduled power prefer verified BLE, then paired BLE discovery for other known BOOM families rather than blindly using BOOM 3 Classic OFF. Existing BOOM 3 Classic fallback retained. Bluetooth names may guide discovery but writes require the actual GATT characteristic. No changed packet, fabricated capacity, or new proprietary command. New models are not certified.
