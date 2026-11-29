package vn.unicom.thi360.feature.catalog

import android.content.res.Resources
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest.Builder as CoilImageRequestBuilder
import java.util.concurrent.ConcurrentHashMap
import vn.unicom.thi360.R
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.brand.BrandMark
import vn.unicom.thi360.core.config.SupportContact
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.theme.Thi360Theme

internal class DoubleTapGuard(
    private val clockMillis: () -> Long,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
) {
    private var lastTriggerMillis: Long = Long.MIN_VALUE

    fun run(action: () -> Unit) {
        val now = clockMillis()
        if (lastTriggerMillis == Long.MIN_VALUE || now - lastTriggerMillis >= cooldownMs) {
            lastTriggerMillis = now
            action()
        }
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 500L
    }
}

@Composable
internal fun rememberDoubleTapGuard(
    clockMillis: () -> Long,
    cooldownMs: Long = DoubleTapGuard.DEFAULT_COOLDOWN_MS,
): DoubleTapGuard = remember(clockMillis, cooldownMs) {
    DoubleTapGuard(clockMillis = clockMillis, cooldownMs = cooldownMs)
}

internal enum class AccessVariant {
    Card,
    Detail,
}

internal enum class ChipTone {
    Primary,
    Subtle,
    Info,
    Success,
    Warning,
    Accent,
}

private val CardShape = RoundedCornerShape(16.dp)
private val CoverTopShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
private val ButtonShape = RoundedCornerShape(12.dp)
private val MetaBoxShape = RoundedCornerShape(10.dp)
private val PillShape = RoundedCornerShape(999.dp)
private const val FORMAT_PLACEHOLDER = "\u0000"

@Stable
internal class CatalogCardResources(
    val bundleCover: CoverStyle,
    val fullCover: CoverStyle,
    val partCover: CoverStyle,
    val otherCover: CoverStyle,
    val viewDetailBorder: BorderStroke,
    val outlinedButtonColors: ButtonColors,
    val outlinedStrongBorder: BorderStroke,
    val checkingBorder: BorderStroke,
    val cardBorder: BorderStroke,
    val selectedCardBorder: BorderStroke,
    val metaBoxBorder: BorderStroke,
    val formatFull: String,
    val formatPart: String,
    val formatSubject: String,
    val formatBundle: String,
    val reviewLabel: String,
    private val priceTemplate: String,
    private val questionsTemplate: String,
    private val minutesTemplate: String,
    val buyLabel: String,
    val buyBundleLabel: String,
    val buyAgainLabel: String,
    val buyMoreLabel: String,
    val enterLabel: String,
    val continueLabel: String,
    val checkingLabel: String,
    val viewDetailLabel: String,
    val accessLoadingLabel: String,
    val accessLoadErrorLabel: String,
    val accessReloadLabel: String,
    private val resources: Resources,
) {
    private val attemptsCache = ConcurrentHashMap<Int, String>()

    fun coverStyle(isBundle: Boolean, format: String): CoverStyle = when {
        isBundle -> bundleCover
        format == "FULL" -> fullCover
        format == "PART" -> partCover
        else -> otherCover
    }

    fun formatLabel(format: String): String = when (format) {
        "FULL" -> formatFull
        "PART" -> formatPart
        "SUBJECT" -> formatSubject
        "BUNDLE" -> formatBundle
        else -> format
    }

    fun formatPrice(amount: String): String = priceTemplate.replace(FORMAT_PLACEHOLDER, amount)

    fun formatQuestions(value: String): String = questionsTemplate.replace(FORMAT_PLACEHOLDER, value)

    fun formatMinutes(value: String): String = minutesTemplate.replace(FORMAT_PLACEHOLDER, value)

    fun formatAttempts(count: Int, isBundle: Boolean): String {
        val key = if (isBundle) -(count + 1) else count
        return attemptsCache.getOrPut(key) {
            val pluralId = if (isBundle) {
                R.plurals.storefront_units_attemptsPerExam
            } else {
                R.plurals.storefront_units_attempts
            }
            resources.getQuantityString(pluralId, count, count)
        }
    }
}

