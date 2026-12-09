package vn.unicom.thi360.shell.routes

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import vn.unicom.thi360.R
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.network.ConnectivityMonitor
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.ui.Thi360AnimatedSnackbarHost
import vn.unicom.thi360.feature.analysis.AnalysisRange
import vn.unicom.thi360.feature.analysis.AnalysisRepository
import vn.unicom.thi360.feature.analysis.AnalysisScreen
import vn.unicom.thi360.feature.analysis.AnalysisViewModel
import vn.unicom.thi360.feature.myexams.NavigationClickGuard
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.formula.RaTeXFormulaEngine
import vn.unicom.thi360.shell.Destination

data class AnalysisRouteDependencies(
    val repository: AnalysisRepository,
    val connectivityMonitor: ConnectivityMonitor,
    val formulaEngineFactory: ((Context) -> FormulaEngine?)? = null,
    val pollIntervalMillis: Long = AnalysisViewModel.DEFAULT_COMMENTARY_POLL_INTERVAL_MILLIS,
    val onOpenStorefrontUrl: ((String) -> Unit)? = null,
    val clickGuardFactory: () -> NavigationClickGuard = { NavigationClickGuard() },
)

val LocalAnalysisDependenciesOverride = staticCompositionLocalOf<AnalysisRouteDependencies?> { null }

fun NavGraphBuilder.analysisGraph(
    tab: Destination,
    navigator: AppNavigator,
    showCompactBrandHeader: Boolean = false,
) {
    composable(
        route = AppRoute.tabRoute(tab, AppRoute.ANALYSIS_PATTERN),
        arguments = listOf(
            navArgument(AppRoute.ARG_ANALYSIS_KIND) {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            },
            navArgument(AppRoute.ARG_ANALYSIS_SUBJECT_ITEM_ID) {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            },
            navArgument(AppRoute.ARG_ANALYSIS_SUBJECT_CODE) {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            },
            navArgument(AppRoute.ARG_ANALYSIS_RANGE) {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            },
        ),
    ) { backStackEntry ->
        val args = backStackEntry.arguments
        AnalysisRoute(
            backStackEntry = backStackEntry,
            navigator = navigator,
            showCompactBrandHeader = showCompactBrandHeader,
            initialKindCode = args?.getString(AppRoute.ARG_ANALYSIS_KIND)?.let(AppRoute::decodeSegment),
            initialSubjectItemId = args?.getString(AppRoute.ARG_ANALYSIS_SUBJECT_ITEM_ID)?.let(AppRoute::decodeSegment),
            initialSubjectCode = args?.getString(AppRoute.ARG_ANALYSIS_SUBJECT_CODE)?.let(AppRoute::decodeSegment),
            initialRange = args?.getString(AppRoute.ARG_ANALYSIS_RANGE)?.let(AppRoute::decodeSegment)?.let(AnalysisRange::fromWire),
        )
    }
}

private class AnalysisViewModelHolder(
    savedStateHandle: SavedStateHandle,
    repository: AnalysisRepository,
    connectivityMonitor: ConnectivityMonitor,
    initialKindCode: String?,
    initialSubjectItemId: String?,
    initialSubjectCode: String?,
    initialRange: AnalysisRange?,
    localeProvider: () -> String,
    pollIntervalMillis: Long,
) : ViewModel() {
    val controller = AnalysisViewModel(
        savedStateHandle = savedStateHandle,
        repository = repository,
        connectivityMonitor = connectivityMonitor,
        scope = viewModelScope,
        initialKindCode = initialKindCode,
        initialSubjectItemId = initialSubjectItemId,
        initialSubjectCode = initialSubjectCode,
        initialRange = initialRange,
        localeProvider = localeProvider,
        pollIntervalMillis = pollIntervalMillis,
    )

    override fun onCleared() {
        controller.close()
    }
}

