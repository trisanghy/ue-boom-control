# BOOM Control

<img src="https://raw.githubusercontent.com/trisanghy/ue-boom-control/main/ue-boom-control/Resources/AppIcon.png" width="96" alt="BOOM Control">

**Điều khiển loa Ultimate Ears từ Mac, Android và iPhone.** Một ứng dụng độc lập của Nguyễn Trí Sang (trisanghy), giao diện trực quan, tập trung vào BOOM 3.

**Tiếng Việt** · [English](README.en.md) · [Tải ứng dụng](https://github.com/trisanghy/ue-boom-control/releases) · [CI](https://github.com/trisanghy/ue-boom-control/actions) · [Mã nguồn mobile](https://github.com/trisanghy/ue-boom-control/tree/main/mobile)

## Tải và cài đặt

<!-- UE_RELEASES_BEGIN -->
**Bản tải công khai hiện tại (tự động đồng bộ):**

| Nền tảng / kênh | Phiên bản | Tải trực tiếp |
|---|---|---|
| Android 8+ · Stable | 0.4.105 | [APK](https://github.com/trisanghy/ue-boom-control/releases/download/android-v0.4.105/BOOM-Control-0.4.105.apk) · [Chi tiết](https://github.com/trisanghy/ue-boom-control/releases/tag/android-v0.4.105) |
| Android 8+ · Mobile Preview | 0.4.115 | [APK](https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-android-v0.4.115/BOOM-Control-0.4.115.apk) · [Chi tiết](https://github.com/trisanghy/ue-boom-control/releases/tag/mobile-preview-android-v0.4.115) |
| Android · LAB riêng | LAB.132 | [APK](https://github.com/trisanghy/ue-boom-control/releases/download/lab-android-v0.4.35-lab.132/BOOM-Control-0.4.35-lab.132.apk) · [Chi tiết](https://github.com/trisanghy/ue-boom-control/releases/tag/lab-android-v0.4.35-lab.132) |
| macOS 13+, Apple Silicon · Stable | 0.4.56 | [DMG](https://github.com/trisanghy/ue-boom-control/releases/download/macos-v0.4.56/UE-Boom-Control-arm64.dmg) · [Chi tiết](https://github.com/trisanghy/ue-boom-control/releases/tag/macos-v0.4.56) |
| macOS · Preview | 0.4.72 (build 1003601) | [DMG](https://github.com/trisanghy/ue-boom-control/releases/download/macos-preview-v0.4.72-build1003601/UE-Boom-Control-arm64.dmg) · [Chi tiết](https://github.com/trisanghy/ue-boom-control/releases/tag/macos-preview-v0.4.72-build1003601) |
| iOS 16+ · Preview | 0.3.48 | [IPA chưa ký](https://github.com/trisanghy/ue-boom-control/releases/download/ios-v0.3.48/BOOM-Control-0.3.48-unsigned.ipa) · [Chi tiết](https://github.com/trisanghy/ue-boom-control/releases/tag/ios-v0.3.48) |
| iOS · LAB riêng | 0.3.13 | [IPA chưa ký](https://github.com/trisanghy/ue-boom-control/releases/download/lab-ios-v0.3.13/BOOM-Control-LAB-unsigned.ipa) · [Chi tiết](https://github.com/trisanghy/ue-boom-control/releases/tag/lab-ios-v0.3.13) |

**Đã cài Android?** Vào Cài đặt → Kiểm tra và tải bản cập nhật. Ưu tiên kênh đang chọn; Stable có thể chọn thêm Mobile Preview. Không gỡ bản có chữ ký tương thích. LAB có định danh riêng. Có release không đồng nghĩa đã kiểm thử Bluetooth trên loa thật; xem ghi chú từng bản. IPA chưa ký cần ký ngoài.

[Tất cả bản phát hành công khai](https://github.com/trisanghy/ue-boom-control/releases). Không đưa vào bản nháp, bản đã thu hồi, gói giọng, gói lưu trữ hoặc release thiếu bộ cài đã tải lên và bảng mã kiểm tra.
<!-- UE_RELEASES_END -->

<!-- UE_BUILD_BEGIN -->
**Bản CI thành công mới nhất trên nhánh: 0.4.56** · [CI](https://github.com/trisanghy/ue-boom-control/actions/runs/52509983166) · Source `96cb0d1ba1f8`

*UI capture did not complete for this build; see CI logs. / Chưa hoàn tất chụp ảnh cho bản này.*
<!-- UE_BUILD_END -->

### macOS

Mở DMG, kéo BOOM Control vào Applications. Hoặc tải và cài bằng script có kiểm tra SHA-256:

```bash
/bin/bash -c 'set -e; f=$(mktemp); trap "rm -f \"$f\"" EXIT; curl -fsSL --retry 3 https://raw.githubusercontent.com/trisanghy/ue-boom-control/main/ue-boom-control/scripts/install-mac-stable.sh -o "$f"; /bin/bash "$f"'
```

Bản DMG dành cho Apple Silicon, macOS 13+; ký ad-hoc, chưa notarize. Media đầy đủ cần môi trường helper tương thích (macOS 15+). Không có DMG Intel đã kiểm chứng. Nếu macOS chặn ứng dụng, kiểm tra nguồn tải và chữ ký trước khi mở; không tắt Gatekeeper toàn hệ thống.

### Android

1. Tải đúng file APK từ GitHub Releases; mở file và cho phép trình tải cài ứng dụng khi Android yêu cầu.
2. Cài đè lên bản trước nếu chữ ký trùng khớp; giữ lịch sử và cấu hình. Không gỡ bản cũ trước khi kiểm tra chữ ký.
3. Trong app, vào **Cài đặt → Kiểm tra và tải bản cập nhật**. App kiểm tra SHA-256, định danh và chữ ký APK trước khi cài.
4. Cấp quyền Bluetooth, quyền thông báo/đọc media và chạy nền chỉ khi sử dụng chức năng tương ứng.

### iPhone / iPad

IPA trên GitHub là bản ARM64 chưa ký, cần ký/provisioning hợp lệ hoặc phương thức sideload iOS hỗ trợ. Không thể cài trực tiếp chỉ bằng cách mở file IPA. Trong app có kiểm tra phiên bản, tải và chia sẻ IPA vào Tệp; việc cài đặt vẫn theo cơ chế iOS.

## Bắt đầu sử dụng trong 1 phút

1. Bật loa bằng nút vật lý. Ghép đôi trong Bluetooth của hệ điều hành và thử phát nhạc.
2. Mở BOOM Control, vào **Cài đặt → Chọn loa** (Mac: chọn Classic và BLE; Android: chọn loa đã ghép đôi rồi xác minh BLE; iOS: chọn thiết bị BLE đã nhận diện).
3. Nếu có nhiều thiết bị, kiểm tra đúng loa đang dùng. Kết nối âm thanh và kết nối BLE điều khiển là hai trạng thái riêng.
4. Đọc pin, thử một lần tăng/giảm âm lượng. Chỉ khi kết nối đúng loa mới thử bật/tắt nguồn từ xa. Bật Bluetooth Standby nếu loa hỗ trợ và cần đánh thức từ xa.
5. Chọn mẫu ảnh, kích thước và cài đặt yêu thích. App lưu lựa chọn cục bộ.

## Tất cả nhóm chức năng

| Chức năng | macOS | Android | iOS |
|---|---|---|---|
| Kết nối loa, nhận diện BLE | Có | Có | Có |
| Bật/tắt nguồn từ xa | BLE / Classic dự phòng | BLE / Classic dự phòng | BLE, tùy khả năng xác minh |
| Pin % | Có | Có | Có |
| Âm lượng trực tiếp loa | RFCOMM | RFCOMM, đọc lại mức | Không có SPP tùy ý qua API công khai |
| Âm lượng hệ thống | Có, thanh riêng | Điều khiển đầu ra phù hợp | MPVolumeView |
| Dấu +/− trên hình loa | Có | Có | Chỉ theo âm lượng hệ thống nếu giao diện hỗ trợ |
| Media: bài hát, ca sĩ, tua, phát/dừng, bài trước/sau | Helper tương thích | MediaSession có quyền | Điều khiển trong trình phát iOS |
| Micro / truyền giọng | — | Có, tùy quyền và đầu ra | — |
| Loa đọc pin, bật/tắt âm báo | Có | Có | Chưa hỗ trợ |
| Lịch tự động | Có, cần Mac thức/app chạy | Có, cần quyền Android phù hợp | Chưa hỗ trợ |
| Widget / Quick Settings | Thanh menu macOS | Có | Chưa hỗ trợ |
| Đổi tên Bluetooth thật, tên riêng | — | Có, model đã xác minh | Chưa hỗ trợ |
| Nhận diện màu, model, firmware, serial | Thông tin kết nối | Có, theo dữ liệu trả về | Nhận diện BLE/đầu ra |
| Lịch sử pin, dự báo theo % | — | Có | Có khi đủ mẫu |
| Điện áp, dòng xả và thời lượng theo mAh | — | BOOM 3 firmware 1.4.38 đã kiểm tra | Chưa hỗ trợ qua BLE |
| 20 mẫu ảnh, nền theo loa, chỉnh kích thước | Có | Có | Có |
| Ảnh riêng | Nhập ảnh cục bộ | — | — |
| Spectrum, nền cover, rung, toàn màn hình | — | Có (Spectrum thử nghiệm) | Rung/toàn màn hình |
| Cập nhật | Script DMG | APK có xác minh | Tải IPA, ký ngoài app |

Dấu — nghĩa là không mô tả tính năng đó như chức năng đã xác minh trên nền tảng tương ứng. Không phải mọi loa Ultimate Ears hoặc firmware đều tương thích. BOOM 3 là mục tiêu chính; MEGABOOM 3 chỉ dùng các thao tác đã xác minh cho model. Không công bố hỗ trợ EQ, cập nhật firmware loa, PartyUp hoặc điều khiển IC sạc.

## Hướng dẫn từng chức năng

### Nguồn và âm lượng
- Mac: bấm thân hình loa ngoài vùng +/− hoặc nút nguồn. Hai thanh âm lượng điều khiển loa và Mac; phím mũi tên lên/xuống chỉnh loa khi app có tiêu điểm.
- Android: chạm thân hình loa để bật, giữ khoảng 1 giây để tắt. Bấm hoặc giữ dấu +/− để chỉnh liên tục, kéo thanh âm lượng để đặt mức, bấm biểu tượng loa để mute/unmute.
- Android trên BOOM 3 firmware 1.4.38 ưu tiên đặt trực tiếp 32 nấc, đọc lại sau khi gửi; model khác giữ cơ chế tương thích. Không gửi bù mù khi phản hồi không rõ.
- iOS: chọn đúng đầu ra Bluetooth, dùng âm lượng hệ thống; không coi âm lượng iPhone là mức firmware loa đã đọc.
- Trạng thái “đã gửi lệnh” không đồng nghĩa loa đã bật/tắt thực tế. Kiểm tra loa và đầu ra âm thanh.

### Nhạc và micro
Android: cấp quyền đọc bài hát trong Cài đặt, mở trình phát nhạc và phát một bài. Dùng nút bài trước, phát/tạm dừng, bài sau và thanh tiến trình nếu phiên media hỗ trợ. Chạm vùng thông tin bài để mở trình phát. Micro cần quyền ghi âm và đầu ra phù hợp; tắt khi không dùng. Spectrum 48 dải tần, 22 hiệu ứng RGB là thử nghiệm và phụ thuộc quyền/nguồn âm thanh. Nền cover có thể tắt để giữ màu loa.

Mac: helper media-control đọc bài hát và điều khiển trình phát tương thích; phím Space phát/tạm dừng khi app có tiêu điểm, không can thiệp khi nhập văn bản. iOS điều khiển bài hát trong ứng dụng phát nhạc.

### Quản lý pin
Android: bấm biểu tượng pin hoặc **Cài đặt → Quản lý pin**. Xem % pin, trạng thái sạc, lịch sử 6 giờ/24 giờ/7 ngày, điện áp màu cam, dung lượng còn lại, dòng xả, dự báo thời lượng và các phiên sạc gần nhất. Bấm Đọc pin để cập nhật. Khi Bluetooth rảnh, app ưu tiên lấy mẫu khi mở biểu đồ; ghi nền BLE khoảng 5 phút/lần tùy Android.

Dự báo dùng dung lượng thiết kế 3.200 mAh và trung bình dòng xả trong cửa sổ 5 phút, hoặc mẫu hợp lệ trước đó khi chưa đủ dữ liệu. Dữ liệu 0 hoặc đang sạc không thay thế mẫu xả hợp lệ. Khi sạc, thời lượng còn lại là ước tính khi rút sạc. Đơn vị dòng chưa hiệu chuẩn; không phải phép đo dung lượng thực hay cam kết thời lượng. Trục điện áp tham chiếu 4,20 V, mặc định đến 4,25 V; không cắt dữ liệu cao hơn. Nếu loa báo vượt 4,25 V khi sạc, rút sạc và kiểm tra bằng thiết bị đo phù hợp. Không điều khiển mạch sạc.

iOS: xem lịch sử pin BLE và dự báo từ xu hướng %, chưa có điện áp/dòng xả. Mac: đọc % pin và có chức năng loa đọc mức pin.

### Thông tin và tên loa
Android: **Cài đặt → Thông tin loa**. Xem tên thật, model, màu, pin, âm lượng, serial, firmware và revision nếu loa trả về. Cập nhật thông tin bổ sung hoặc đọc lại nhận diện. Đổi tên thật ghi một lần, đọc lại xác nhận; áp dụng BOOM 3/MEGABOOM 3 đã xác minh. Tên hiển thị riêng chỉ đổi trong app. Không nhập tên thật quá 40 byte UTF-8.

### Giao diện
Chọn một trong 20 mẫu màu/họa tiết, thay đổi kích thước hình loa. Mobile dùng preview nhẹ và tải ảnh gốc của mẫu đang chọn khi cần, kiểm tra hash; không nhét 20 PNG gốc vào APK. Android có thể dùng màu đã nhận diện, bật rung, toàn màn hình, đổi vị trí và kích thước nút nguồn/micro. Mac có nhập ảnh riêng, ngôn ngữ Việt/Anh, biểu tượng menu bar/Dock, khởi động cùng hệ thống và ẩn khi khởi động. Ảnh là bộ ảnh minh họa sản phẩm đã duyệt, không đại diện chính xác mọi loa tùy biến.

### Hẹn giờ và điều khiển nhanh
Android: bấm đồng hồ → thêm lịch → chọn hành động, giờ, lặp lại → lưu. Hỗ trợ bật/tắt, đặt âm lượng, mute/unmute, phát/dừng, bài trước/sau theo điều kiện. Có lịch một lần, theo ngày, hằng ngày, ngày làm việc, tuần/tháng. Cho phép chạy nền và báo thức nếu cần; lịch media cần đầu ra phù hợp. Có tự tắt khi ngừng nhạc (khi app mở), loa đọc pin khi còn 15%, widget và Quick Settings. Thêm widget từ launcher, thêm ô điều khiển từ bảng cài đặt nhanh Android.

Mac: mở Lịch tự động, chọn hành động nguồn/âm lượng/media, giờ hoặc hẹn nhanh, ngày lặp, lưu và bật lịch. Giữ Mac thức và app chạy; bỏ qua lịch quá hạn theo chính sách app.

## Ảnh chụp giao diện thật

Ảnh được chụp từ ứng dụng đã chạy bằng CI (macOS SwiftUI render, Android emulator, iOS simulator), không phải ảnh thiết kế hay ảnh do AI dựng. Mac dùng dữ liệu mẫu có nhãn; mobile CI không có loa Bluetooth vật lý. Do đó ảnh không chứng minh thao tác Bluetooth đã thành công trên loa thật.

### Mobile
| Android | iOS |
|---|---|
| [Bộ ảnh thực tế Android 0.4.55](https://github.com/trisanghy/ue-boom-control/actions/runs/49101162239/artifacts/16671241157) | [Bộ ảnh thực tế iOS 0.3.12](https://github.com/trisanghy/ue-boom-control/actions/runs/49101162239/artifacts/16671267295) |
| Trang chính, thao tác vuốt, Cài đặt, 20 mẫu ảnh, kích thước | Trang chính, Cài đặt, mẫu ảnh, giao diện mở rộng, kích thước |

#### Gallery mobile — ảnh chụp CI đã công bố

<!-- UE_MOBILE_GALLERY_BEGIN -->
**Android 0.4.115** · [Release chứa ảnh](https://github.com/trisanghy/ue-boom-control/releases/tag/mobile-preview-android-v0.4.115)

| Trang chính | Cài đặt | Mẫu loa |
|---|---|---|
| <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-android-v0.4.115/android-01-home.png" width="240" alt="Android 0.4.115 - Trang chính"> | <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-android-v0.4.115/android-04-settings.png" width="240" alt="Android 0.4.115 - Cài đặt"> | <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-android-v0.4.115/android-05-appearance.png" width="240" alt="Android 0.4.115 - Mẫu loa"> |

**iOS 0.3.38** · [Release chứa ảnh](https://github.com/trisanghy/ue-boom-control/releases/tag/mobile-preview-ios-v0.3.38)

| Trang chính | Cài đặt | Mẫu loa |
|---|---|---|
| <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-ios-v0.3.38/ios-01-home.png" width="240" alt="iOS 0.3.38 - Trang chính"> | <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-ios-v0.3.38/ios-02-settings.png" width="240" alt="iOS 0.3.38 - Cài đặt"> | <img src="https://github.com/trisanghy/ue-boom-control/releases/download/mobile-preview-ios-v0.3.38/ios-03-appearance.png" width="240" alt="iOS 0.3.38 - Mẫu loa"> |
<!-- UE_MOBILE_GALLERY_END -->

Ảnh chụp thực tế từ ứng dụng trên emulator/simulator; không chỉnh sửa bằng AI.

### macOS

<!-- UE_GALLERY_BEGIN -->
**Ảnh chụp từ mã nguồn:** `567e4d562215` · [CI chụp ảnh](https://github.com/trisanghy/ue-boom-control/actions/runs/49924268423) · [Thông tin ảnh](ue-boom-control/screenshots/BUILD.md)

| Chức năng | Giao diện tiếng Việt |
|---|---|
| Toàn cảnh — đã kết nối | ![Toàn cảnh — đã kết nối](ue-boom-control/screenshots/main-vi.png?v=567e4d562215) |
| Toàn cảnh — chưa kết nối | ![Toàn cảnh — chưa kết nối](ue-boom-control/screenshots/main-disconnected-vi.png?v=567e4d562215) |
| Loa và nguồn | ![Loa và nguồn](ue-boom-control/screenshots/speaker-vi.png?v=567e4d562215) |
| Thông tin | ![Thông tin](ue-boom-control/screenshots/device-vi.png?v=567e4d562215) |
| Ghép đôi | ![Ghép đôi](ue-boom-control/screenshots/paired-vi.png?v=567e4d562215) |
| Tác vụ nhanh | ![Tác vụ nhanh](ue-boom-control/screenshots/actions-vi.png?v=567e4d562215) |
| Media và âm lượng | ![Media và âm lượng](ue-boom-control/screenshots/media-vi.png?v=567e4d562215) |
| Lịch tự động | ![Lịch tự động](ue-boom-control/screenshots/schedule-vi.png?v=567e4d562215) |
| Cài đặt | ![Cài đặt](ue-boom-control/screenshots/settings-vi.png?v=567e4d562215) |
| Cài đặt nâng cao | ![Cài đặt nâng cao](ue-boom-control/screenshots/settings-advanced-vi.png?v=567e4d562215) |
| Bộ sưu tập màu loa | ![Bộ sưu tập màu loa](ue-boom-control/screenshots/appearance-vi.png?v=567e4d562215) |
<!-- UE_GALLERY_END -->

## Khi gặp lỗi
- Không tìm thấy loa: ghép đôi lại trong cài đặt hệ điều hành, kiểm tra quyền Bluetooth, chọn đúng thiết bị BLE. Không thử gửi lệnh đến thiết bị chưa xác minh.
- Bật từ xa không được: kiểm tra Bluetooth Standby và định danh host đã ghép đôi. MAC host khác MAC loa; iOS/Android không cung cấp MAC host thực cho mọi ứng dụng. Không nhập địa chỉ đoán.
- Không chỉnh được âm lượng: kiểm tra đầu ra âm thanh và loa đang chọn, không dùng thiết bị khác trong lúc thử; chờ giao dịch xác nhận. iOS không có kênh RFCOMM tùy ý.
- Không có bài hát: cấp quyền đọc media trên Android hoặc kiểm tra helper Mac; trình phát phải hỗ trợ thao tác.
- Chưa đủ dự báo pin: cần mẫu xả hợp lệ, không tạo thời lượng giả. Nếu không có dữ liệu thì đọc pin lại.
- APK không cập nhật: tải APK phát hành trực tiếp, kiểm tra chữ ký. Không gỡ app khi muốn giữ dữ liệu. IPA phải ký hợp lệ.
- Hẹn giờ không chạy: kiểm tra quyền báo thức/chạy nền, đầu ra và điều kiện hệ điều hành; Mac cần thức/app mở.

## Mã nguồn, build và kỹ thuật
- [macOS – SwiftUI](https://github.com/trisanghy/ue-boom-control/tree/main/ue-boom-control)
- [Android – Kotlin](https://github.com/trisanghy/ue-boom-control/tree/main/mobile/android) · [iOS – SwiftUI/CoreBluetooth](https://github.com/trisanghy/ue-boom-control/tree/experiment/mobile-ios-android/mobile/ios)
- [Hướng dẫn build mobile và kiểm thử](https://github.com/trisanghy/ue-boom-control/blob/main/mobile/README.md)
- [Giao thức Bluetooth chi tiết (VI)](https://github.com/trisanghy/ue-boom-control/blob/main/ue-boom-control/docs/PROTOCOL.vi.md) · [EN](https://github.com/trisanghy/ue-boom-control/blob/main/ue-boom-control/docs/PROTOCOL.en.md)
- [CI và bản build](https://github.com/trisanghy/ue-boom-control/actions) · [Báo lỗi](https://github.com/trisanghy/ue-boom-control/issues)

Mac tự build bằng Apple Command Line Tools/Xcode: `bash ue-boom-control/scripts/build.sh`. Mobile dùng JDK 17, Gradle 8.9, SDK 35 và XcodeGen/Xcode. CI kiểm tra mã, tạo gói cài và ảnh từ ứng dụng; CI không thay thế thử nghiệm loa vật lý. Nhánh LAB riêng dùng cho nghiên cứu và A/B, không đưa các lệnh thử nghiệm vào bản mobile.

## Quyền riêng tư và ghi nhận
Ứng dụng không yêu cầu tài khoản; dữ liệu lựa chọn loa, lịch và lịch sử pin lưu cục bộ. GitHub được dùng để tải ảnh và bản cập nhật. Quyền Bluetooth, media, micro và chạy nền chỉ phục vụ chức năng tương ứng. Không đăng log có MAC, serial hoặc nội dung riêng tư. Ultimate Ears và Logitech là thương hiệu của chủ sở hữu tương ứng; đây không phải ứng dụng chính thức của Logitech.

## Cài đặt Stable mới nhất — macOS / Windows

Ưu tiên bản Stable công khai; chỉ dùng DMG nhánh đã xác minh nếu chưa có Stable macOS. Các trình cài kiểm tra SHA-256 trước khi thay thế ứng dụng. Thoát ứng dụng trước khi cài.

**macOS · Apple Silicon**

```bash
/bin/bash -c 'set -e; p=$(mktemp); trap "rm -f \"$p\"" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/ue-boom-control/main/ue-boom-control/scripts/install-mac-stable.sh -o "$p"; /bin/bash "$p"'
```

**Windows:** chưa xác nhận gói cài Stable hoặc gói nhánh tương thích; xem [CI](https://github.com/trisanghy/ue-boom-control/actions), không dùng gói macOS/mobile thay thế.

[GitHub Releases](https://github.com/trisanghy/ue-boom-control/releases)

## Hệ sinh thái Trisanghy

- [Open Media Player](https://github.com/trisanghy/open-media-player) — Trình phát nhạc và quản lý thư viện
- [Open IPTV Pro](https://github.com/trisanghy/open-iptv-pro) — Xem truyền hình trực tuyến
- [Keep Screen On](https://github.com/trisanghy/keep-screen-on-apps-schedule) — Quản lý màn hình và lịch trình
- [UE BOOM Control](https://github.com/trisanghy/ue-boom-control) — Quản lý và điều khiển loa
- [Open Clipboard Pro](https://github.com/trisanghy/open-clipboard-pro) — Lịch sử và đồng bộ clipboard

[Danh mục lệnh cài Stable dùng chung](https://github.com/trisanghy/open-clipboard-pro/blob/main/docs/ecosystem-credits.json)
