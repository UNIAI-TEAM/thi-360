# Ảnh mẫu EXIF cho kiểm thử e2e (UNI-3337 · SPEC-A AC-12)

Bốn tệp JPEG này có cùng bố cục hiển thị sau khi áp hướng EXIF (`320 × 180`, tỉ lệ `16:9`), chia thành bốn góc phần tư màu đặc để mọi khung cắt trung tâm (`16:9`, `2,05:1`, `16:6`) đều thấy rõ bốn màu ở bốn góc:

- Góc trên trái (`25%, 25%`): Đỏ `#E53935` (`rgb(229, 57, 53)`)
- Góc trên phải (`75%, 25%`): Xanh lá `#2E7D32` (`rgb(46, 125, 50)`)
- Góc dưới trái (`25%, 75%`): Xanh dương `#1565C0` (`rgb(21, 101, 192)`)
- Góc dưới phải (`75%, 75%`): Vàng `#FBC02D` (`rgb(251, 192, 45)`)

| Tệp | Hướng EXIF (`0x0112`) | Cỡ lưu gốc | Cỡ hiển thị |
| --- | --- | --- | --- |
| `exif-1-normal.jpg` | `1` (bình thường) | `320 × 180` | `320 × 180` |
| `exif-2-flip-h.jpg` | `2` (lật ngang) | `320 × 180` | `320 × 180` |
| `exif-6-rot-90cw.jpg` | `6` (xoay 90° chiều kim đồng hồ) | `180 × 320` | `320 × 180` |
| `exif-8-rot-90ccw.jpg` | `8` (xoay 90° ngược chiều kim đồng hồ) | `180 × 320` | `320 × 180` |
