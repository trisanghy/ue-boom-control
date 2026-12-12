# iOS consolidated Android + Mac port
Branch experiment/mobile-ios-android only. Latest requested combined port target Android d3c3dedb8120 (0.3.15), Mac main as inspected on 2026-12-12.
Round 1 iOS 0.2.3 (02cc8bd0c7a0), CI 48903610930: device and simulator builds passed; screenshot command failed because batteryState unplugged is invalid. Fixed to discharging.
## Completed round: iOS 0.2.4 build 7
- SHA 4f73cd9f8acbe569ef05cc7dc3c26a2c63854cb8, CI 48909729450: iOS compile, ARM64 unsigned IPA and simulator capture succeeded; Android skipped. No physical speaker test.
## Previous round details
- iOS 0.2.4 build 7: consolidated dashboard, left gear, battery inside icon, speaker tap/hold, asymmetric swipe, themed settings/appearance/device/size popups, automatic zero-host power payload, bounded wake evidence, no MAC/diagnostic UI, credits, public iOS output volume. Mac themed gradient and layered artwork. Simulator capture home/settings/appearance/expanded/size.
- Source changes consolidated rather than replaying obsolete manual-MAC states; verify CI before further code changes.
- Added baked backdrop assets to iOS catalog; popup navigation remains inside one sheet.
## Current round pending CI
- iOS 0.2.5 build 8: Android OriginalArtwork.kt parity group: pinned original PNG, byte length, SHA-256, dimensions, bounded streamed download, cancellation, one cached selection, fallback and explicit retry. Source Android dabe857772c4 / d3c3dedb8120. CI verifies real source PNG and rejects corrupted, truncated and wrong-dimension fixtures. Simulator capture uses bundled fallback; physical/network behavior not verified.
## Remaining
- Validate simulator and real speaker auto-host wake, power retry and gestures; BLE ACK is not proof of power.
- Verify original PNG network path and cache behavior on device; automatic retry/backoff and UI comparison remain.
- Mic monitor with AVAudioEngine, explicit permission and selected output route verification; stop on background/disconnect, device test required.
- Media controls only via supported public iOS APIs: no arbitrary third-party now-playing/timeline or direct RFCOMM firmware volume, speaker voice prompts or sound settings. Consider Apple Music-specific opt-in without claiming cross-app support.
- Review UI on simulator and real devices; no physical hardware test in CI. IPA unsigned unless signing is configured.