@Composable
internal fun rememberCatalogCardResources(locale: AppLocale): CatalogCardResources {
    val colors = Thi360Theme.colors
    val status = Thi360Theme.statusColors
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val bundlePainter = rememberVectorPainter(CatalogIcons.Bundle)
    val bookPainter = rememberVectorPainter(CatalogIcons.Book)
    val gridPainter = rememberVectorPainter(CatalogIcons.Grid)
    val documentPainter = rememberVectorPainter(CatalogIcons.Document)
    val outlinedButtonColors = ButtonDefaults.outlinedButtonColors(
        contentColor = colors.text,
    )
    val formatFull = stringResource(R.string.storefront_format_FULL)
    val formatPart = stringResource(R.string.storefront_format_PART)
    val formatSubject = stringResource(R.string.storefront_format_SUBJECT)
    val formatBundle = stringResource(R.string.storefront_format_BUNDLE)
    val reviewLabel = stringResource(R.string.storefront_review)
    val priceTemplate = stringResource(R.string.storefront_price, FORMAT_PLACEHOLDER)
    val questionsTemplate = stringResource(R.string.storefront_units_questions, FORMAT_PLACEHOLDER)
    val minutesTemplate = stringResource(R.string.storefront_units_minutes, FORMAT_PLACEHOLDER)
    val buyLabel = stringResource(R.string.storefront_access_buy)
    val buyBundleLabel = stringResource(R.string.storefront_access_buyBundle)
    val buyAgainLabel = stringResource(R.string.storefront_access_buyAgain)
    val buyMoreLabel = stringResource(R.string.storefront_access_buyMore)
    val enterLabel = stringResource(R.string.storefront_access_enter)
    val continueLabel = stringResource(R.string.storefront_access_continue)
    val checkingLabel = stringResource(R.string.storefront_access_checking)
    val viewDetailLabel = stringResource(R.string.storefront_access_viewDetail)
    val accessLoadingLabel = stringResource(R.string.storefront_access_loading)
    val accessLoadErrorLabel = stringResource(R.string.storefront_access_loadError)
    val accessReloadLabel = stringResource(R.string.storefront_access_reload)

    return remember(
        colors,
        status,
        locale,
        configuration,
        context,
        bundlePainter,
        bookPainter,
        gridPainter,
        documentPainter,
        outlinedButtonColors,
        formatFull,
        formatPart,
        formatSubject,
        formatBundle,
        reviewLabel,
        priceTemplate,
        questionsTemplate,
        minutesTemplate,
        buyLabel,
        buyBundleLabel,
        buyAgainLabel,
        buyMoreLabel,
        enterLabel,
        continueLabel,
        checkingLabel,
        viewDetailLabel,
        accessLoadingLabel,
        accessLoadErrorLabel,
        accessReloadLabel,
    ) {
        val primaryGradient = Brush.linearGradient(listOf(colors.primaryFill, colors.primaryText))
        val onPrimaryBadgeBg = colors.onPrimary.copy(alpha = 0.18f)
        CatalogCardResources(
            bundleCover = CoverStyle(
                brush = primaryGradient,
                fg = colors.onPrimary,
                badgeBg = onPrimaryBadgeBg,
                badgeFg = colors.onPrimary,
                painter = bundlePainter,
            ),
            fullCover = CoverStyle(
                brush = primaryGradient,
                fg = colors.onPrimary,
                badgeBg = onPrimaryBadgeBg,
                badgeFg = colors.onPrimary,
                painter = bookPainter,
            ),
            partCover = CoverStyle(
                brush = Brush.linearGradient(listOf(colors.primaryContainer, colors.primaryContainerStrong)),
                fg = colors.primaryText,
                badgeBg = colors.bgSurface,
                badgeFg = colors.primaryText,
                painter = gridPainter,
            ),
            otherCover = CoverStyle(
                brush = Brush.linearGradient(listOf(colors.bgSurface, colors.primaryContainer)),
                fg = colors.primaryText,
                badgeBg = colors.primaryContainer,
                badgeFg = colors.primaryText,
                painter = documentPainter,
            ),
            viewDetailBorder = BorderStroke(1.dp, colors.border),
            outlinedButtonColors = outlinedButtonColors,
            outlinedStrongBorder = BorderStroke(1.dp, colors.borderStrong),
            checkingBorder = BorderStroke(1.dp, status.warning),
            cardBorder = BorderStroke(1.dp, colors.border),
            selectedCardBorder = BorderStroke(2.dp, colors.primaryFill),
            metaBoxBorder = BorderStroke(1.dp, colors.border),
            formatFull = formatFull,
            formatPart = formatPart,
            formatSubject = formatSubject,
            formatBundle = formatBundle,
            reviewLabel = reviewLabel,
            priceTemplate = priceTemplate,
            questionsTemplate = questionsTemplate,
            minutesTemplate = minutesTemplate,
            buyLabel = buyLabel,
            buyBundleLabel = buyBundleLabel,
            buyAgainLabel = buyAgainLabel,
            buyMoreLabel = buyMoreLabel,
            enterLabel = enterLabel,
            continueLabel = continueLabel,
            checkingLabel = checkingLabel,
            viewDetailLabel = viewDetailLabel,
            accessLoadingLabel = accessLoadingLabel,
            accessLoadErrorLabel = accessLoadErrorLabel,
            accessReloadLabel = accessReloadLabel,
            resources = context.resources,
        )
    }
}

private val ChipTextModifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
private val MetaTextPadding = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)

@Composable
internal fun CatalogChip(
    text: String,
    tone: ChipTone,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val status = Thi360Theme.statusColors
    val bg: Color
    val fg: Color
    val borderColor: Color
    when (tone) {
        ChipTone.Primary -> {
            bg = colors.primaryContainer
            fg = colors.primaryText
            borderColor = colors.primaryFill
        }
        ChipTone.Subtle -> {
            bg = colors.bgSubtle
            fg = colors.textSecondary
            borderColor = Color.Transparent
        }
        ChipTone.Info -> {
            bg = status.infoBg
            fg = status.info
            borderColor = Color.Transparent
        }
        ChipTone.Success -> {
            bg = status.successBg
            fg = status.success
            borderColor = Color.Transparent
        }
        ChipTone.Warning -> {
            bg = status.warningBg
            fg = status.warning
            borderColor = status.warning
        }
        ChipTone.Accent -> {
            bg = colors.accent
            fg = colors.onAccent
            borderColor = Color.Transparent
        }
    }
    Box(
        modifier = modifier
            .background(bg, PillShape)
            .then(if (borderColor != Color.Transparent) Modifier.border(1.dp, borderColor, PillShape) else Modifier)
            .clip(PillShape)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = ChipTextModifier,
        )
    }
}

@Composable
internal fun formatLabel(format: String): String = when (format) {
    "FULL" -> stringResource(R.string.storefront_format_FULL)
    "PART" -> stringResource(R.string.storefront_format_PART)
    "SUBJECT" -> stringResource(R.string.storefront_format_SUBJECT)
    "BUNDLE" -> stringResource(R.string.storefront_format_BUNDLE)
    else -> format
}

@Composable
internal fun sortLabel(sort: CatalogSort): String = when (sort) {
    CatalogSort.NEWEST -> stringResource(R.string.storefront_catalog_sort_NEWEST)
    CatalogSort.PRICE_ASC -> stringResource(R.string.storefront_catalog_sort_PRICE_ASC)
    CatalogSort.PRICE_DESC -> stringResource(R.string.storefront_catalog_sort_PRICE_DESC)
}

