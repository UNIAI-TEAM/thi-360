import SwiftUI

struct BrandWordmarkHeader: View {
    let locale: AppLocale

    var body: some View {
        BrandMark(markSize: 30, locale: locale)
    }
}
