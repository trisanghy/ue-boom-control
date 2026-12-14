# iOS consolidated Android + Mac port
Branch experiment/mobile-ios-android only. Latest requested combined port target Android d3c3dedb8120 (0.3.15), Mac main as inspected on 2026-12-12.
Round 1 iOS 0.2.3 (02cc8bd0c7a0), CI 48903610930: device and simulator builds passed; screenshot command failed because batteryState unplugged is invalid. Fixed to discharging.
## Completed round: iOS 0.2.4 build 7
- SHA 4f73cd9f8acbe569ef05cc7dc3c26a2c63854cb8, CI 48909729450: iOS compile, ARM64 unsigned IPA and simulator capture succeeded; Android skipped. No physical speaker test.
## Previous round details
- iOS 0.2.4 build 7: consolidated dashboard, left gear, battery inside icon, speaker tap/hold, asymmetric swipe, themed settings/appearance/device/size popups, automatic zero-host power payload, bounded wake evidence, no MAC/diagnostic UI, credits, public iOS output volume. Mac themed gradient and layered artwork. Simulator capture home/settings/appearance/expanded/size.
- Source changes consolidated rather than replaying obsolete manual-MAC states; verify CI before further code changes.
- Added baked backdrop assets to iOS catalog; popup navigation remains inside one sheet.
## Completed round 1/20: iOS 0.2.5 build 8
- SHA 5bf58fa63d18aa054cdd7e2475dcbd30924058f7, CI 48911616624: artwork integrity tests, ARM64 unsigned IPA and simulator capture all passed; Android skipped.
## Previous round details
- iOS 0.2.5 build 8: Android OriginalArtwork.kt parity group: pinned original PNG, byte length, SHA-256, dimensions, bounded streamed download, cancellation, one cached selection, fallback and explicit retry. Source Android dabe857772c4 / d3c3dedb8120. CI verifies real source PNG and rejects corrupted, truncated and wrong-dimension fixtures. Simulator capture uses bundled fallback; physical/network behavior not verified.
## Completed round 2/20: iOS 0.2.6 build 9
- SHA 057e3fbef60154f949115302232ad1ac600cd13f, CI 48912933990: integrity and geometry checks, ARM64 unsigned IPA and simulator capture succeeded. IPA artifact 16589471709; screenshots 16590588232.
- iOS 0.2.6 build 9: user-priority Android dashboard geometry and chrome parity. Reference Android 0.3.15 SHA d3c3dedb8120, CI 48908944556 screenshots artifact 16588716314 inspected. Legacy hero card, full-width power, centered artwork 180:248.4 canvas, Android accent, circular gear, neutral dimmed background, compact expanded layout, system volume and real route picker. Simulator volume read-only; physical iOS uses MPVolumeView. No fake media/mic or firmware volume controls. Geometry assertions added; simulator comparison pending.
## Completed round 3/20: iOS 0.2.7 build 10
- SHA fa63fc8b03eaaaca24b2df635208325517976f78, CI 48923993888: integrity/geometry/battery checks, ARM64 unsigned IPA and simulator capture passed; no physical BLE test. IPA artifact 16594817026; screenshots 16595405990.
## Previous round details
- iOS 0.2.7 build 10: battery indicator matches Android compact 36x18 / external percentage style; actual level fill instead of fixed 75% icon, unknown state and accessible last-read time. Mac main 365d081a0697 target-scoped polling reference. Reset poll state on selection changes, throttle manual and automatic attempts, avoid background discovery from polling, reject mismatched characteristic callbacks and power-task battery events. Added pure Swift polling and fill tests. No physical BLE test; simulator capture pending.
## Current round 4/20 pending CI
- iOS 0.2.8 build 11: user-priority power button transport/lifecycle parity. Android Protocol.kt automaticPower and PowerPolicy.kt (d3c3dedb8120); Mac main 365d081a0697 forcePower/powerWasSent/run/finish. Serialized target-scoped power intent queued behind a battery read, single GATT submission, service identity deduplication, characteristic identity guard, bounded wait for write-without-response readiness, foreground cancellation of unsent operations, 12s wake spinner/45s intent expiry using uptime, exact unique Bluetooth route-name heuristic (not physical confirmation), power off/on progress UI. Battery timeout 9s. Pure Swift payload/intent/route assertions in CI. Real speaker/route and callback race behavior require device test. No RFCOMM or third-party media control.
## Current user-requested rebuild: iOS 0.3.0 build 12
- Source HEAD 70603586ecfc (0.2.8). Rebuild scoped artwork touch handling using native recognizers, single tap/hold/swipe arbitration, top-of-scroll guard, explicit mode toggle and reduced-motion support. No global dashboard swipe intercepting sliders or scrolling. Stable opacity transition; isolated press state.
- BLE scan advertisement changes are buffered and published at most every 500ms, RSSI bucketed, nonconnectable entries excluded; logs no longer invalidate views. Route polling split from intent tick; volume KVO and deduplicated assignments. Recover a completed drain if callback is missing.
- Decode verified full PNG off main using ImageIO. No simulated performance measurement or real speaker claims. Pure Swift gesture assertions added; CI pending.
## Remaining
- Validate simulator and real speaker auto-host wake, power retry and gestures; BLE ACK is not proof of power.
- Verify original PNG network path and cache behavior on device; automatic retry/backoff and UI comparison remain.
- Mic monitor with AVAudioEngine, explicit permission and selected output route verification; stop on background/disconnect, device test required.
- Media controls only via supported public iOS APIs: no arbitrary third-party now-playing/timeline or direct RFCOMM firmware volume, speaker voice prompts or sound settings. Consider Apple Music-specific opt-in without claiming cross-app support.
- Review UI on simulator and real devices; no physical hardware test in CI. IPA unsigned unless signing is configured.