@Composable
internal fun answerTypeLabel(type: String): String = when (type) {
    "CLOZE" -> stringResource(R.string.storefront_detail_answerType_CLOZE)
    "ESSAY" -> stringResource(R.string.storefront_detail_answerType_ESSAY)
    "MATCHING" -> stringResource(R.string.storefront_detail_answerType_MATCHING)
    "MULTIPLE_CHOICE" -> stringResource(R.string.storefront_detail_answerType_MULTIPLE_CHOICE)
    "QUESTION_SET" -> stringResource(R.string.storefront_detail_answerType_QUESTION_SET)
    "SHORT_ANSWER" -> stringResource(R.string.storefront_detail_answerType_SHORT_ANSWER)
    "SINGLE_CHOICE" -> stringResource(R.string.storefront_detail_answerType_SINGLE_CHOICE)
    "TRUE_FALSE" -> stringResource(R.string.storefront_detail_answerType_TRUE_FALSE)
    else -> type
}

@Composable
internal fun resultViewLabel(resultView: String): String = when (resultView) {
    "FULL_SOLUTION" -> stringResource(R.string.storefront_detail_rights_resultViews_FULL_SOLUTION)
    "SCORE" -> stringResource(R.string.storefront_detail_rights_resultViews_SCORE)
    "SCORE_AND_ANSWERS" -> stringResource(R.string.storefront_detail_rights_resultViews_SCORE_AND_ANSWERS)
    else -> resultView
}

@Composable
internal fun FormatAndScopeChips(
    format: String,
    scopeLabel: LocalizedNameData?,
    locale: AppLocale,
    cardResources: CatalogCardResources? = null,
) {
    CatalogChip(
        text = cardResources?.formatLabel(format) ?: formatLabel(format),
        tone = ChipTone.Subtle,
    )
    val scopeName = remember(scopeLabel, locale) {
        scopeLabel?.let { CatalogFormatting.pickLocalizedName(it.nameVi, it.nameEn, locale) }
            ?.takeIf { it.isNotBlank() }
    }
    if (scopeName != null) {
        CatalogChip(text = scopeName, tone = ChipTone.Subtle)
    }
}

@Composable
internal fun ProductCover(
    code: String,
    coverUrl: String?,
    examKind: ExamKindData,
    format: String,
    isBundle: Boolean,
    discountPercent: Int?,
    locale: AppLocale,
    apiBaseUrl: String,
    imageLoader: ImageLoader?,
    modifier: Modifier = Modifier,
    aspectRatio: Float = 16f / 9f,
    cardResources: CatalogCardResources? = null,
) {
    val resolvedUrl = remember(isBundle, apiBaseUrl, coverUrl) {
        if (isBundle) null else CatalogFormatting.resolveCoverUrl(apiBaseUrl, coverUrl)
    }

    if (resolvedUrl == null && discountPercent == null) {
        DefaultProductCover(
            code = code,
            examKind = examKind,
            format = format,
            isBundle = isBundle,
            locale = locale,
            cardResources = cardResources,
            modifier = modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .clip(CoverTopShape)
                .testTag(CatalogTestTags.productCoverFallback(code)),
        )
        return
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .clip(CoverTopShape),
    ) {
        if (resolvedUrl == null) {
            DefaultProductCover(
                code = code,
                examKind = examKind,
                format = format,
                isBundle = isBundle,
                locale = locale,
                cardResources = cardResources,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(CatalogTestTags.productCoverFallback(code)),
            )
        } else {
            val context = LocalContext.current
            var imageFailed by remember(resolvedUrl) { mutableStateOf(false) }
            var imageLoaded by remember(resolvedUrl) { mutableStateOf(false) }

            if (imageFailed || !imageLoaded) {
                DefaultProductCover(
                    code = code,
                    examKind = examKind,
                    format = format,
                    isBundle = isBundle,
                    locale = locale,
                    cardResources = cardResources,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (imageFailed) {
                                Modifier.testTag(CatalogTestTags.productCoverFallback(code))
                            } else {
                                Modifier
                            },
                        ),
                )
            }

            if (!imageFailed) {
                val resolvedLoader = imageLoader ?: remember(context) {
                    (context.applicationContext as? Thi360Application)?.imageLoader?.imageLoader
                        ?: SingletonImageLoader.get(context)
                }
                val imageRequest = remember(context, resolvedUrl) {
                    CoilImageRequestBuilder(context).data(resolvedUrl).build()
                }
                val onImageState: (AsyncImagePainter.State) -> Unit = remember(resolvedUrl) {
                    { state ->
                        when (state) {
                            is AsyncImagePainter.State.Success -> {
                                imageLoaded = true
                                imageFailed = false
                            }
                            is AsyncImagePainter.State.Error -> {
                                imageLoaded = false
                                imageFailed = true
                            }
                            else -> Unit
                        }
                    }
                }
                AsyncImage(
                    model = imageRequest,
                    imageLoader = resolvedLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onState = onImageState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(CatalogTestTags.productCover(code)),
                )
            }
        }

        if (discountPercent != null) {
            CatalogChip(
                text = stringResource(R.string.storefront_coverDiscount, discountPercent),
                tone = ChipTone.Accent,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clearAndSetSemantics {},
            )
        }
    }
}

