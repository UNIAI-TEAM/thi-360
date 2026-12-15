package vn.unicom.thi360.feature.support

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import vn.unicom.thi360.R
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.network.generated.model.*
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.*
import vn.unicom.thi360.feature.password.RecoveryTopBar
import vn.unicom.thi360.feature.result.ResultFormat
import vn.unicom.thi360.shell.routes.*

private sealed interface SupportChannel {
    data object Opening : SupportChannel
    data object Closed : SupportChannel
    data class Open(val repo: SupportRepository) : SupportChannel
}

/** One repository per active account session: connectivity changes must not rebuild it (or the editor). */
@Composable
private fun supportChannel(): SupportChannel {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as? vn.unicom.thi360.Thi360Application
        ?: return SupportChannel.Closed
    val stack = remember(app) { vn.unicom.thi360.core.session.AppSessionContainer.get(app) }
    val generation by stack.sessionManager.sessionGeneration.collectAsState()
    val active = stack.sessionManager.state.collectAsState().value is vn.unicom.thi360.core.session.SessionState.Active
    val account = stack.sessionManager.currentAccountIdOrNull()
    return key(stack, generation, account, active) {
        produceState<SupportChannel>(SupportChannel.Opening) {
            value = SupportRepository.openForCurrentSession(stack, app.accountScopedStoreProvider)
                ?.let(SupportChannel::Open) ?: SupportChannel.Closed
        }.value
    }
}

@Composable
internal fun SupportEntry(category: String, id: String?) {
    val navigator = LocalAppNavigator.current ?: return
    val source = id?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    Thi360TextButton(onClick = { navigator.openSupport(AppRoute.SupportForm(category, source)) }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.support_report))
    }
}

@Composable
internal fun SupportPage(route: AppRoute?, navigator: AppNavigator) {
    val channel = supportChannel()
    if (channel == SupportChannel.Opening) {
        LoadStateView(LoadState.Loading, onRetry = {}, emptyContent = {}) {}
        return
    }
    val repo = (channel as? SupportChannel.Open)?.repo
    // Ticket and form routes hold an editor: they keep it and show their own error and retry instead.
    val unavailable = repo != null && repo.closed.collectAsState().value && route == AppRoute.Support
    if (repo == null || unavailable || !repo.permitted() || route == null) {
        val scope = rememberCoroutineScope()
        val colors = Thi360Theme.colors
        var checking by remember(repo) { mutableStateOf(false) }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.bgPage),
        ) {
            RecoveryTopBar(
                title = stringResource(R.string.support_title),
                onNavigationClick = { navigator.back() },
                navigationContentDescription = stringResource(R.string.support_back),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.support_closed), color = colors.text)
                Text(
                    AppEnvironment.supportContact.formattedSummary() ?: stringResource(R.string.landing_support_pending),
                    color = colors.textSecondary,
                )
                if (unavailable) SupportAction(R.string.common_retry, !checking) {
                    checking = true
                    scope.launch {
                        try { withContext(Dispatchers.IO) { checkNotNull(repo).recheck() } }
                        catch (e: CancellationException) { throw e } catch (_: Exception) {}
                        finally { checking = false }
                    }
                }
            }
        }
        return
    }
    key(repo, route) {
        when (route) {
            is AppRoute.SupportForm -> SupportEditor(repo, route, null, navigator)
            AppRoute.Support, is AppRoute.SupportTicket -> ListDetailLayout(
                selected = (route as? AppRoute.SupportTicket)?.id,
                list = { TicketList(repo, navigator) },
                detail = { TicketDetail(repo, it, navigator) },
                emptyDetail = { Text(stringResource(R.string.support_choose), Modifier.padding(16.dp)) },
            )
            else -> Unit
        }
    }
}

@Composable
internal fun SupportAction(label: Int, enabled: Boolean = true, click: () -> Unit) {
    Thi360TextButton(onClick = click, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(label)) }
}

