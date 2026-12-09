import SwiftUI

/// Logo đầy đủ "thi360.vn" (asset `BrandLogoFull`, vector, bản nền tối có chữ "thi" trắng theo appearance).
/// `markSize` là chiều cao logo; logo không đổi theo bộ màu của app.
struct BrandMark: View {
    static let maxMarkSize: CGFloat = 96
    /// Tỉ lệ ngang/dọc của khung vẽ logo 1946×490.
    static let aspectRatio: CGFloat = 1946.0 / 490.0

    let markSize: CGFloat
    let locale: AppLocale

    var clampedMarkSize: CGFloat {
        min(max(16, markSize), Self.maxMarkSize)
    }

    var body: some View {
        Image("BrandLogoFull")
            .renderingMode(.original)
            .resizable()
            .interpolation(.high)
            .aspectRatio(Self.aspectRatio, contentMode: .fit)
            .frame(width: clampedMarkSize * Self.aspectRatio, height: clampedMarkSize)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(ShellStrings.text("shell.app.name", locale: locale))
            .accessibilityIdentifier("brand.mark")
    }
}