@Composable
private fun DefaultProductCover(
    code: String,
    examKind: ExamKindData,
    format: String,
    isBundle: Boolean,
    locale: AppLocale,
    cardResources: CatalogCardResources? = null,
    modifier: Modifier = Modifier,
) {
    val kindLabel = remember(examKind, locale) {
        CatalogFormatting.pickLocalizedName(examKind.nameVi, examKind.nameEn, locale)
            .ifBlank { examKind.code }
    }
    val footerLabel = if (isBundle) {
        cardResources?.formatBundle ?: stringResource(R.string.storefront_format_BUNDLE)
    } else {
        code
    }

    val style = if (cardResources != null) {
        cardResources.coverStyle(isBundle = isBundle, format = format)
    } else {
        val colors = Thi360Theme.colors
        val fallbackIcon = when {
            isBundle -> CatalogIcons.Bundle
            format == "FULL" -> CatalogIcons.Book
            format == "PART" -> CatalogIcons.Grid
            else -> CatalogIcons.Document
        }
        val painter = rememberVectorPainter(fallbackIcon)
        remember(colors, isBundle, format, painter) {
            when {
                isBundle -> CoverStyle(
                    brush = Brush.linearGradient(listOf(colors.primaryFill, colors.primaryText)),
                    fg = colors.onPrimary,
                    badgeBg = colors.onPrimary.copy(alpha = 0.18f),
                    badgeFg = colors.onPrimary,
                    painter = painter,
                )
                format == "FULL" -> CoverStyle(
                    brush = Brush.linearGradient(listOf(colors.primaryFill, colors.primaryText)),
                    fg = colors.onPrimary,
                    badgeBg = colors.onPrimary.copy(alpha = 0.18f),
                    badgeFg = colors.onPrimary,
                    painter = painter,
                )
                format == "PART" -> CoverStyle(
                    brush = Brush.linearGradient(listOf(colors.primaryContainer, colors.primaryContainerStrong)),
                    fg = colors.primaryText,
                    badgeBg = colors.bgSurface,
                    badgeFg = colors.primaryText,
                    painter = painter,
                )
                else -> CoverStyle(
                    brush = Brush.linearGradient(listOf(colors.bgSurface, colors.primaryContainer)),
                    fg = colors.primaryText,
                    badgeBg = colors.primaryContainer,
                    badgeFg = colors.primaryText,
                    painter = painter,
                )
            }
        }
    }

    Column(
        modifier = modifier
            .background(style.brush)
            .padding(16.dp)
            .clearAndSetSemantics {},
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .background(style.badgeBg, PillShape)
                .clip(PillShape),
        ) {
            Text(
                text = if (isBundle) examKind.code else kindLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = style.badgeFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = ChipTextModifier,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = style.painter,
                contentDescription = null,
                tint = style.fg,
                modifier = Modifier.size(if (isBundle) 24.dp else 18.dp),
            )
            Text(
                text = footerLabel,
                style = if (isBundle) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = style.fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Stable
internal data class CoverStyle(
    val brush: Brush,
    val fg: Color,
    val badgeBg: Color,
    val badgeFg: Color,
    val painter: Painter,
)

@Composable
internal fun ExamDetailHeroCover(
    detail: ProductDetailData,
    apiBaseUrl: String,
    imageLoader: ImageLoader?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resolvedUrl = remember(apiBaseUrl, detail.coverUrl) {
        CatalogFormatting.resolveCoverUrl(apiBaseUrl, detail.coverUrl)
    }
    var imageFailed by remember(resolvedUrl) { mutableStateOf(false) }
    var imageLoaded by remember(resolvedUrl) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 6f)
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)),
    ) {
        if (resolvedUrl == null || imageFailed || !imageLoaded) {
            ExamDetailBrandPlaceholder(
                examKindCode = detail.examKind.code,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(ProductDetailTestTags.HERO_BRAND_PLACEHOLDER),
            )
        }

        if (resolvedUrl != null && !imageFailed) {
            val resolvedLoader = imageLoader ?: remember(context) {
                (context.applicationContext as? Thi360Application)?.imageLoader?.imageLoader
                    ?: SingletonImageLoader.get(context)
            }
            val imageRequest = remember(context, resolvedUrl) {
                CoilImageRequestBuilder(context).data(resolvedUrl).build()
            }
            val onImageState: (AsyncImagePainter.State) -> Unit = remember(resolvedUrl) {
                { state ->
                    when (state) {
                        is AsyncImagePainter.State.Success -> {
                            imageLoaded = true
                            imageFailed = false
                        }
                        is AsyncImagePainter.State.Error -> {
                            imageLoaded = false
                            imageFailed = true
                        }
                        else -> Unit
                    }
                }
            }
            AsyncImage(
                model = imageRequest,
                imageLoader = resolvedLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onState = onImageState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(ProductDetailTestTags.HERO_COVER),
            )
        }
    }
}

