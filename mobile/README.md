# BOOM Control Android — main / stable

Android 0.4.55 (build 83) is imported byte-for-byte from verified source `e9fd6355530150398b442ef321bf0698388fe6aa`. macOS remains on main, iOS and LAB remain on separate branches.

[Full user guide](../README.md) · [Android APK](https://github.com/trisanghy/ue-boom-control/releases/tag/android-v0.4.55) · [CI verification](https://github.com/trisanghy/ue-boom-control/actions/runs/49101162239)

Build from repository root (JDK 17, Gradle 8.9, Android SDK 35):
```bash
python3 -m venv .art-venv
.art-venv/bin/pip install Pillow==11.3.0
.art-venv/bin/python mobile/prepare-artwork.py
cd mobile/android
gradle --no-daemon :app:testDebugUnitTest :app:assembleDebug
```
The shared artwork generator also produces generated iOS assets; no iOS app source is imported. It uses the pinned approved artwork revision. Local debug keys do not necessarily match the stable APK signing key. Stable promotion preserves the already verified signed binary and checksum.

iOS preview: [experimental mobile branch](https://github.com/trisanghy/ue-boom-control/tree/experiment/mobile-ios-android/mobile/ios). LAB stays separate.
