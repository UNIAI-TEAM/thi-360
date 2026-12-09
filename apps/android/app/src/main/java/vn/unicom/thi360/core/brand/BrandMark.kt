package vn.unicom.thi360.core.brand

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme

object BrandMarkTestTags {
    const val CONTAINER = "brand_mark"
    const val ICON = "brand_mark_icon"
    const val LOGO_FULL = "brand_mark_logo_full"
}

const val MAX_BRAND_MARK_SIZE_DP = 96

/** Tỉ lệ ngang/dọc của logo đầy đủ thi360.vn (khung vẽ 1946×490). */
const val BRAND_LOGO_FULL_ASPECT = 1946f / 490f

/** Logo đầy đủ theo chế độ màn: bản nền tối có chữ "thi" trắng, bản nền sáng chữ "thi" #071940. */
@DrawableRes
fun brandLogoFullRes(mode: ThemeMode): Int =
    if (mode == ThemeMode.DARK) R.drawable.ic_brand_logo_full_dark else R.drawable.ic_brand_logo_full

/**
 * Logo Thi360. Mặc định là logo đầy đủ "thi360.vn" cao [markSize]; `showName = false` chỉ còn hình dấu vuông
 * (thanh tiêu đề). Logo không đổi theo bộ màu của app.
 */
@Composable
fun BrandMark(
    markSize: Dp = 36.dp,
    modifier: Modifier = Modifier,
    showName: Boolean = true,
) {
    val clampedSize = markSize.coerceIn(16.dp, MAX_BRAND_MARK_SIZE_DP.dp)
    Box(modifier = modifier.testTag(BrandMarkTestTags.CONTAINER)) {
        if (showName) {
            Image(
                painter = painterResource(brandLogoFullRes(Thi360Theme.themeMode)),
                contentDescription = stringResource(R.string.app_name),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .height(clampedSize)
                    .width(clampedSize * BRAND_LOGO_FULL_ASPECT)
                    .testTag(BrandMarkTestTags.LOGO_FULL),
            )
        } else {
            Image(
                painter = painterResource(R.drawable.ic_brand_mark),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(clampedSize)
                    .testTag(BrandMarkTestTags.ICON),
            )
        }
    }
}
