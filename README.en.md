# BOOM Control

<img src="https://raw.githubusercontent.com/trisanghy/ue-boom-control/main/ue-boom-control/Resources/AppIcon.png" width="96" alt="BOOM Control">

Native speaker control for macOS, Android and iOS, focused on Ultimate Ears BOOM 3. Independent project by Nguyễn Trí Sang (trisanghy).

[Tiếng Việt — full feature guide](README.md) · **English** · [Downloads](https://github.com/trisanghy/ue-boom-control/releases) · [CI](https://github.com/trisanghy/ue-boom-control/actions)

## Install

<!-- UE_RELEASES_BEGIN -->
**Current public downloads (automatically synchronized):**

| Platform / channel | Version | Direct download |
|---|---|---|
| Android 8+ · Stable | 0.4.105 | [APK](https://github.com/trisanghy/ue-boom-control/releases/download/android-v0.4.105/BOOM-Control-0.4.105.apk) · [Release](https://github.com/trisanghy/ue-boom-control/releases/tag/android-v0.4.105) |
| Android 8+ · Mobile Preview | 0.4.115 | [APK](https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-android-v0.4.115/BOOM-Control-0.4.115.apk) · [Release](https://github.com/trisanghy/ue-boom-control/releases/tag/mobile-preview-android-v0.4.115) |
| Android · separate LAB app | LAB.132 | [APK](https://github.com/trisanghy/ue-boom-control/releases/download/lab-android-v0.4.35-lab.132/BOOM-Control-0.4.35-lab.132.apk) · [Release](https://github.com/trisanghy/ue-boom-control/releases/tag/lab-android-v0.4.35-lab.132) |
| macOS 13+, Apple Silicon · Stable | 0.4.56 | [DMG](https://github.com/trisanghy/ue-boom-control/releases/download/macos-v0.4.56/UE-Boom-Control-arm64.dmg) · [Release](https://github.com/trisanghy/ue-boom-control/releases/tag/macos-v0.4.56) |
| macOS · Preview | 0.4.72 (build 1003601) | [DMG](https://github.com/trisanghy/ue-boom-control/releases/download/macos-preview-v0.4.72-build1003601/UE-Boom-Control-arm64.dmg) · [Release](https://github.com/trisanghy/ue-boom-control/releases/tag/macos-preview-v0.4.72-build1003601) |
| iOS 16+ · Preview | 0.3.48 | [Unsigned IPA](https://github.com/trisanghy/ue-boom-control/releases/download/ios-v0.3.48/BOOM-Control-0.3.48-unsigned.ipa) · [Release](https://github.com/trisanghy/ue-boom-control/releases/tag/ios-v0.3.48) |
| iOS · separate LAB app | 0.3.13 | [Unsigned IPA](https://github.com/trisanghy/ue-boom-control/releases/download/lab-ios-v0.3.13/BOOM-Control-LAB-unsigned.ipa) · [Release](https://github.com/trisanghy/ue-boom-control/releases/tag/lab-ios-v0.3.13) |

**Already installed on Android?** Use Settings → Check for updates. Prefer your selected channel; Stable can also offer Mobile Preview. Do not uninstall a compatible installation. LAB uses a separate package ID. An available release is not proof of physical Bluetooth testing; consult its release notes. iOS unsigned IPA requires external signing.

[All public releases](https://github.com/trisanghy/ue-boom-control/releases). Drafts, withdrawn releases, voice packs, archived bundles and releases without an uploaded installer and checksum manifest are excluded.
<!-- UE_RELEASES_END -->

<!-- UE_BUILD_BEGIN -->
**Latest successful branch build: 0.4.56** · [CI](https://github.com/trisanghy/ue-boom-control/actions/runs/52509983166) · Source `96cb0d1ba1f8`

*UI capture did not complete for this build; see CI logs. / Chưa hoàn tất chụp ảnh cho bản này.*
<!-- UE_BUILD_END -->

Mac: use the [Stable-first automatic installer](https://github.com/trisanghy/ue-boom-control/blob/main/ue-boom-control/scripts/install-mac-stable.sh). A verified branch DMG is used only when no matching Stable release exists. The DMG is ad-hoc signed, not notarized; full media support depends on a compatible helper. Android: install the APK, grant Bluetooth permission, then use Settings → Check for updates. Update in place only with the matching signature. iOS: sign and provision the IPA using a supported installation workflow; downloading alone does not install it.

## First use
Pair your speaker in system Bluetooth settings and confirm audio playback. Open Settings, select the paired speaker (Mac and Android), verify its BLE control link; on iOS select the verified BLE peripheral. Audio routing and BLE control are distinct. Read battery and adjust one volume step before trying remote power. Bluetooth Standby may be necessary. Never guess the host MAC or send commands to an unverified device.

## Features and how to use them
| Feature | macOS | Android | iOS |
|---|---|---|---|
| Remote power and BLE battery percentage | Yes | Yes | BLE, subject to verification |
| Direct firmware volume / mute | RFCOMM | RFCOMM | No public arbitrary SPP |
| System output volume | Yes | When routed | MPVolumeView |
| Track controls, metadata and seek | Compatible helper | MediaSession permission | In music app |
| Microphone and spectrum | — | Microphone permission; experimental spectrum | — |
| Voice battery announcement and power sounds | Yes | Yes | — |
| Automatic schedules | App running/Mac awake | Android background/alarm permissions | — |
| Battery history and estimates | — | Yes | BLE percentage trend |
| Voltage/current-based runtime | — | Verified BOOM 3 firmware 1.4.38 | — |
| Model, color, name, firmware/serial | Connection info | Read supported fields, verified rename | BLE identity |
| Artwork and size controls | 20 variants, custom photo | 20 variants | 20 variants |
| Quick controls | Menu bar | Widgets and Quick Settings | — |
| Updates | DMG installer | Verified APK | IPA download; external signing |

**Power/volume:** tap the speaker body or power button; on Android hold the body for about one second to turn off. Tap or hold the +/− regions, or use the slider. Mac has separate speaker and system volume controls, arrow shortcuts, and Space for media. Android uses direct 32-step volume on verified firmware and checks readback. A sent command is not proof of physical power state.

**Battery:** open the Android battery icon or Settings → Battery management to view battery percentage, charge history, voltage, remaining capacity and current-based estimated runtime. The estimate uses 3,200 mAh design capacity and valid recent discharge samples; cached and provisional values are distinguished. Current units are not meter-calibrated. A reading above 4.25 V while charging warrants disconnecting the charger and checking with suitable equipment. iOS shows BLE percentage history and trend, not voltage or current.

**Music:** allow media access on Android and start playback in a supported player. Use previous/play-pause/next and seek when available. Microphone requires permission; cover background, haptics, full-screen and spectrum are optional. macOS uses a compatible media helper. iOS media remains in the player.

**Appearance and identity:** choose a finish and size; mobile fetches the selected full PNG only, with lightweight previews and hash verification. Android reads available device information and supports verified rename on BOOM 3/MEGABOOM 3. A display alias is local only. Mac supports custom photo, English/Vietnamese, menu bar/Dock settings and launch-at-login.

**Schedules:** open the clock/schedule panel, choose action/time/repeat and enable. Android background execution depends on OS permissions; Mac must remain awake with the app running. Media schedules require the matching audio route. Android also has quick controls, optional low-battery announcement and idle auto-off while open.

## Actual application screenshots
CI captures running app UI, not AI-generated mockups. The Mac uses labeled sample data; Android/iOS emulators do not have a physical speaker connected.

<!-- UE_MOBILE_GALLERY_BEGIN -->
**Android 0.4.115** · [Capture release](https://github.com/trisanghy/ue-boom-control/releases/tag/mobile-preview-android-v0.4.115)

| Home | Settings | Appearance |
|---|---|---|
| <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-android-v0.4.115/android-01-home.png" width="240" alt="Android 0.4.115 - Home"> | <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-android-v0.4.115/android-04-settings.png" width="240" alt="Android 0.4.115 - Settings"> | <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-android-v0.4.115/android-05-appearance.png" width="240" alt="Android 0.4.115 - Appearance"> |

**iOS 0.3.38** · [Capture release](https://github.com/trisanghy/ue-boom-control/releases/tag/mobile-preview-ios-v0.3.38)

| Home | Settings | Appearance |
|---|---|---|
| <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-ios-v0.3.38/ios-01-home.png" width="240" alt="iOS 0.3.38 - Home"> | <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-ios-v0.3.38/ios-02-settings.png" width="240" alt="iOS 0.3.38 - Settings"> | <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-ios-v0.3.38/ios-03-appearance.png" width="240" alt="iOS 0.3.38 - Appearance"> |
<!-- UE_MOBILE_GALLERY_END -->

<!-- UE_GALLERY_BEGIN -->
**Screenshot source:** `567e4d562215` · [CI capture](https://github.com/trisanghy/ue-boom-control/actions/runs/49924268423) · [Provenance](ue-boom-control/screenshots/BUILD.md)

| English | Vietnamese |
|---|---|
| ![main English](ue-boom-control/screenshots/main-en.png?v=567e4d562215) | ![main Vietnamese](ue-boom-control/screenshots/main-vi.png?v=567e4d562215) |
| ![main-disconnected English](ue-boom-control/screenshots/main-disconnected-en.png?v=567e4d562215) | ![main-disconnected Vietnamese](ue-boom-control/screenshots/main-disconnected-vi.png?v=567e4d562215) |
| ![speaker English](ue-boom-control/screenshots/speaker-en.png?v=567e4d562215) | ![speaker Vietnamese](ue-boom-control/screenshots/speaker-vi.png?v=567e4d562215) |
| ![device English](ue-boom-control/screenshots/device-en.png?v=567e4d562215) | ![device Vietnamese](ue-boom-control/screenshots/device-vi.png?v=567e4d562215) |
| ![paired English](ue-boom-control/screenshots/paired-en.png?v=567e4d562215) | ![paired Vietnamese](ue-boom-control/screenshots/paired-vi.png?v=567e4d562215) |
| ![actions English](ue-boom-control/screenshots/actions-en.png?v=567e4d562215) | ![actions Vietnamese](ue-boom-control/screenshots/actions-vi.png?v=567e4d562215) |
| ![media English](ue-boom-control/screenshots/media-en.png?v=567e4d562215) | ![media Vietnamese](ue-boom-control/screenshots/media-vi.png?v=567e4d562215) |
| ![schedule English](ue-boom-control/screenshots/schedule-en.png?v=567e4d562215) | ![schedule Vietnamese](ue-boom-control/screenshots/schedule-vi.png?v=567e4d562215) |
| ![settings English](ue-boom-control/screenshots/settings-en.png?v=567e4d562215) | ![settings Vietnamese](ue-boom-control/screenshots/settings-vi.png?v=567e4d562215) |
| ![settings-advanced English](ue-boom-control/screenshots/settings-advanced-en.png?v=567e4d562215) | ![settings-advanced Vietnamese](ue-boom-control/screenshots/settings-advanced-vi.png?v=567e4d562215) |
| ![appearance English](ue-boom-control/screenshots/appearance-en.png?v=567e4d562215) | ![appearance Vietnamese](ue-boom-control/screenshots/appearance-vi.png?v=567e4d562215) |
<!-- UE_GALLERY_END -->

## Troubleshooting and engineering
Check pairing, permissions and the selected audio route before using control commands. Remote power may require Bluetooth Standby and verified host identity. Never infer power from an ACK or disconnect alone. Missing battery estimates require valid observations, not invented values. If an APK update fails, use the verified release and matching signature; do not uninstall unless necessary. Unsigned IPA requires signing.

[Complete Vietnamese instructions](README.md) · [Mobile build and testing](https://github.com/trisanghy/ue-boom-control/blob/main/mobile/README.md) · [Protocol EN](https://github.com/trisanghy/ue-boom-control/blob/main/ue-boom-control/docs/PROTOCOL.en.md) · [Protocol VI](https://github.com/trisanghy/ue-boom-control/blob/main/ue-boom-control/docs/PROTOCOL.vi.md) · [Issues](https://github.com/trisanghy/ue-boom-control/issues).

No account required. Local speaker settings, schedules and battery history; GitHub downloads for artwork and updates. This is not an official Logitech app. No claim of support for all UE models, EQ, firmware updates, PartyUp or charger control.