@Composable
private fun ExamDetailBrandPlaceholder(
    examKindCode: String,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    Box(
        modifier = modifier
            .background(
                Brush.linearGradient(
                    listOf(colors.primaryContainer, colors.primaryContainerStrong),
                ),
            )
            .padding(20.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BrandMark(markSize = 40.dp, showName = false)
            CatalogChip(
                text = examKindCode,
                tone = ChipTone.Primary,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProductPriceView(
    code: String,
    listPrice: Long,
    price: Long,
    promotion: PromotionBadgeData?,
    locale: AppLocale,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    showPromoEnd: Boolean = true,
    cardResources: CatalogCardResources? = null,
) {
    val colors = Thi360Theme.colors
    val status = Thi360Theme.statusColors
    val priceFormatted = if (cardResources != null) {
        remember(price, locale, cardResources) {
            cardResources.formatPrice(CatalogFormatting.formatPriceAmount(price, locale))
        }
    } else {
        val priceAmount = remember(price, locale) { CatalogFormatting.formatPriceAmount(price, locale) }
        stringResource(R.string.storefront_price, priceAmount)
    }
    val percent = remember(promotion, listPrice, price) {
        if (promotion != null) CatalogFormatting.discountPercent(listPrice, price) else null
    }

    if (percent == null) {
        Text(
            text = priceFormatted,
            style = if (large) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = colors.primaryText,
            modifier = modifier
                .fillMaxWidth()
                .testTag(CatalogTestTags.productPrice(code)),
        )
    } else {
        val listPriceFormatted = if (cardResources != null) {
            remember(listPrice, locale, cardResources) {
                cardResources.formatPrice(CatalogFormatting.formatPriceAmount(listPrice, locale))
            }
        } else {
            val listPriceAmount = remember(listPrice, locale) {
                CatalogFormatting.formatPriceAmount(listPrice, locale)
            }
            stringResource(R.string.storefront_price, listPriceAmount)
        }
        val listPriceA11y = "${stringResource(R.string.storefront_listPriceLabel)} $listPriceFormatted"
        val promoEndDayMonth = remember(promotion) {
            promotion?.endsAt?.let { CatalogFormatting.formatPromoDayMonth(it) }
        }
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = priceFormatted,
                    style = if (large) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.primaryText,
                    modifier = Modifier.testTag(CatalogTestTags.productPrice(code)),
                )
                Text(
                    text = listPriceFormatted,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    textDecoration = TextDecoration.LineThrough,
                    modifier = Modifier
                        .semantics { contentDescription = listPriceA11y }
                        .testTag(CatalogTestTags.productListPrice(code)),
                )
                CatalogChip(
                    text = stringResource(R.string.storefront_discount, percent),
                    tone = ChipTone.Warning,
                    modifier = Modifier.testTag(CatalogTestTags.productDiscount(code)),
                )
            }
            if (showPromoEnd && promoEndDayMonth != null) {
                Text(
                    text = stringResource(R.string.storefront_promoEnds, promoEndDayMonth),
                    style = MaterialTheme.typography.labelMedium,
                    color = status.warning,
                    modifier = Modifier.testTag(CatalogTestTags.productPromoEnd(code)),
                )
            }
        }
    }
}

@Composable
internal fun AccessActionPanel(
    code: String,
    seenVersionNo: Int,
    seenPrice: Long,
    isBundle: Boolean,
    cell: AccessCell,
    variant: AccessVariant,
    onRetryAccess: () -> Unit,
    onOpenDetail: () -> Unit,
    onOpenCheckout: (code: String, versionNo: Int, price: Long) -> Unit,
    onOpenPrepare: (entitlementId: String) -> Unit,
    onOpenAttempt: (attemptId: String) -> Unit,
    onOpenMyExams: () -> Unit,
    modifier: Modifier = Modifier,
    cardResources: CatalogCardResources? = null,
) {
    val colors = Thi360Theme.colors
    val status = Thi360Theme.statusColors
    val spacing = if (variant == AccessVariant.Detail) 12.dp else 8.dp
    val buttonShape = ButtonShape

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        when (cell) {
            AccessCell.Loading -> {
                val loadingLabel = cardResources?.accessLoadingLabel
                    ?: stringResource(R.string.storefront_access_loading)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .background(colors.bgSubtle, buttonShape)
                        .semantics { contentDescription = loadingLabel }
                        .testTag(CatalogTestTags.productAccessLoading(code)),
                )
            }

            AccessCell.Failed -> {
                Text(
                    text = cardResources?.accessLoadErrorLabel
                        ?: stringResource(R.string.storefront_access_loadError),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.dangerText,
                    modifier = Modifier.testTag(CatalogTestTags.productAccessError(code)),
                )
                OutlinedButton(
                    onClick = onRetryAccess,
                    shape = buttonShape,
                    border = cardResources?.outlinedStrongBorder ?: BorderStroke(1.dp, colors.borderStrong),
                    colors = cardResources?.outlinedButtonColors
                        ?: ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag(CatalogTestTags.productAccessRetry(code)),
                ) {
                    Icon(
                        imageVector = CatalogIcons.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = cardResources?.accessReloadLabel
                            ?: stringResource(R.string.storefront_access_reload),
                    )
                }
                if (variant == AccessVariant.Card) {
                    ViewDetailButton(code = code, onClick = onOpenDetail, cardResources = cardResources)
                }
            }

            is AccessCell.Ready -> {
                val model = remember(cell.row, code, seenVersionNo, seenPrice, isBundle, variant) {
                    when (variant) {
                        AccessVariant.Card -> AccessButtons.forCard(
                            row = cell.row,
                            code = code,
                            seenVersionNo = seenVersionNo,
                            seenPrice = seenPrice,
                            isBundle = isBundle,
                        )
                        AccessVariant.Detail -> AccessButtons.forPricePanel(
                            row = cell.row,
                            code = code,
                            seenVersionNo = seenVersionNo,
                            seenPrice = seenPrice,
                        )
                    }
                }

                model.leadNote?.let { note ->
                    AccessNoteText(note = note)
                }

                PrimaryAccessButton(
                    code = code,
                    button = model.primary,
                    onOpenCheckout = onOpenCheckout,
                    onOpenPrepare = onOpenPrepare,
                    onOpenAttempt = onOpenAttempt,
                    onOpenMyExams = onOpenMyExams,
                    cardResources = cardResources,
                )

                model.secondary?.let { secondary ->
                    SecondaryAccessButton(
                        code = code,
                        button = secondary,
                        onOpenCheckout = onOpenCheckout,
                        cardResources = cardResources,
                    )
                }

                model.tailNote?.let { note ->
                    AccessNoteText(
                        note = note,
                        colorOverride = if (note is AccessNote.PendingTopUp) status.warning else null,
                    )
                }

                if (model.showViewDetail) {
                    ViewDetailButton(code = code, onClick = onOpenDetail, cardResources = cardResources)
                }
            }
        }
    }
}

@Composable
private fun AccessNoteText(
    note: AccessNote,
    colorOverride: Color? = null,
) {
    val colors = Thi360Theme.colors
    val text = when (note) {
        AccessNote.ContinueInProgress -> stringResource(R.string.storefront_access_continueNote)
        is AccessNote.AttemptsLeft -> pluralStringResource(
            R.plurals.storefront_access_attemptsLeft,
            note.count,
            note.count,
        )
        AccessNote.Exhausted -> stringResource(R.string.storefront_access_exhaustedNote)
        is AccessNote.PendingTopUp -> stringResource(R.string.storefront_access_pendingTopUp, note.orderCode)
        is AccessNote.CheckingOrder -> stringResource(R.string.storefront_access_checkingNote, note.orderCode)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = colorOverride ?: colors.textSecondary,
    )
}