@Composable
private fun AnalysisRoute(
    backStackEntry: NavBackStackEntry,
    navigator: AppNavigator,
    showCompactBrandHeader: Boolean,
    initialKindCode: String?,
    initialSubjectItemId: String?,
    initialSubjectCode: String?,
    initialRange: AnalysisRange?,
) {
    val context = LocalContext.current
    val override = LocalAnalysisDependenciesOverride.current
    val app = remember(context) { context.applicationContext as? Thi360Application }
    val sessionStack = remember(context) { AppSessionContainer.get(context) }
    val locale = LocalAppLocale.current
    val latestLocale by rememberUpdatedState(locale)
    val repository = remember(override, sessionStack) {
        override?.repository ?: AnalysisRepository.fromSessionStack(sessionStack)
    }
    val connectivityMonitor = override?.connectivityMonitor
        ?: remember(app) { app?.connectivityMonitor ?: MutableConnectivityMonitor(initialOnline = true) }

    val holder = remember(backStackEntry, repository, connectivityMonitor, override) {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return AnalysisViewModelHolder(
                    savedStateHandle = backStackEntry.savedStateHandle,
                    repository = repository,
                    connectivityMonitor = connectivityMonitor,
                    initialKindCode = initialKindCode,
                    initialSubjectItemId = initialSubjectItemId,
                    initialSubjectCode = initialSubjectCode,
                    initialRange = initialRange,
                    localeProvider = { latestLocale.languageTag },
                    pollIntervalMillis = override?.pollIntervalMillis
                        ?: AnalysisViewModel.DEFAULT_COMMENTARY_POLL_INTERVAL_MILLIS,
                ) as T
            }
        }
        ViewModelProvider(backStackEntry, factory)[
            "analysis:${backStackEntry.id}:${System.identityHashCode(repository)}",
            AnalysisViewModelHolder::class.java,
        ]
    }
    val controller = holder.controller
    val uiState by controller.state.collectAsStateWithLifecycle()

    val formulaEngine = remember(context, override) {
        val factory = override?.formulaEngineFactory
        if (factory != null) {
            factory(context)
        } else {
            runCatching { RaTeXFormulaEngine(context) }.getOrNull()
        }
    }

    LaunchedEffect(controller) {
        controller.onAppear()
    }

    LaunchedEffect(locale) {
        controller.onLocaleChanged(locale.languageTag)
    }

    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var messageJob by remember { mutableStateOf<Job?>(null) }
    val clickGuard = remember(override) { override?.clickGuardFactory?.invoke() ?: NavigationClickGuard() }

    val openStorefront: (String?) -> Unit = { kindCode ->
        val base = AppEnvironment.webBaseUrl.trimEnd('/')
        val url = if (!kindCode.isNullOrBlank()) {
            "$base/?kind=${Uri.encode(kindCode.trim())}"
        } else {
            "$base/"
        }
        val customHandler = override?.onOpenStorefrontUrl
        if (customHandler != null) {
            customHandler(url)
        } else if (!connectivityMonitor.online.value) {
            messageJob?.cancel()
            messageJob = scope.launch {
                snackbarHostState.showSnackbar(resources.getString(R.string.home_moreExams_offline))
            }
        } else {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                messageJob?.cancel()
                messageJob = scope.launch {
                    snackbarHostState.showSnackbar(resources.getString(R.string.home_moreExams_openFailed))
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AnalysisScreen(
            uiState = uiState,
            showCompactBrandHeader = showCompactBrandHeader,
            onSelectHistoryTab = { navigator.openHistoryFromAnalysis() },
            onSelectKind = controller::selectKind,
            onSelectSubject = controller::selectSubject,
            onSelectRange = controller::selectRange,
            onSelectProgressTopic = controller::selectProgressTopic,
            onRetry = controller::retry,
            onRetryCommentary = controller::retryCommentary,
            onOpenAiOutput = controller::recordOutputView,
            onReportAiOutput = { outputId ->
                val sourceUuid = runCatching { UUID.fromString(outputId) }.getOrNull()
                navigator.openSupport(AppRoute.SupportForm(category = "AI", source = sourceUuid))
            },
            onStartPrepare = { entitlementId -> navigator.openPrepare(entitlementId) },
            onOpenStorefront = openStorefront,
            onOpenReviewQuestion = { attemptId, itemId ->
                navigator.openReview(attemptId = attemptId, itemId = itemId)
            },
            onGoToMyExams = { navigator.switchTab(Destination.MyExams, reload = false) },
            formulaEngine = formulaEngine,
            clickGuard = clickGuard,
        )
        Thi360AnimatedSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
