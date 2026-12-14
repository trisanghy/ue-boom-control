# BOOM Control

<img src="https://raw.githubusercontent.com/trisanghy/ue-boom-control/main/ue-boom-control/Resources/AppIcon.png" width="96" alt="BOOM Control">

Native speaker control for macOS, Android and iOS, focused on Ultimate Ears BOOM 3. Independent project by Nguyễn Trí Sang (trisanghy).

[Tiếng Việt — full feature guide](README.md) · **English** · [Downloads](https://github.com/trisanghy/ue-boom-control/releases) · [CI](https://github.com/trisanghy/ue-boom-control/actions)

## Install

**Current releases:** Android **0.4.84**, macOS **0.4.52**; iOS **0.3.22** is an unsigned preview.

| Platform | Version | Direct download |
|---|---|---|
| macOS 13+, Apple Silicon | 0.4.52 | [DMG](https://github.com/trisanghy/ue-boom-control/releases/download/macos-v0.4.52/UE-Boom-Control-arm64.dmg) |
| Android 8+ | 0.4.84 | [APK](https://github.com/trisanghy/ue-boom-control/releases/download/android-v0.4.84/BOOM-Control-0.4.84.apk) |
| iOS 16+ | 0.3.22 | [Unsigned IPA](https://github.com/trisanghy/ue-boom-control/releases/download/ios-v0.3.22/BOOM-Control-0.3.22-unsigned.ipa) |

**Upgrading from Android 0.4.82:** Settings → Check for updates. CI verified matching signing certificate and package ID and increasing versionCode. Do not uninstall a compatible installation. Incompatible 0.4.83 was hidden. [Recovery CI](https://github.com/trisanghy/ue-boom-control/actions/runs/49267476779). Physical installation has not been tested.

**Previews:** [Mobile 0.4.85](https://github.com/trisanghy/ue-boom-control/releases/tag/mobile-preview-android-v0.4.85) · [NTS LAB.101](https://github.com/trisanghy/ue-boom-control/releases/tag/lab-android-v0.4.35-lab.101). LAB has a separate package ID. [All releases](https://github.com/trisanghy/ue-boom-control/releases). Music LED supports BOOM 3 firmware 1.4.38, not iOS. The mobile-stable-v0.4.82 bundle is archived.

<!-- UE_BUILD_BEGIN -->
**Latest successful branch build: 0.4.52** · [CI](https://github.com/trisanghy/ue-boom-control/actions/runs/49266022547) · Source `8ee4eeb31fc8`
<!-- UE_BUILD_END -->

Mac: open the DMG and copy the app into Applications, or use the [verified installer script](https://github.com/trisanghy/ue-boom-control/blob/main/ue-boom-control/scripts/install.sh). The DMG is ad-hoc signed, not notarized; full media support depends on a compatible helper. Android: install the APK, grant Bluetooth permission, then use Settings → Check for updates. Update in place only with the matching signature. iOS: sign and provision the IPA using a supported installation workflow; downloading alone does not install it.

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

- [Android 0.4.55 capture](https://github.com/trisanghy/ue-boom-control/actions/runs/49101162239/artifacts/16671241157)
- [iOS 0.3.12 capture](https://github.com/trisanghy/ue-boom-control/actions/runs/49101162239/artifacts/16671267295)
- [Fresh capture workflow](https://github.com/trisanghy/ue-boom-control/actions); new captures have been published to versioned releases with BUILD.txt.

| Android 0.4.55 | iOS 0.3.12 |
|---|---|
| <img src="https://github.com/trisanghy/ue-boom-control/releases/download/android-v0.4.55/android-01-home.png" width="240" alt="Android home"> | <img src="https://github.com/trisanghy/ue-boom-control/releases/download/ios-v0.3.12/ios-01-home.png" width="240" alt="iOS home"> |
| <img src="https://github.com/trisanghy/ue-boom-control/releases/download/android-v0.4.55/android-04-settings.png" width="240" alt="Android settings"> | <img src="https://github.com/trisanghy/ue-boom-control/releases/download/ios-v0.3.12/ios-02-settings.png" width="240" alt="iOS settings"> |

<!-- UE_GALLERY_BEGIN -->
**Screenshot source:** `8ee4eeb31fc8` · [CI capture](https://github.com/trisanghy/ue-boom-control/actions/runs/49266022547) · [Provenance](ue-boom-control/screenshots/BUILD.md)

| English | Vietnamese |
|---|---|
| ![main English](ue-boom-control/screenshots/main-en.png?v=8ee4eeb31fc8) | ![main Vietnamese](ue-boom-control/screenshots/main-vi.png?v=8ee4eeb31fc8) |
| ![main-disconnected English](ue-boom-control/screenshots/main-disconnected-en.png?v=8ee4eeb31fc8) | ![main-disconnected Vietnamese](ue-boom-control/screenshots/main-disconnected-vi.png?v=8ee4eeb31fc8) |
| ![speaker English](ue-boom-control/screenshots/speaker-en.png?v=8ee4eeb31fc8) | ![speaker Vietnamese](ue-boom-control/screenshots/speaker-vi.png?v=8ee4eeb31fc8) |
| ![device English](ue-boom-control/screenshots/device-en.png?v=8ee4eeb31fc8) | ![device Vietnamese](ue-boom-control/screenshots/device-vi.png?v=8ee4eeb31fc8) |
| ![paired English](ue-boom-control/screenshots/paired-en.png?v=8ee4eeb31fc8) | ![paired Vietnamese](ue-boom-control/screenshots/paired-vi.png?v=8ee4eeb31fc8) |
| ![actions English](ue-boom-control/screenshots/actions-en.png?v=8ee4eeb31fc8) | ![actions Vietnamese](ue-boom-control/screenshots/actions-vi.png?v=8ee4eeb31fc8) |
| ![media English](ue-boom-control/screenshots/media-en.png?v=8ee4eeb31fc8) | ![media Vietnamese](ue-boom-control/screenshots/media-vi.png?v=8ee4eeb31fc8) |
| ![schedule English](ue-boom-control/screenshots/schedule-en.png?v=8ee4eeb31fc8) | ![schedule Vietnamese](ue-boom-control/screenshots/schedule-vi.png?v=8ee4eeb31fc8) |
| ![settings English](ue-boom-control/screenshots/settings-en.png?v=8ee4eeb31fc8) | ![settings Vietnamese](ue-boom-control/screenshots/settings-vi.png?v=8ee4eeb31fc8) |
| ![settings-advanced English](ue-boom-control/screenshots/settings-advanced-en.png?v=8ee4eeb31fc8) | ![settings-advanced Vietnamese](ue-boom-control/screenshots/settings-advanced-vi.png?v=8ee4eeb31fc8) |
| ![appearance English](ue-boom-control/screenshots/appearance-en.png?v=8ee4eeb31fc8) | ![appearance Vietnamese](ue-boom-control/screenshots/appearance-vi.png?v=8ee4eeb31fc8) |
<!-- UE_GALLERY_END -->

## Troubleshooting and engineering
Check pairing, permissions and the selected audio route before using control commands. Remote power may require Bluetooth Standby and verified host identity. Never infer power from an ACK or disconnect alone. Missing battery estimates require valid observations, not invented values. If an APK update fails, use the verified release and matching signature; do not uninstall unless necessary. Unsigned IPA requires signing.

[Complete Vietnamese instructions](README.md) · [Mobile build and testing](https://github.com/trisanghy/ue-boom-control/blob/main/mobile/README.md) · [Protocol EN](https://github.com/trisanghy/ue-boom-control/blob/main/ue-boom-control/docs/PROTOCOL.en.md) · [Protocol VI](https://github.com/trisanghy/ue-boom-control/blob/main/ue-boom-control/docs/PROTOCOL.vi.md) · [Issues](https://github.com/trisanghy/ue-boom-control/issues).

No account required. Local speaker settings, schedules and battery history; GitHub downloads for artwork and updates. This is not an official Logitech app. No claim of support for all UE models, EQ, firmware updates, PartyUp or charger control.