private val ActionButtonContentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp)

@Composable
private fun CatalogActionButton(
    text: String,
    containerColor: Color,
    contentColor: Color,
    fontWeight: FontWeight,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    border: BorderStroke? = null,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(containerColor, ButtonShape)
            .then(if (border != null) Modifier.border(border, ButtonShape) else Modifier)
            .clip(ButtonShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(ActionButtonContentPadding),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = fontWeight,
            color = contentColor,
        )
    }
}

@Composable
private fun PrimaryAccessButton(
    code: String,
    button: AccessButton,
    onOpenCheckout: (code: String, versionNo: Int, price: Long) -> Unit,
    onOpenPrepare: (entitlementId: String) -> Unit,
    onOpenAttempt: (attemptId: String) -> Unit,
    onOpenMyExams: () -> Unit,
    cardResources: CatalogCardResources? = null,
) {
    val colors = Thi360Theme.colors
    val status = Thi360Theme.statusColors

    when (button) {
        is AccessButton.Checking -> {
            CatalogActionButton(
                text = cardResources?.checkingLabel ?: stringResource(R.string.storefront_access_checking),
                containerColor = status.warningBg,
                contentColor = status.warning,
                fontWeight = FontWeight.SemiBold,
                enabled = false,
                border = cardResources?.checkingBorder ?: BorderStroke(1.dp, status.warning),
                onClick = {},
                modifier = Modifier.testTag(CatalogTestTags.productPrimaryAction(code)),
            )
        }

        is AccessButton.Continue -> {
            val onClick = remember(button.attemptId, onOpenAttempt, onOpenMyExams) {
                {
                    val attemptId = button.attemptId?.trim()?.takeIf { it.isNotEmpty() }
                    if (attemptId != null) onOpenAttempt(attemptId) else onOpenMyExams()
                }
            }
            CatalogActionButton(
                text = cardResources?.continueLabel ?: stringResource(R.string.storefront_access_continue),
                containerColor = colors.primaryFill,
                contentColor = colors.onPrimary,
                fontWeight = FontWeight.SemiBold,
                onClick = onClick,
                modifier = Modifier.testTag(CatalogTestTags.productPrimaryAction(code)),
            )
        }

        is AccessButton.Enter -> {
            val onClick = remember(button.entitlementId, onOpenPrepare, onOpenMyExams) {
                {
                    val entitlementId = button.entitlementId?.trim()?.takeIf { it.isNotEmpty() }
                    if (entitlementId != null) onOpenPrepare(entitlementId) else onOpenMyExams()
                }
            }
            CatalogActionButton(
                text = cardResources?.enterLabel ?: stringResource(R.string.storefront_access_enter),
                containerColor = colors.primaryFill,
                contentColor = colors.onPrimary,
                fontWeight = FontWeight.SemiBold,
                onClick = onClick,
                modifier = Modifier.testTag(CatalogTestTags.productPrimaryAction(code)),
            )
        }

        is AccessButton.Buy -> {
            val onClick = remember(button.code, button.seenVersionNo, button.seenPrice, onOpenCheckout) {
                { onOpenCheckout(button.code, button.seenVersionNo, button.seenPrice) }
            }
            CatalogActionButton(
                text = if (button.isBundle) {
                    cardResources?.buyBundleLabel ?: stringResource(R.string.storefront_access_buyBundle)
                } else {
                    cardResources?.buyLabel ?: stringResource(R.string.storefront_access_buy)
                },
                containerColor = colors.primaryFill,
                contentColor = colors.onPrimary,
                fontWeight = FontWeight.SemiBold,
                onClick = onClick,
                modifier = Modifier.testTag(CatalogTestTags.productPrimaryAction(code)),
            )
        }

        is AccessButton.BuyAgain -> {
            val onClick = remember(button.code, button.seenVersionNo, button.seenPrice, onOpenCheckout) {
                { onOpenCheckout(button.code, button.seenVersionNo, button.seenPrice) }
            }
            CatalogActionButton(
                text = cardResources?.buyAgainLabel ?: stringResource(R.string.storefront_access_buyAgain),
                containerColor = colors.primaryFill,
                contentColor = colors.onPrimary,
                fontWeight = FontWeight.SemiBold,
                onClick = onClick,
                modifier = Modifier.testTag(CatalogTestTags.productPrimaryAction(code)),
            )
        }

        is AccessButton.BuyMore -> {
            val onClick = remember(button.code, button.seenVersionNo, button.seenPrice, onOpenCheckout) {
                { onOpenCheckout(button.code, button.seenVersionNo, button.seenPrice) }
            }
            CatalogActionButton(
                text = cardResources?.buyMoreLabel ?: stringResource(R.string.storefront_access_buyMore),
                containerColor = colors.primaryFill,
                contentColor = colors.onPrimary,
                fontWeight = FontWeight.SemiBold,
                onClick = onClick,
                modifier = Modifier.testTag(CatalogTestTags.productPrimaryAction(code)),
            )
        }
    }
}

@Composable
private fun SecondaryAccessButton(
    code: String,
    button: AccessButton,
    onOpenCheckout: (code: String, versionNo: Int, price: Long) -> Unit,
    cardResources: CatalogCardResources? = null,
) {
    val colors = Thi360Theme.colors
    if (button is AccessButton.BuyMore) {
        val onClick = remember(button.code, button.seenVersionNo, button.seenPrice, onOpenCheckout) {
            { onOpenCheckout(button.code, button.seenVersionNo, button.seenPrice) }
        }
        CatalogActionButton(
            text = cardResources?.buyMoreLabel ?: stringResource(R.string.storefront_access_buyMore),
            containerColor = Color.Transparent,
            contentColor = colors.text,
            fontWeight = FontWeight.Medium,
            border = cardResources?.outlinedStrongBorder ?: BorderStroke(1.dp, colors.borderStrong),
            onClick = onClick,
            modifier = Modifier.testTag(CatalogTestTags.productSecondaryAction(code)),
        )
    }
}

