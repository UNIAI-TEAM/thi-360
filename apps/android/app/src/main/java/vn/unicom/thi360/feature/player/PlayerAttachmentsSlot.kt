package vn.unicom.thi360.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import java.io.Closeable
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import vn.unicom.thi360.core.network.generated.model.AttemptItemView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.session.SessionCleanup
import vn.unicom.thi360.feature.attachments.controller.AttemptAudioController
import vn.unicom.thi360.feature.attachments.gateway.AttemptAudioGateway
import vn.unicom.thi360.feature.attachments.model.AttachmentMerge
import vn.unicom.thi360.feature.attachments.model.PauseReason
import vn.unicom.thi360.feature.attachments.model.QuestionAttachment
import vn.unicom.thi360.feature.attachments.playback.AudioPlaybackEngine
import vn.unicom.thi360.feature.attachments.ui.AttachmentsView
import vn.unicom.thi360.feature.attachments.ui.AttemptAudioPlayer
import vn.unicom.thi360.feature.attachments.ui.rememberAttachmentOpener
import vn.unicom.thi360.feature.attachments.viewer.AttachmentOpenState
import vn.unicom.thi360.feature.attachments.viewer.ViewerIntentLauncher
import vn.unicom.thi360.feature.attemptengine.AttemptEngine
import vn.unicom.thi360.feature.attemptengine.CloseTarget
import vn.unicom.thi360.feature.attemptengine.PartId
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource

@Immutable
data class PlayerAttachmentContext(
    val attempt: AttemptStateResponse,
    val item: AttemptItemView,
    val isReadOnly: Boolean,
    val partId: PartId? = null,
    val childItems: List<AttemptItemView> = emptyList(),
) {
    companion object {
        fun hasAttachments(
            item: AttemptItemView,
            childItems: List<AttemptItemView> = emptyList(),
        ): Boolean = AttachmentMerge.mergeQuestionAttachments(
            parentAttachments = item.attachments,
            childItems = childItems.takeIf { it.isNotEmpty() },
        ).isNotEmpty()
    }
}

interface PlayerAttachmentHost {
    @Composable
    fun RenderAttachments(context: PlayerAttachmentContext)

    fun onBeforeClose(target: CloseTarget) {}

    fun onActivePartChanged(activePartId: PartId?) {}
}

