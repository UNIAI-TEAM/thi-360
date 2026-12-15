# Quy trình phát hành app và quản lý bản mốc hợp đồng mobile

Tài liệu này mô tả danh sách kiểm khi phát hành app học viên Android/iOS, cách thêm và bỏ bản mốc hợp đồng mobile, cách chạy cổng tương thích `compat-mobile.mjs` và công cụ kiểm chứng giải mã thực tế `legacy-decode.sh` (đặc tả `docs/specs/2026-12-15-tuong-thich-api-va-cap-nhat-app.md`).

## 1. Danh sách kiểm trước và sau khi phát hành app

### Trước khi phát hành

1. **Chốt số build và phiên bản hiển thị:**
   - Android: `versionCode` (số nguyên dương 64-bit tăng dần) và `versionName`.
   - iOS: `CFBundleVersion` (số nguyên dương 64-bit tăng dần; số thực tế có thể vượt 32-bit) và `CFBundleShortVersionString`.
   - Ghi lại `sourceSha` (commit chính xác dùng để dựng bản phát hành) và trạng thái `toleratesUnknown` (`true` từ bản đã hỗ trợ chịu dữ liệu lạ R-4; `false` với bản `1.0.1`).
2. **Chạy cổng tương thích hợp đồng:**
   ```bash
   node --test contracts/mobile/tools/compat-mobile.test.mjs
   node contracts/mobile/tools/compat-mobile.mjs
   ```
   Cả hai lệnh phải trả mã thoát `0`.
3. **Chạy `legacy-decode` cho cả hai nền tảng** (bước bắt buộc trước phát hành, không chạy trên từng PR):
   - Chạy `bash contracts/mobile/tools/legacy-decode.sh android` và `bash contracts/mobile/tools/legacy-decode.sh ios` (xem mục 5).
   - Xác nhận cả Pass 1 (tệp mẫu nguyên bản của mốc) và Pass 2 (tệp mẫu phản hồi mới trên HEAD mà bản mốc có thể nhận) đều giải mã thành công không lỗi.
4. **Rà soát khai báo dữ liệu trên hai cửa hàng:** đối chiếu lại khai báo quyền riêng tư trên Google Play và App Store nếu có thay đổi phạm vi dữ liệu thu thập (phiên bản ứng dụng đã được nêu trong `docs/legal/thi360-chinh-sach-bao-mat-thong-tin.md`).
5. **Đảm bảo thứ tự triển khai:** triển khai máy chủ trước khi mở phát hành app mới; không thay đổi cấu hình demo/production khi chưa được duyệt.
6. **Đối chiếu môi trường APNs trên bản ký iOS (Q-8):** trước khi phát hành bất kỳ bản ký nào (development hay distribution, kể cả ký lại với cấu hình khác tên build), chạy `codesign -d --entitlements - <app>` và `/usr/libexec/PlistBuddy -c 'Print :Thi360APSEnvironment' <app>/Info.plist` trên cùng gói `.app`; nếu hai giá trị (`development`/`production`) lệch nhau hoặc thiếu thì không phát hành bản đó.

### Ngay sau khi phát hành

1. **Lưu hợp đồng của bản vừa phát hành làm bản mốc mới** trong `contracts/mobile/baselines/<id>/` (mục 2) và cập nhật hồ sơ phát hành (nền tảng, phiên bản, số build, `sourceSha`, ngày phát hành).
2. **Chạy lại `node contracts/mobile/tools/compat-mobile.mjs`** để xác nhận bản mốc mới hợp lệ và xanh.

## 2. Cấu trúc thư mục bản mốc và cách thêm bản mốc mới

Mỗi bản app đã phát hành và còn được hỗ trợ nằm trong một thư mục riêng dưới `contracts/mobile/baselines/<id>/`:

```text
contracts/mobile/baselines/
├── allow.json
├── android-26121410/
│   ├── baseline.json
│   └── openapi-mobile.json
└── ios-202612141332/
    ├── baseline.json
    └── openapi-mobile.json
```

Quy ước đặt tên thư mục `<id>`: `<android|ios>-<build>` (trùng khớp tuyệt đối với trường `id` trong `baseline.json`).

Mẫu `baseline.json`:

```json
{
  "id": "android-26121410",
  "platform": "ANDROID",
  "build": 26121410,
  "version": "1.0.1",
  "sourceSha": "7c0bb9bd289204cb0ce79eccd221ad2291077b30",
  "toleratesUnknown": false
}
```

Các trường bắt buộc trong `baseline.json`:

| Trường | Kiểu | Ý nghĩa |
| --- | --- | --- |
| `id` | chuỗi | Định danh bản mốc, bắt buộc trùng tên thư mục chứa nó |
| `platform` | `"ANDROID"` \| `"IOS"` | Nền tảng ứng dụng |
| `build` | số nguyên dương | Số build (`versionCode` hoặc `CFBundleVersion`) |
| `version` | chuỗi | Phiên bản hiển thị (`versionName` hoặc `CFBundleShortVersionString`) |
| `sourceSha` | chuỗi SHA git | Commit chính xác đã dựng bản phát hành này (dùng cho `legacy-decode.sh`) |
| `toleratesUnknown` | boolean | `false` với bản cũ không chịu được enum/loại phân nhánh mới (`1.0.1`); `true` với bản đã cài R-4 |

**Các bước thêm bản mốc mới:**

1. Tạo thư mục `contracts/mobile/baselines/<platform>-<build>/`.
2. Chép đúng tệp `contracts/mobile/openapi-mobile.json` tại `sourceSha` vào thư mục đó (`git show <sourceSha>:contracts/mobile/openapi-mobile.json > contracts/mobile/baselines/<id>/openapi-mobile.json`).
3. Tạo `baseline.json` với đầy đủ 6 trường như bảng trên.
4. Chạy `node contracts/mobile/tools/compat-mobile.mjs` — công cụ tự động quét mọi thư mục con trong `contracts/mobile/baselines/`, không cần sửa mã công cụ.

## 3. Cách bỏ một bản mốc

- **Điều kiện:** mỗi bản mốc chỉ được bỏ riêng sau khi **người dùng đồng ý** (và đáp ứng quy trình gỡ API ở `ARCHITECTURE.md` mục 5.14 nếu chuẩn bị gỡ thao tác cũ). **Việc tăng bản tối thiểu (`minimumBuild`) không tự động bỏ bất kỳ bản mốc nào.**
- **Mốc `1.0.1` ban đầu:** `android-26121410` và `ios-202612141332` là bản thử nghiệm gọi máy chủ demo; giữ làm bản mốc tới khi có bản app đầu tiên cho production (dự kiến `1.1.0`), lúc đó mới xin duyệt bỏ các bản chỉ gọi demo.
- **Thao tác bỏ mốc:**
  1. Xóa thư mục `contracts/mobile/baselines/<id>/`.
  2. Nếu `contracts/mobile/baselines/allow.json` còn mục nào gắn với `"baseline": "<id>"`, xóa các mục đó (nếu để lại, công cụ sẽ báo `[MỤC THỪA]` và trả mã thoát `1`).
  3. Không sửa mã `contracts/mobile/tools/compat-mobile.mjs`.
  4. Chạy `node contracts/mobile/tools/compat-mobile.mjs` để xác nhận xanh với các bản mốc còn lại. Lưu ý: nếu xóa sạch không còn bản mốc nào, công cụ trả mã thoát `2` (không coi là đạt).

## 4. Thay đổi hợp đồng mobile trong PR và ngoại lệ `allow.json`

- **Bảng thay đổi bắt buộc trong PR:** mọi PR thay đổi `contracts/mobile/openapi-mobile.json` phải kèm bảng tóm tắt các thay đổi trong mô tả PR, ghi rõ mã lỗi hoặc ý nghĩa nghiệp vụ nào đổi. Vì cổng tự động không phát hiện được thay đổi mã lỗi hay ý nghĩa nghiệp vụ, mọi thay đổi loại này phải có test hành vi chạy bằng request đúng hình dạng của app cũ.
- **Ngoại lệ trong `contracts/mobile/baselines/allow.json`:**
  - Chỉ dùng cho thay đổi có thể khiến diff cấu trúc báo đỏ nhưng thực tế **không làm hỏng bản mốc** (ví dụ chuyển DTO sang discriminator có giữ nguyên nhánh cũ khi client không gửi cờ `supports`, hoặc thêm header phản hồi mà client cũ bỏ qua). **Không bao giờ thêm ngoại lệ cho thay đổi thực sự làm hỏng bản mốc.**
  - Mỗi mục phải khai đủ: `baseline`, `operation`, `change`, `before`, `after`, `reason`, `test` (tên lớp test đang tồn tại trong repo chứng minh app cũ vẫn chạy).
  - Cả `before` lẫn `after` được khóa chính xác: lệch dù chỉ một ký tự sẽ làm CI đỏ. Mục không còn khớp thay đổi phá vỡ nào sẽ làm CI đỏ với báo lỗi `mục thừa`.