## iOS 0.3.5 build 17 — Android 0.4.44 / LAB.44 review
- Ported actual BLE SOC history per verified UUID, bounded persistence and time-scaled graph with gaps; explicit conservative SOC-only discharge trend. No fabricated voltage, current or plug state. Android approved current-based forecast and direct32 require RFCOMM not exposed by this iOS transport; intentionally not claimed as ported. Regression assertions added. Device testing and CI pending.

## iOS 0.3.6 build 18 — direct IPA updates
- Settings: compare numeric iOS-only release tags, download exact versioned unsigned IPA, verify file size and SHA-256, share/save via iOS system sheet, cancel and retry. CI publishes versioned iOS prerelease and checksum after package verification. No automatic installation or signing claimed. Added policy tests; real network and device validation pending.

## iOS 0.3.7 build 19 — Android lightweight artwork parity
- Both mobile builds use byte-identical 768px preview, 256px thumbnail and 360x780 backdrop from pinned artwork revision. No full PNG datasets in iOS asset catalog; stale datasets removed. Selected original fetched on demand, bounded and validated by exact PNG byte count, SHA-256 and dimensions, then one retained cache file. Offline preview and manual retry preserved. CI checks 60 shared preview assets. Release permission failure no longer blocks simulator checks. Device network and final IPA size pending CI.

## iOS 0.3.8 build 20 — connected audio route and BLE discovery
- User evidence: audio route NTS UE BOOM, recovered=0 and unnamed BLE advertisements. Show audio connection separately from verified control; avoid automatic rescans after existing selection or completed discovery. Surface nearby unidentified candidates even with all-BLE off. Read-only GATT probe detects exact UE power characteristic, never writes or silently binds unknown peripheral. Explicit selection required; no inferred FE61 identity. Tests added; physical validation pending.

## iOS 0.3.9 build 21 — real BOOM 3 discovery evidence
- User device 7C2D5B advertised FE61 and exposed service 61FE, exact power characteristic and battery 2A19 (95%). FE61 becomes a candidate hint, not identity proof. Auto-probe once when one FE61 candidate and a UE audio route exist, read-only GATT; user selects verified target explicitly. Read actual 2A00 name on selection to avoid generic BOOM 3 route mismatch. No automatic power write. Added hint tests. Real behavior pending.