class LivePlayerAttachmentHost(
    private val attemptId: UUID,
    private val engine: AttemptEngine,
    private val gateway: AttemptAudioGateway,
    private val assetSource: AttemptAssetSource,
    private val scope: CoroutineScope,
    private val playbackEngineFactory: (CoroutineScope) -> AudioPlaybackEngine,
    private val sessionCleanup: SessionCleanup? = null,
    private val viewerIntentLauncher: ViewerIntentLauncher? = null,
) : PlayerAttachmentHost, Closeable {
    private val lock = Any()
    private val controllersByKey = LinkedHashMap<String, AttemptAudioController>()
    private var closed = false

    @Composable
    override fun RenderAttachments(context: PlayerAttachmentContext) {
        val attachments = remember(context.item.attachments, context.childItems) {
            AttachmentMerge.mergeQuestionAttachments(
                parentAttachments = context.item.attachments,
                childItems = context.childItems.takeIf { it.isNotEmpty() },
            )
        }
        if (attachments.isEmpty()) return

        val hasNonAudio = remember(attachments) { attachments.any { !it.isAudio } }
        val opener = if (hasNonAudio) {
            rememberAttachmentOpener(
                assetSource = assetSource,
                sessionCleanup = sessionCleanup,
                customLauncher = viewerIntentLauncher,
            )
        } else {
            null
        }
        val openState = if (opener != null) {
            opener.state.collectAsStateWithLifecycle().value
        } else {
            AttachmentOpenState.Idle
        }
        val coroutineScope = rememberCoroutineScope()

        AttachmentsView(
            attachments = attachments,
            audioPlayer = { attachment ->
                val controller = remember(this, context.partId, attachment.assetId) {
                    controllerFor(
                        attachment = attachment,
                        partId = context.partId,
                        initialExternalDisabled = context.isReadOnly,
                    )
                }
                if (controller != null) {
                    LaunchedEffect(controller, context.isReadOnly) {
                        controller.setExternalDisabled(context.isReadOnly)
                    }
                    // Route-level AudioLifecycleBridge and onActivePartChanged own pause semantics
                    // so scrolling a LazyColumn item off-screen within the same part does not stop audio.
                    AttemptAudioPlayer(
                        controller = controller,
                        attachLifecycle = false,
                    )
                }
            },
            onOpenAttachment = { attachment ->
                if (opener != null) {
                    coroutineScope.launch {
                        opener.open(attachment)
                    }
                }
            },
            openState = openState,
        )
    }

    override fun onBeforeClose(target: CloseTarget) {
        val controllers = snapshotControllers()
        for (controller in controllers) {
            when (target) {
                CloseTarget.Attempt -> controller.pauseForInterruption(PauseReason.LeftScreen)
                is CloseTarget.Part -> {
                    if (controller.partId == null || controller.partId == target.partId) {
                        controller.pauseForInterruption(PauseReason.LeftScreen)
                    }
                }
            }
        }
    }

    override fun onActivePartChanged(activePartId: PartId?) {
        val targetPartId = activePartId ?: return
        val controllers = snapshotControllers()
        for (controller in controllers) {
            if (controller.partId != null && controller.partId != targetPartId) {
                controller.onLeaveScreen()
            }
        }
    }

    fun onAppBackgrounded() {
        for (controller in snapshotControllers()) {
            controller.onAppBackgrounded()
        }
    }

    fun onLeaveScreen() {
        for (controller in snapshotControllers()) {
            controller.onLeaveScreen()
        }
    }

    override fun close() {
        val controllers = synchronized(lock) {
            if (closed) return
            closed = true
            controllersByKey.values.toList().also { controllersByKey.clear() }
        }
        for (controller in controllers) {
            controller.close()
        }
    }

    private fun snapshotControllers(): List<AttemptAudioController> = synchronized(lock) {
        if (closed) emptyList() else controllersByKey.values.toList()
    }

    private fun controllerFor(
        attachment: QuestionAttachment,
        partId: PartId?,
        initialExternalDisabled: Boolean,
    ): AttemptAudioController? = synchronized(lock) {
        if (closed) return null
        val key = "${partId?.toString().orEmpty()}::${attachment.assetId}"
        controllersByKey[key]?.let { return it }
        AttemptAudioController(
            attemptId = attemptId,
            assetId = attachment.assetId,
            partId = partId,
            fileName = attachment.fileName,
            engine = engine,
            gateway = gateway,
            playbackEngine = playbackEngineFactory(scope),
            scope = scope,
            sessionCleanup = sessionCleanup,
            externalDisabled = initialExternalDisabled,
        ).also { controllersByKey[key] = it }
    }
}

internal class PlayerAttachmentHostViewModel(
    attemptId: UUID,
    engine: AttemptEngine,
    gateway: AttemptAudioGateway,
    val assetSource: AttemptAssetSource,
    private val ownsAssetSource: Boolean,
    playbackEngineFactory: (CoroutineScope) -> AudioPlaybackEngine,
    sessionCleanup: SessionCleanup? = null,
    viewerIntentLauncher: ViewerIntentLauncher? = null,
) : ViewModel() {

    val attachmentHost: LivePlayerAttachmentHost = LivePlayerAttachmentHost(
        attemptId = attemptId,
        engine = engine,
        gateway = gateway,
        assetSource = assetSource,
        scope = viewModelScope,
        playbackEngineFactory = playbackEngineFactory,
        sessionCleanup = sessionCleanup,
        viewerIntentLauncher = viewerIntentLauncher,
    )

    override fun onCleared() {
        attachmentHost.close()
        if (ownsAssetSource) {
            assetSource.close()
        }
    }

    class Factory(
        private val attemptId: UUID,
        private val engine: AttemptEngine,
        private val gatewayProvider: () -> AttemptAudioGateway,
        private val assetSourceProvider: () -> AttemptAssetSource,
        private val ownsAssetSource: Boolean,
        private val playbackEngineFactory: (CoroutineScope) -> AudioPlaybackEngine,
        private val sessionCleanup: SessionCleanup? = null,
        private val viewerIntentLauncher: ViewerIntentLauncher? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(PlayerAttachmentHostViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return PlayerAttachmentHostViewModel(
                attemptId = attemptId,
                engine = engine,
                gateway = gatewayProvider(),
                assetSource = assetSourceProvider(),
                ownsAssetSource = ownsAssetSource,
                playbackEngineFactory = playbackEngineFactory,
                sessionCleanup = sessionCleanup,
                viewerIntentLauncher = viewerIntentLauncher,
            ) as T
        }
    }
}

val LocalPlayerAttachmentHost = staticCompositionLocalOf<PlayerAttachmentHost?> { null }