## 5. Cách chạy `legacy-decode.sh`

`contracts/mobile/tools/legacy-decode.sh` dựng worktree tạm tại `sourceSha` đọc từ `contracts/mobile/baselines/*/baseline.json`, chạy Pass 1 với nguyên bộ fixture của mốc, rồi chạy Pass 2 với các fixture phản hồi mới trên `HEAD` được chọn trong `contracts/mobile/tools/legacy-decode-set.json` (giữ nguyên `openapi-mobile.json` của mốc để kiểm chứng chính client sinh của bản mốc giải mã được phản hồi mới).

### Android

Chạy cục bộ (trên máy có JDK 21 và Android SDK):

```bash
bash contracts/mobile/tools/legacy-decode.sh android
```

Hoặc chạy trên máy build Linux từ xa qua SSH:

```bash
ANDROID_SSH_HOST=<user>@<build-host> \
  bash contracts/mobile/tools/legacy-decode.sh android
```

Biến môi trường hỗ trợ cho Android:

- `ANDROID_SSH_HOST`: đích SSH của máy build từ xa (để trống = chạy cục bộ).
- `ANDROID_BARE_REPO`: đường dẫn bare repo trên máy từ xa (mặc định `$HOME/git/thi-360.git`).

### iOS

Trên máy macOS có Xcode và XcodeGen, có thể chạy trực tiếp:

```bash
bash contracts/mobile/tools/legacy-decode.sh ios
```

Từ Linux/Windows, chỉ định máy Mac build qua biến môi trường:

```bash
IOS_SSH_HOST=<user>@<mac-host> \
  bash contracts/mobile/tools/legacy-decode.sh ios
```

Biến môi trường hỗ trợ cho iOS:

- `IOS_SSH_HOST`: đích SSH của máy macOS (bắt buộc khi chạy từ máy không phải macOS).
- `IOS_BARE_REPO`: đường dẫn bare repo trên máy macOS (mặc định `$HOME/git/thi-360.git`).
- `IOS_SIMULATOR`: tùy chọn ghi đè `-destination` của `xcodebuild` (để trống = tự chọn simulator khả dụng).

Khi chạy trên máy Mac dùng chung, script tự giữ khóa `~/ci-locks/ios-simulator`, bật keepalive SSH (`ServerAliveInterval=30`, `ServerAliveCountMax=4`), dùng thư mục `DerivedData` riêng và dọn sạch ngay khi kết thúc.

### Tùy chọn dòng lệnh chung

- `--baseline <id>`: chỉ chạy một bản mốc cụ thể thay vì toàn bộ bản mốc của nền tảng.
- `--source <sha>`: chọn commit nguồn lấy fixture mới (mặc định `HEAD`).
- `--set <tệp>`: chỉ định tệp tập chọn fixture khác (mặc định `contracts/mobile/tools/legacy-decode-set.json`).
- Có thể truyền trực tiếp danh sách tệp fixture ở cuối lệnh để kiểm nhanh một vài mẫu.

### Cập nhật `legacy-decode-set.json`

Khi một thay đổi backend bổ sung tệp mẫu phản hồi mới dưới `contracts/mobile/api/` cho thao tác mà bản mốc đã gọi (ví dụ thêm trường tùy chọn):

- Nếu yêu cầu của bản mốc có thể nhận phản hồi đó → thêm vào mảng `include` kèm lý do.
- Nếu phản hồi chỉ trả về khi client gửi tham số mới hoặc thuộc thao tác mới chưa có trên mốc → ghi vào mảng `excluded` kèm lý do rõ ràng (không loại bỏ cả thao tác đang có).
