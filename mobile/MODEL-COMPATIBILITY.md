# Model compatibility audit — Android 0.4.61

Official UE BOOM app compatibility: BOOM 2/3/4, MEGABOOM 3/4, EVERBOOM, EPICBOOM, HYPERBOOM.
Source: https://support.logi.com/hc/en-sg/articles/23464799729943-Which-speakers-are-compatible-with-the-UE-BOOM-app-by-Ultimate-Ears

Existing LabIdentity catalog cites APK 7.22.0.355 classes4.dex and has color codes for every official model. This audit did not re-open the proprietary APK itself.
Independent BoomSwitch power-only evidence: BOOM/BOOM 2/BOOM 3/MEGABOOM/MEGABOOM 3 listed as supported; newer models unconfirmed, HYPERBOOM unconfirmed unsupported.
Source: https://github.com/Shingyx/BoomSwitch

Implemented: standard BLE model-number text recognition on the existing verified identity path; existing numeric color codes take precedence. Bluetooth-name hints are not proof. Official model list and evidence status in settings. No new wire writes, battery capacities, or artwork claims. BOOM 3 verified direct-volume firmware policy remains unchanged.

Next validation: actual devices and firmware for each model; confirm wake/off, volume read/write/readback, battery percentage, identity, reconnect and optional EQ/PartyUp. Never infer wire compatibility solely from names or official app compatibility.