@Composable
internal fun Notice(text: String, color: Color = Color.Unspecified) {
    Text(text, color = color, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/**
 * Loads data once with a full-screen loading state; subsequent reloads keep existing content mounted
 * so forms and scroll state are never torn down or flashed with Loading.
 */
@Composable
private fun <T> SupportLoad(
    load: suspend () -> T,
    content: @Composable (data: T, refreshing: Boolean, refreshError: Boolean, reload: () -> Unit) -> Unit,
) {
    var version by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<LoadState<T>>(LoadState.Loading) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshError by remember { mutableStateOf(false) }
    val retry = { version++; Unit }
    LaunchedEffect(version) {
        val existing = (state as? LoadState.Loaded)?.value
        if (existing == null) {
            state = LoadState.Loading
        } else {
            refreshing = true
        }
        refreshError = false
        try {
            state = LoadState.Loaded(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (existing == null || e.code() in setOf(401, 403, 404)) {
                state = LoadState.Failed(if (e.code() == 404) LoadFailureKind.NotFound else LoadFailureKind.Server)
            } else {
                refreshError = true
            }
        } catch (_: Exception) {
            if (existing == null) {
                state = LoadState.Failed(LoadFailureKind.Offline)
            } else {
                refreshError = true
            }
        } finally {
            refreshing = false
        }
    }
    LoadStateView(state, onRetry = retry, emptyContent = {}) { data ->
        content(data, refreshing, refreshError, retry)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TicketList(repo: SupportRepository, navigator: AppNavigator) {
    val colors = Thi360Theme.colors
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = tickets, 1 = receipts
    var filter by remember { mutableStateOf<TicketView.State?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bgPage),
    ) {
        RecoveryTopBar(
            title = stringResource(R.string.support_title),
            onNavigationClick = { navigator.back() },
            navigationContentDescription = stringResource(R.string.support_back),
        )
        SupportLoad(load = { withContext(Dispatchers.IO) { repo.ticketSummary() } }) { (snapshot, stale), refreshing, refreshError, reload ->
            val tickets = snapshot.items
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (refreshing) {
                    LinearProgressIndicator(
                        color = colors.primaryFill,
                        trackColor = colors.bgSubtle,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Thi360Button(
                        onClick = { navigator.openSupport(AppRoute.SupportForm()) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryFill,
                            contentColor = colors.onPrimary,
                        ),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.support_new), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Thi360OutlinedButton(
                        onClick = reload,
                        enabled = !refreshing,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.borderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.support_refresh))
                    }
                }

                if (stale) {
                    StaleBanner(
                        message = stringResource(
                            R.string.support_offline,
                            ResultFormat.formatDateTime(
                                java.time.Instant.ofEpochMilli(snapshot.checkedAt).atOffset(java.time.ZoneOffset.UTC),
                            ).orEmpty(),
                        ),
                        onRetry = reload,
                        retryEnabled = !refreshing,
                    )
                } else if (refreshError) {
                    StaleBanner(
                        message = stringResource(R.string.support_error),
                        onRetry = reload,
                        retryEnabled = !refreshing,
                    )
                }

                val tabs = listOf(R.string.support_title, R.string.support_receipts)
                Thi360SlidingSegmentedRow(
                    selectedIndex = selectedTab,
                    segmentCount = tabs.size,
                    activeContainerColor = colors.primaryFill,
                    inactiveContainerColor = colors.bgSurface,
                    activeContentColor = colors.onPrimary,
                    inactiveContentColor = colors.textSecondary,
                    activeBorderColor = colors.primaryFill,
                    inactiveBorderColor = colors.border,
                    modifier = Modifier.fillMaxWidth(),
                ) { segColors ->
                    tabs.forEachIndexed { index, labelRes ->
                        SegmentedButton(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            shape = SegmentedButtonDefaults.itemShape(index, tabs.size),
                            colors = segColors,
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (selectedTab == 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val options: List<TicketView.State?> = listOf(null) +
                            TicketView.State.entries.filter { it != TicketView.State.UNKNOWN_DEFAULT_OPEN_API }
                        options.forEach { stateOption ->
                            val selected = filter == stateOption
                            FilterChip(
                                selected = selected,
                                onClick = { filter = stateOption },
                                label = {
                                    Text(stringResource(stateOption?.let(::stateLabel) ?: R.string.support_all))
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = colors.primaryFill,
                                    selectedLabelColor = colors.onPrimary,
                                    containerColor = colors.bgSurface,
                                    labelColor = colors.textSecondary,
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = colors.border,
                                    selectedBorderColor = colors.primaryFill,
                                ),
                            )
                        }
                    }

                    val visible = tickets.filter { filter == null || it.state == filter }
                    if (visible.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.bgSurface,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(if (filter != null) R.string.support_no_match else R.string.support_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textMuted,
                                )
                                if (filter != null) {
                                    SupportAction(R.string.support_clear_filter) { filter = null }
                                }
                            }
                        }
                    } else {
                        visible.forEach { ticket ->
                            TicketListCard(
                                ticket = ticket,
                                onOpen = { navigator.openSupport(AppRoute.SupportTicket(ticket.ticketId)) },
                            )
                        }
                    }
                } else {
                    ReceiptsTabContent(repo = repo, navigator = navigator)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TicketListCard(
    ticket: TicketView,
    onOpen: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val code = normalizedTicketCode(ticket.code)
    val received = ResultFormat.formatDateTime(ticket.receivedAt)
    val latest = ResultFormat.formatDateTime(ticket.latestVisibleAt)?.takeIf { it != received }
    val heading = ticket.shortTitle?.trim()?.takeIf { it.isNotEmpty() }
        ?: code?.let { stringResource(R.string.support_detail_title, it) }
        ?: stringResource(R.string.support_ticket_fallback)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = heading,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                SupportStatusChip(
                    label = stringResource(stateLabel(ticket.state)),
                    tone = ticketStateTone(ticket.state),
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(categoryLabel(ticket.category.name)),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.textSecondary,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                if (code != null) {
                    SupportCodeCopyRow(code = code)
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (received != null) {
                    Text(
                        text = stringResource(R.string.support_received, received),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.textMuted,
                    )
                }
                if (latest != null) {
                    Text(
                        text = stringResource(R.string.support_latest, latest),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.textMuted,
                    )
                }
            }

            Text(
                text = deadlineLabel(ticket),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = colors.textMuted,
            )
        }
    }
}

@Composable
private fun ReceiptsTabContent(
    repo: SupportRepository,
    navigator: AppNavigator,
) {
    val colors = Thi360Theme.colors
    var receipts by remember(repo) { mutableStateOf<List<TicketReceipt>?>(null) }
    var failed by remember(repo) { mutableStateOf(false) }
    var reloadKey by remember(repo) { mutableIntStateOf(0) }

    LaunchedEffect(repo, reloadKey) {
        failed = false
        try {
            val loaded = mutableListOf<TicketReceipt>()
            var cursor: String? = null
            do {
                val page = withContext(Dispatchers.IO) { repo.receipts(cursor) }
                loaded += page.items.filter { it.result == TicketReceipt.Result.RECORDED && it.ticketId != null }
                cursor = page.nextCursor
            } while (cursor != null)
            receipts = loaded
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }

    if (failed) {
        Notice(stringResource(R.string.support_error), color = colors.dangerText)
        SupportAction(R.string.common_retry) { reloadKey++ }
    }
    val rows = receipts
    if (rows == null) {
        if (!failed) {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.primaryFill)
            }
        }
        return
    }
    if (rows.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.bgSurface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.support_no_receipts),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
                modifier = Modifier.padding(20.dp),
            )
        }
        return
    }
    rows.forEach { receipt ->
        val ticketId = receipt.ticketId ?: return@forEach
        val code = normalizedTicketCode(receipt.code)
        val received = ResultFormat.formatDateTime(receipt.receivedAt)
        val title = code?.let { stringResource(R.string.support_receipt_title, it) }
            ?: stringResource(R.string.support_receipt_fallback)
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.bgSurface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { navigator.openSupport(AppRoute.SupportTicket(ticketId)) },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    SupportStatusChip(
                        label = stringResource(R.string.support_recorded),
                        tone = SupportStatusTone.SUCCESS,
                    )
                }
                if (code != null) {
                    SupportCodeCopyRow(code = code)
                }
                if (received != null) {
                    Text(
                        text = stringResource(R.string.support_received, received),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.textMuted,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TicketDetail(repo: SupportRepository, id: UUID, navigator: AppNavigator) {
    val colors = Thi360Theme.colors
    key(id) {
        var replied by remember(id) { mutableStateOf(false) }
        SupportLoad(load = {
            withContext(Dispatchers.IO) {
                val ticket = repo.ticket(id)
                val messages = mutableListOf<PublicMessage>()
                var cursor: String? = null
                do {
                    val page = repo.messages(id, cursor)
                    messages.addAll(page.items)
                    cursor = page.nextCursor
                } while (cursor != null)
                ticket to messages.sortedBy { it.receivedAt }
            }
        }) { (ticket, messages), refreshing, refreshError, reload ->
            val code = normalizedTicketCode(ticket.code)
            val topTitle = code?.let { stringResource(R.string.support_detail_title, it) }
                ?: stringResource(R.string.support_title)
            val scroll = rememberScrollState()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.bgPage),
            ) {
                RecoveryTopBar(
                    title = topTitle,
                    onNavigationClick = { navigator.back() },
                    navigationContentDescription = stringResource(R.string.support_back),
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        .keepFocusedFieldAboveKeyboard(scroll)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (refreshing) {
                        LinearProgressIndicator(
                            color = colors.primaryFill,
                            trackColor = colors.bgSubtle,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (refreshError) {
                        StaleBanner(
                            message = stringResource(R.string.support_error),
                            onRetry = reload,
                            retryEnabled = !refreshing,
                        )
                    }
                    if (replied) {
                        Notice(stringResource(R.string.support_sent), color = Thi360Theme.statusColors.success)
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.bgSurface,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ticket.shortTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { summary ->
                                Text(
                                    text = summary,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.text,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                SupportStatusChip(
                                    label = stringResource(stateLabel(ticket.state)),
                                    tone = ticketStateTone(ticket.state),
                                )
                                Text(
                                    text = stringResource(categoryLabel(ticket.category.name)),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textSecondary,
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                )
                                if (code != null) {
                                    SupportCodeCopyRow(code = code)
                                }
                            }
                            ResultFormat.formatDateTime(ticket.receivedAt)?.let { received ->
                                Text(
                                    text = stringResource(R.string.support_received, received),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    color = colors.textMuted,
                                )
                            }
                            Text(
                                text = deadlineLabel(ticket),
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.textMuted,
                            )
                            ticket.relatedTicketId?.let { related ->
                                val relatedCode = repo.cachedCode(related)
                                val label = if (relatedCode != null) {
                                    stringResource(R.string.support_related) + ": " + relatedCode
                                } else {
                                    stringResource(R.string.support_related)
                                }
                                Thi360TextButton(
                                    onClick = { navigator.openSupport(AppRoute.SupportTicket(related)) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(label)
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.support_conversation),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.text,
                        )
                        SupportAction(R.string.support_refresh, enabled = !refreshing, click = reload)
                    }

                    if (messages.isEmpty()) {
                        Text(
                            text = stringResource(R.string.support_no_messages),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted,
                        )
                    } else {
                        messages.forEach { message ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.bgSurface,
                                border = BorderStroke(1.dp, colors.border),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (message.author == PublicMessage.Author.LEARNER) R.string.support_you else R.string.support_team,
                                        ) + " · " + ResultFormat.formatDateTime(message.receivedAt).orEmpty(),
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        color = colors.textSecondary,
                                    )
                                    Text(
                                        text = message.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.text,
                                    )
                                    message.files.forEach { file -> SupportFileView(repo, file) }
                                }
                            }
                        }
                    }

                    when (ticket.state) {
                        TicketView.State.RESOLVED -> {
                            SupportAction(R.string.support_follow) {
                                val categoryName = if (ticket.category == TicketView.Category.UNKNOWN_DEFAULT_OPEN_API) {
                                    "OTHER"
                                } else {
                                    ticket.category.name
                                }
                                navigator.openSupport(AppRoute.SupportForm(categoryName, ticket.source?.id, id))
                            }
                        }
                        TicketView.State.NEW,
                        TicketView.State.IN_PROGRESS,
                        -> {
                            SupportEditor(
                                repo = repo,
                                route = AppRoute.SupportForm(),
                                ticket = id,
                                navigator = navigator,
                                afterReply = {
                                    replied = true
                                    reload()
                                },
                            )
                        }
                        TicketView.State.UNKNOWN_DEFAULT_OPEN_API -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun deadlineLabel(ticket: TicketView): String {
    val deadline = ResultFormat.formatDateTime(ticket.publicDeadlineAt) ?: return stringResource(R.string.support_deadline)
    return stringResource(R.string.support_deadline_at, deadline)
}

internal fun stateLabel(state: TicketView.State): Int = when (state) {
    TicketView.State.NEW -> R.string.support_state_new
    TicketView.State.IN_PROGRESS -> R.string.support_state_progress
    TicketView.State.RESOLVED -> R.string.support_state_resolved
    TicketView.State.UNKNOWN_DEFAULT_OPEN_API -> R.string.unknown_update_app_to_view
}

internal fun categoryLabel(name: String): Int = when (name) {
    "ORDER" -> R.string.support_order
    "ATTEMPT" -> R.string.support_attempt
    "RESULT" -> R.string.support_result
    "AI" -> R.string.support_ai
    else -> R.string.support_other
}
