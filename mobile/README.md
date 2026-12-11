# BOOM Control Mobile 0.2.0 — preview

Native mobile port of the macOS BOOM 3 protocol research, on a separate experimental branch. No changes to the macOS app or main. Twenty approved macOS artwork variants (same artwork, not official product photography); persistent selection, matching background, Vietnamese interface. Generate local assets before building: python3 -m venv .art-venv && .art-venv/bin/pip install Pillow==11.3.0 && .art-venv/bin/python prepare-artwork.py. The generator fetches the pinned artwork revision and bundles optimized PNGs offline. No analytics or account.

| Feature | Android 8+ | iOS 16+ |
|---|---|---|
| System media volume | Native AudioManager | Native MPVolumeView |
| Direct speaker volume | SPP 1101, read / write / ACK / readback, 0–31 | Not implemented: no public arbitrary RFCOMM SPP channel |
| Battery | BLE 180F / 2A19 | BLE 2A19 |
| Power | Verified writable BLE characteristic + explicit host MAC; Classic off fallback is a separately chosen action | Verified writable BLE characteristic + explicit host MAC |
| Connection | Explicit paired Classic and separate BLE selection | Explicit BLE selection |
| EQ, firmware, media sessions, schedules | Not implemented | Not implemented |

The host MAC is **not** the speaker MAC. Mobile OSs do not expose their actual Bluetooth MAC to ordinary apps. The advanced manual field requires an independently verified host address already paired with the speaker; if unavailable, remote BLE power may not work. The app does not bypass OS restrictions. GATT acknowledgement does not establish physical power state. A paired Classic device is not necessarily currently connected. No physical BOOM 3 test has been performed for this port. Test on one speaker at a time; confirm the BLE and Classic selections refer to the same physical speaker.

## CI artifacts

GitHub Actions workflow Mobile builds the debug-signed installable Android APK and unsigned iPhoneOS IPA. An unsigned IPA is not installable as-is on ordinary iPhones; valid signing/provisioning or a suitable sideload workflow is required. CI does not publish a release or modify main.

Android: JDK 17, Gradle 8.9, SDK 35. Run gradle :app:testDebugUnitTest :app:assembleDebug from mobile/android. Unit tests verify known packet encoding, unrelated frames, acknowledgements, invalid lengths and placeholder MAC rejection.

iOS: Xcode 16+ and XcodeGen. Run python3 make-icon.py, xcodegen generate, then xcodebuild -project UEBoom.xcodeproj -scheme UEBoom -configuration Release -sdk iphoneos -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build from mobile/ios.

## Hardware acceptance checklist

- Pair BOOM 3 for audio in system settings; confirm the audio route before adjusting system volume.
- Android: select paired Classic speaker; read actual level; adjust one step, mute/unmute and change slider; check readback and timeout behavior.
- Both: grant Bluetooth permission, scan, select the correct BLE device, check characteristic discovery and battery; test disconnect and denied permissions.
- Test BLE power only with independently confirmed host MAC; verify physical state on speaker. Do not infer power from disconnection or ACK.
- Verify on small and large phones, larger text, and real device dark UI. The illustration is not an official product photograph.

Protocol source: ../ue-boom-control/docs/PROTOCOL.vi.md.
