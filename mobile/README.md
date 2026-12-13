# BOOM Control Mobile

[Hướng dẫn đầy đủ bằng tiếng Việt](../README.md) · [English](../README.en.md) · [Releases](https://github.com/trisanghy/ue-boom-control/releases) · [Actions](https://github.com/trisanghy/ue-boom-control/actions)

Ứng dụng native Android (Kotlin) và iOS (SwiftUI) trên nhánh `experiment/mobile-ios-android`. Mục tiêu chính là BOOM 3. Không đồng nhất điều khiển âm lượng hệ thống với âm lượng firmware loa.

## Tải và sử dụng

- Android 8+: [APK đã phát hành 0.4.52](https://github.com/trisanghy/ue-boom-control/releases/tag/android-v0.4.52); bản sửa 0.4.55 đang qua CI. Cài đè nếu chữ ký khớp. Cài đặt → Kiểm tra và tải bản cập nhật sẽ kiểm tra SHA-256 và chữ ký.
- iOS 16+: [IPA ARM64 0.3.12 chưa ký](https://github.com/trisanghy/ue-boom-control/releases/tag/ios-v0.3.12). Cần ký/provisioning trước khi cài. App hỗ trợ tải/chia sẻ IPA, không tự cài đè.
- Ghép đôi trong Bluetooth hệ thống, phát nhạc, chọn loa trong app, xác minh BLE. Không gửi lệnh nguồn tới thiết bị chưa nhận diện. Host MAC không phải MAC loa.

## Android
- Nguồn BLE/Classic; âm lượng RFCOMM, +/− nhấn giữ, slider, mute/unmute; xác nhận readback. Trên BOOM 3 firmware 1.4.38 ưu tiên mã đặt trực tiếp; firmware khác giữ cơ chế tương thích.
- Điều khiển MediaSession (tên bài, nghệ sĩ, cover, tua, phát/dừng, bài trước/sau), micro, Spectrum thử nghiệm, nền cover, rung, toàn màn hình.
- Quản lý pin qua biểu tượng pin hoặc Cài đặt: % pin, lịch sử 6h/24h/7 ngày, điện áp, trạng thái sạc, dự báo thời lượng theo dòng xả và lịch sử, dung lượng còn lại ước tính, phiên sạc. Mẫu dòng xả 5 phút và cache riêng theo loa; đơn vị dòng chưa hiệu chuẩn. BLE nền chỉ lấy % pin.
- Thông tin model/màu/serial/firmware/revision theo phản hồi thực; đổi tên thật có xác nhận lại, tên riêng chỉ cục bộ.
- Lịch nguồn/âm lượng/media, lặp ngày/tuần/tháng, tự tắt khi ngừng nhạc lúc app mở, loa đọc pin, âm báo, widget, Quick Settings.
- 20 mẫu ảnh, tự chọn theo màu đã nhận diện, kích thước ảnh/nút, đảo vị trí nguồn/micro. Ảnh gốc tải theo lựa chọn, có preview offline.
- Không công bố hỗ trợ mọi model, EQ, firmware update hoặc điều khiển sạc.

## iOS
- BLE: nhận diện thiết bị, chọn loa, đọc pin và điều khiển nguồn khi đủ điều kiện xác minh. Đường âm thanh iOS riêng với BLE.
- MPVolumeView và bộ chọn đầu ra hệ thống; không có RFCOMM tùy ý, không giả định đã đọc âm lượng firmware.
- Lịch sử % pin, dự báo theo xu hướng, chưa có điện áp/dòng xả, không giả lập dữ liệu thiếu.
- Giao diện chính/mở rộng, 20 mẫu ảnh, kích thước, rung, toàn màn hình, tùy chọn tự đọc pin.
- Tải IPA và lưu vào Tệp; cần ký ngoài app. Media điều khiển trong trình phát iOS.

## Tự build

Từ gốc repo:

```bash
git clone --branch experiment/mobile-ios-android --single-branch https://github.com/trisanghy/ue-boom-control.git
cd ue-boom-control
python3 -m venv .art-venv
.art-venv/bin/pip install Pillow==11.3.0
.art-venv/bin/python mobile/prepare-artwork.py
```

Android (JDK 17, Gradle 8.9, SDK 35/build-tools 35.0.0):
```bash
cd mobile/android
gradle --no-daemon :app:testDebugUnitTest :app:assembleDebug
```
APK debug tại `app/build/outputs/apk/debug/app-debug.apk`. Debug key tự tạo không mặc nhiên trùng chữ ký bản CI. Không chia sẻ khóa riêng.

iOS (macOS, Xcode 16+ và XcodeGen):
```bash
cd mobile/ios
python3 prepare-original-metadata.py
python3 make-icon.py
xcodegen generate
xcodebuild -project UEBoom.xcodeproj -scheme UEBoom -configuration Release -sdk iphoneos -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO build
```
CI đóng gói ứng dụng ARM64 thành IPA chưa ký và kiểm tra SHA-256.

## Kiểm thử và ảnh chụp thật

[CI mobile](https://github.com/trisanghy/ue-boom-control/actions/workflows/mobile.yml) chạy test, build, ký APK, kiểm tra checksum, tạo ảnh qua adb screencap / xcrun simctl. Không dùng mockup AI.

- [Ảnh Android 0.4.52 (emulator)](https://github.com/trisanghy/ue-boom-control/actions/runs/49081150994/artifacts/16662387566)
- [Ảnh iOS 0.3.12 (simulator)](https://github.com/trisanghy/ue-boom-control/actions/runs/49081150994/artifacts/16662004137)
- CI mới công bố ảnh PNG có tiền tố android-/ios- và BUILD.txt trên trang release đúng phiên bản sau khi chụp thành công.
- CI không có loa thật. Khi thử phần cứng: kiểm tra ghép đôi/đầu ra, BLE đúng loa, đọc pin, +/− và slider, giữ nút, mute/unmute, nguồn, đổi tên và đọc lại, sạc/rút sạc, lịch, mất kết nối và quyền bị từ chối. Không suy ra trạng thái nguồn chỉ từ ACK.

[Giao thức VI](https://github.com/trisanghy/ue-boom-control/blob/main/ue-boom-control/docs/PROTOCOL.vi.md) · [Báo lỗi](https://github.com/trisanghy/ue-boom-control/issues)
