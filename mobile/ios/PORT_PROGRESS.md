# iOS incremental Android port

Baseline iOS: 0.2.2 build 4 (ccb34b01bdfd). Target Android snapshot: 626188a8fbda (0.3.11).
Only branch experiment/mobile-ios-android. Each round ports one Android source commit, records evidence, increments iOS version/build, and uses [ios-port] in the commit message. CI triggers iOS only for that marker. Verify iOS job success including simulator capture before proceeding. If failure, fix same round before next. Do not change Android or main. No simulated hardware claims.

## Current round (pending CI)
- Round 1: 389665d1b0ec — compact dashboard, muted surfaces, 44pt settings and refined speaker card. iOS 0.2.3 build 5.
- Preserve iOS output volume and public CoreBluetooth APIs; Android direct RFCOMM volume and unrestricted system-wide media access are not available through public iOS APIs.

## Remaining source commits (chronological, one per round)
- 5e3caff60815 — expose wake blockers and host recovery.
- 7d55edc14630 — unified neutral dashboard.
- aa398fdab080 — automatic power payload helper.
- c1f066fd0dd6 — automatic BLE wake workflow; state read where supported, superseded by e35955552880.
- ee271308c356 — automatic payload test (can use Swift standalone protocol tests).
- ba0b8d72b655 — single power control, artwork sizing, press feedback.
- 42835a0d50f4 — serialized power and cancel holds.
- cec3db6e8c01 — precomputed Mac-style artwork backdrop.
- ce49ee039987 — layered backdrop and dim state.
- e35955552880 — power evidence lifecycle; do not claim BLE ACK proves audio route.
- 62230243bf29 — expanded media dashboard, gestures, settings; public iOS media limitations.
- 8eb55dd63108 — CI simulator robustness where relevant.
- 3da3bb41e44e — classic/expanded dashboard and crisp icons.
- ef7aac58d773 — Android notification permission only; record not applicable, do not imitate restricted settings.
- 29fb53825fe5 — per-item fade, reversed swipe, haptics and rounded controls.
- d83b95cf0e12 — verified original artwork download, UI feedback, cancellation where applicable.
- b78d2bae7bfd — left gear, inline battery percentage, balanced media spacing.
- 48791d2b9742 — tap speaker on, hold one second off.
- feed30e89c79 — wake loading until confirmed or bounded timeout.
- 626188a8fbda — Android-specific View foreground name collision; record not applicable, verify iOS lifecycle.

Android-only packaging/signing duplicate commits excluded. Log completed source, port SHA and run ID/conclusion in this file in next port commit. Inapplicable items may be documented without empty commits. At most one new applicable source per round.
