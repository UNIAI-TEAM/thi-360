package vn.unicom.thi360.feature.analysis

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.theme.Thi360Theme

@Composable
fun AnalysisTabsBar(
    activeTab: AnalysisSectionTab,
    onSelectHistory: () -> Unit,
    onSelectAnalysis: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val groupDescription = stringResource(R.string.analysis_tabs_label)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = groupDescription }
            .testTag(AnalysisTestTags.TABS_BAR),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            AnalysisTabItem(
                label = stringResource(R.string.analysis_tab_history),
                isSelected = activeTab == AnalysisSectionTab.HISTORY,
                tag = AnalysisTestTags.TAB_HISTORY,
                onClick = onSelectHistory,
                modifier = Modifier.weight(1f),
            )
            AnalysisTabItem(
                label = stringResource(R.string.analysis_tab_analysis),
                isSelected = activeTab == AnalysisSectionTab.ANALYSIS,
                tag = AnalysisTestTags.TAB_ANALYSIS,
                onClick = onSelectAnalysis,
                modifier = Modifier.weight(1f),
            )
        }
        HorizontalDivider(thickness = 1.dp, color = colors.border)
    }
}

@Composable
private fun AnalysisTabItem(
    label: String,
    isSelected: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val textColor = if (isSelected) colors.primaryText else colors.textSecondary

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics { selected = isSelected }
            .clickable(role = Role.Tab, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
        )
        if (isSelected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(colors.primaryFill),
            )
        }
    }
}
