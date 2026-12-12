# iOS consolidated Android + Mac port
Branch experiment/mobile-ios-android only. Latest requested combined port target Android d3c3dedb8120 (0.3.15), Mac main as inspected on 2026-12-12.
Round 1 iOS 0.2.3 (02cc8bd0c7a0), CI 48903610930: device and simulator builds passed; screenshot command failed because batteryState unplugged is invalid. Fixed to discharging.
## Current round pending CI
- iOS 0.2.4 build 7: consolidated dashboard, left gear, battery inside icon, speaker tap/hold, asymmetric swipe, themed settings/appearance/device/size popups, automatic zero-host power payload, bounded wake evidence, no MAC/diagnostic UI, credits, public iOS output volume. Mac themed gradient and layered artwork. Simulator capture home/settings/appearance/expanded/size.
- Source changes consolidated rather than replaying obsolete manual-MAC states; verify CI before further code changes.
- Added baked backdrop assets to iOS catalog; popup navigation remains inside one sheet.
## Remaining
- Validate simulator and real speaker auto-host wake, power retry and gestures; BLE ACK is not proof of power.
- Verified selected original PNG download/cache, original artwork asset verification.
- Mic monitor with AVAudioEngine, explicit permission and selected output route verification; stop on background/disconnect, device test required.
- Media controls only via supported public iOS APIs: no arbitrary third-party now-playing/timeline or direct RFCOMM firmware volume, speaker voice prompts or sound settings. Consider Apple Music-specific opt-in without claiming cross-app support.
- Review UI on simulator and real devices; no physical hardware test in CI. IPA unsigned unless signing is configured.