@Composable
private fun ViewDetailButton(
    code: String,
    onClick: () -> Unit,
    cardResources: CatalogCardResources? = null,
) {
    val colors = Thi360Theme.colors
    CatalogActionButton(
        text = cardResources?.viewDetailLabel ?: stringResource(R.string.storefront_access_viewDetail),
        containerColor = colors.bgSubtle,
        contentColor = colors.text,
        fontWeight = FontWeight.Medium,
        border = cardResources?.viewDetailBorder ?: BorderStroke(1.dp, colors.border),
        onClick = onClick,
        modifier = Modifier.testTag(CatalogTestTags.productViewDetail(code)),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProductCardView(
    item: ProductCardItem,
    accessCell: AccessCell,
    isSelected: Boolean,
    locale: AppLocale,
    apiBaseUrl: String,
    imageLoader: ImageLoader?,
    onOpenDetail: (String) -> Unit,
    onRetryAccess: (String) -> Unit,
    onOpenCheckout: (code: String, versionNo: Int, price: Long) -> Unit,
    onOpenPrepare: (entitlementId: String) -> Unit,
    onOpenAttempt: (attemptId: String) -> Unit,
    onOpenMyExams: () -> Unit,
    modifier: Modifier = Modifier,
    cardResources: CatalogCardResources? = null,
) {
    val colors = Thi360Theme.colors
    val discount = remember(item.promotion, item.listPrice, item.price) {
        item.promotion?.let { CatalogFormatting.discountPercent(item.listPrice, item.price) }
    }
    val onOpenThisDetail: () -> Unit = remember(item.code, onOpenDetail) { { onOpenDetail(item.code) } }
    val onRetryThisAccess: () -> Unit = remember(item.code, onRetryAccess) { { onRetryAccess(item.code) } }
    val metaText = if (cardResources != null) {
        remember(item.questionCount, item.durationMinutes, item.attemptsGranted, item.isBundle, locale, cardResources) {
            buildString {
                CatalogFormatting.formatIntRange(item.questionCount, locale)?.let { q ->
                    append(cardResources.formatQuestions(q))
                }
                CatalogFormatting.formatIntRange(item.durationMinutes, locale)?.let { m ->
                    if (isNotEmpty()) append(" · ")
                    append(cardResources.formatMinutes(m))
                }
                if (isNotEmpty()) append(" · ")
                append(cardResources.formatAttempts(item.attemptsGranted, item.isBundle))
            }
        }
    } else {
        val questionsText = remember(item.questionCount, locale) {
            CatalogFormatting.formatIntRange(item.questionCount, locale)
        }
        val minutesText = remember(item.durationMinutes, locale) {
            CatalogFormatting.formatIntRange(item.durationMinutes, locale)
        }
        val attemptsText = if (item.isBundle) {
            pluralStringResource(
                R.plurals.storefront_units_attemptsPerExam,
                item.attemptsGranted,
                item.attemptsGranted,
            )
        } else {
            pluralStringResource(
                R.plurals.storefront_units_attempts,
                item.attemptsGranted,
                item.attemptsGranted,
            )
        }
        val qPart = questionsText?.let { stringResource(R.string.storefront_units_questions, it) }
        val mPart = minutesText?.let { stringResource(R.string.storefront_units_minutes, it) }
        remember(qPart, mPart, attemptsText) {
            listOfNotNull(qPart, mPart, attemptsText).joinToString(" · ")
        }
    }

    val borderStroke = if (cardResources != null) {
        if (isSelected) cardResources.selectedCardBorder else cardResources.cardBorder
    } else {
        BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) colors.primaryFill else colors.border,
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.bgSurface, CardShape)
            .border(border = borderStroke, shape = CardShape)
            .clip(CardShape)
            .testTag(CatalogTestTags.productCard(item.code)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenThisDetail)
                .testTag(CatalogTestTags.productHeader(item.code)),
        ) {
            ProductCover(
                code = item.code,
                coverUrl = item.coverUrl,
                examKind = item.examKind,
                format = item.format,
                isBundle = item.isBundle,
                discountPercent = discount,
                locale = locale,
                apiBaseUrl = apiBaseUrl,
                imageLoader = imageLoader,
                cardResources = cardResources,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val useSimpleChipRow = item.scopeLabel == null && !item.isReview && LocalDensity.current.fontScale <= 1.15f
                if (useSimpleChipRow) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CatalogChip(text = item.examKind.code, tone = ChipTone.Primary)
                        CatalogChip(
                            text = cardResources?.formatLabel(item.format) ?: formatLabel(item.format),
                            tone = ChipTone.Subtle,
                        )
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CatalogChip(text = item.examKind.code, tone = ChipTone.Primary)
                        FormatAndScopeChips(
                            format = item.format,
                            scopeLabel = item.scopeLabel,
                            locale = locale,
                            cardResources = cardResources,
                        )
                        if (item.isReview) {
                            CatalogChip(
                                text = cardResources?.reviewLabel ?: stringResource(R.string.storefront_review),
                                tone = ChipTone.Info,
                            )
                        }
                    }
                }

                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(CatalogTestTags.productTitle(item.code)),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (metaText.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.bgSubtle, MetaBoxShape)
                        .border(
                            border = cardResources?.metaBoxBorder ?: BorderStroke(1.dp, colors.border),
                            shape = MetaBoxShape,
                        )
                        .clip(MetaBoxShape),
                ) {
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = colors.textSecondary,
                        modifier = MetaTextPadding
                            .testTag(CatalogTestTags.productStats(item.code)),
                    )
                }
            }

            ProductPriceView(
                code = item.code,
                listPrice = item.listPrice,
                price = item.price,
                promotion = item.promotion,
                locale = locale,
                cardResources = cardResources,
            )

            AccessActionPanel(
                code = item.code,
                seenVersionNo = item.versionNo,
                seenPrice = item.price,
                isBundle = item.isBundle,
                cell = accessCell,
                variant = AccessVariant.Card,
                onRetryAccess = onRetryThisAccess,
                onOpenDetail = onOpenThisDetail,
                onOpenCheckout = onOpenCheckout,
                onOpenPrepare = onOpenPrepare,
                onOpenAttempt = onOpenAttempt,
                onOpenMyExams = onOpenMyExams,
                cardResources = cardResources,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CatalogFilterSheet(
    filters: StorefrontFiltersData?,
    query: CatalogQuery,
    locale: AppLocale,
    onSelectFormat: (CatalogFormat?) -> Unit,
    onSelectPart: (kindCode: String, partCode: String) -> Unit,
    onSelectSubject: (String?) -> Unit,
    onClearPartAndSubject: () -> Unit,
    onSelectSort: (CatalogSort) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Thi360Theme.colors
    @Suppress("DEPRECATION")
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val availableFormats = remember(filters) { CatalogFilterOptions.formats(filters) }
    val partSubjectOptions = remember(filters, query.kind, locale) {
        CatalogFilterOptions.partAndSubjectOptions(filters, query.kind, locale)
    }
    val selectedPartSubjectKey = remember(query) { CatalogFilterOptions.selectedPartSubjectKey(query) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.bgSurface,
        modifier = Modifier.testTag(CatalogTestTags.FILTER_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.storefront_catalog_filtersLabel),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                    modifier = Modifier.semantics { heading() },
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag(CatalogTestTags.FILTER_SHEET_CLOSE),
                ) {
                    Icon(
                        imageVector = CatalogIcons.Close,
                        contentDescription = stringResource(R.string.storefront_catalog_closeFilters),
                        tint = colors.text,
                    )
                }
            }

            if (availableFormats.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.storefront_catalog_formatLabel),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CatalogSelectableChip(
                            selected = query.format == null,
                            label = stringResource(R.string.storefront_catalog_formatAll),
                            onClick = { onSelectFormat(null) },
                            modifier = Modifier.testTag(CatalogTestTags.FILTER_FORMAT_ALL),
                        )
                        availableFormats.forEach { fmt ->
                            CatalogSelectableChip(
                                selected = query.format == fmt,
                                label = formatLabel(fmt.apiValue),
                                onClick = { onSelectFormat(fmt) },
                                modifier = Modifier.testTag(CatalogTestTags.formatChip(fmt.apiValue)),
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.bgSubtle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(CatalogTestTags.FILTER_FORMAT_HINT),
                    ) {
                        Text(
                            text = "${stringResource(R.string.storefront_catalog_formatHintLabel)} ${stringResource(R.string.storefront_catalog_formatHint)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }

            if (partSubjectOptions.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.storefront_catalog_partLabel),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        partSubjectOptions.forEach { option ->
                            val label = when (option) {
                                PartSubjectOption.All -> stringResource(R.string.storefront_catalog_partAll)
                                is PartSubjectOption.Part -> option.label
                                is PartSubjectOption.Subject -> option.label
                            }
                            val tag = when (option) {
                                PartSubjectOption.All -> CatalogTestTags.FILTER_PART_ALL
                                else -> CatalogTestTags.partSubjectChip(option.key)
                            }
                            CatalogSelectableChip(
                                selected = selectedPartSubjectKey == option.key,
                                label = label,
                                onClick = {
                                    when (option) {
                                        PartSubjectOption.All -> onClearPartAndSubject()
                                        is PartSubjectOption.Part -> onSelectPart(option.kindCode, option.partCode)
                                        is PartSubjectOption.Subject -> onSelectSubject(option.subjectCode)
                                    }
                                },
                                modifier = Modifier.testTag(tag),
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.storefront_catalog_sortLabel),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CatalogSort.entries.forEach { sort ->
                        CatalogSelectableChip(
                            selected = query.sort == sort,
                            label = sortLabel(sort),
                            onClick = { onSelectSort(sort) },
                            modifier = Modifier.testTag(CatalogTestTags.sortChip(sort)),
                        )
                    }
                }
            }

            HorizontalDivider(color = colors.border)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = {
                        onClearAll()
                        onDismiss()
                    },
                    enabled = query.isFiltered,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(CatalogTestTags.FILTER_SHEET_CLEAR),
                ) {
                    Text(text = stringResource(R.string.storefront_catalog_clearFilters))
                }
            }
        }
    }
}

@Composable
internal fun CatalogSelectableChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.bgSubtle,
            labelColor = colors.textSecondary,
            selectedContainerColor = colors.primaryContainer,
            selectedLabelColor = colors.primaryText,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = colors.border,
            selectedBorderColor = colors.primaryFill,
        ),
        modifier = modifier.heightIn(min = 48.dp),
    )
}

@Composable
internal fun SupportContactBlock(
    supportContact: SupportContact,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!supportContact.hasAnyChannel) {
            Text(
                text = stringResource(R.string.landing_support_pending),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
            )
        } else {
            val channels = listOfNotNull(
                supportContact.normalizedPhone,
                supportContact.normalizedEmail,
            ).joinToString(" · ")
            if (channels.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.storefront_detail_policy_contactLine, channels),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
            supportContact.normalizedHours?.let { hours ->
                Text(
                    text = stringResource(R.string.storefront_detail_policy_hoursLine, hours),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        }
    }
}
