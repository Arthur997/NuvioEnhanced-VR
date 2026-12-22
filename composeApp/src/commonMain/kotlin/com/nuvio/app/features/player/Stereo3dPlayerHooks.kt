package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EventSeat
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.delay

/*
 * Immersive cinema (Meta Quest) integration points for the player. Everything the player needs
 * lives here and in the platform quest3d package, so upstream player files only carry one-line
 * calls in.
 *
 * On a headset the whole app runs inside an immersive screen: browsing happens on a panel over
 * the screen of a room, and a film is handed to that screen, where this same player screen is
 * drawn on a transparent panel over a video panel that can show a different picture to each eye.
 */

/** How the picture for each eye is packed into one video frame. */
enum class StereoLayout(val label: String) {
    /** A flat film: one picture, shown to both eyes. */
    Mono("2D"),
    SideBySide("3D SBS"),
    OverUnder("3D OU"),

    /** A 3D film watched flat: both eyes get the left picture of a side-by-side frame. */
    SideBySideFlat("2D (SBS)"),

    /** A 3D film watched flat: both eyes get the top picture of an over-under frame. */
    OverUnderFlat("2D (OU)"),
}

/**
 * Continuous slider control inside an [ImmersiveOptionGroup], with +/- nudge buttons for
 * comfortable headset pointer adjustment.
 */
class ImmersiveSliderOption(
    val value: () -> Float,
    val onValueChange: (Float) -> Unit,
    val valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    val step: Float = 0.05f,
    val formatValue: (Float) -> String,
)

/**
 * One setting of the immersive screen, as a list of choices and/or a continuous [slider], with
 * a [hint] of what it changes.
 * [selectedIndex], [isShown] and [isEnabled] must read snapshot state, so the list follows the
 * selection, drops the settings that change nothing where the viewer now is, and greys out the
 * choices that are not to be had there.
 */
class ImmersiveOptionGroup(
    val title: String,
    val labels: List<String> = emptyList(),
    val selectedIndex: () -> Int = { -1 },
    val onSelected: (Int) -> Unit = {},
    val hint: String = "",
    val isShown: () -> Boolean = { true },
    val isEnabled: (Int) -> Boolean = { true },
    val slider: ImmersiveSliderOption? = null,
)

/** The immersive screen, as seen by the player rendered inside it. */
interface Stereo3dImmersiveScreen {
    /** The settings of the screen: its surroundings, the picture format, where to sit, the lights. */
    val optionGroups: List<ImmersiveOptionGroup>

    /** Stops the film and goes back to browsing. */
    fun exit()

    /** The decoded frame size, which the screen needs to give the video its real shape. */
    fun onVideoSizeChanged(widthPx: Int, heightPx: Int)
}

/** The immersive screen, as seen by the app browsing inside it. */
interface Stereo3dCinema {
    /** The settings of the screen, for the app to offer while no film plays. */
    val optionGroups: List<ImmersiveOptionGroup>

    /** Plays a launch on the big screen; [onFinished] runs once the viewer has left the film. */
    fun play(launchId: Long, layout: StereoLayout, onFinished: () -> Unit)

    /** What the viewer is told about a film that never started playing. */
    val sourceNeverStartedMessage: String

    /** What the viewer is told about a film in a format the headset has no decoder for. */
    val sourceNotDecodableMessage: String

    /** How many frames per second the film has, which the display is then set to show evenly. */
    fun onVideoFrameRateMeasured(framesPerSecond: Float)

    /** The film is being decoded without the chip, which a headset does not keep up with. */
    fun onVideoDecodedBySoftware()

    /**
     * Launches an external Android Activity (such as an external video player) from the top-level
     * headset Activity on the default display so it escapes the embedded 2D panel VirtualDisplay
     * and opens in Horizon OS without bringing the 3D cinema room along.
     */
    fun launchExternalActivity(intent: Any): Boolean = false

    /** Signals that the cold-start cinema entrance animation began on the app screen. */
    fun onAppIntroStarted() {}

    /** Signals that the cold-start cinema entrance animation finished revealing the app. */
    fun onAppIntroFinished() {}
}

object Stereo3d {
    /** Non-null while the app runs inside the immersive screen, which then plays every film. */
    var cinema: Stereo3dCinema? by mutableStateOf(null)

    /** Whether the cinema options are open over the app, which its navigation bar asks for. */
    var browsingOptionsOpen: Boolean by mutableStateOf(false)

    /** A passing word to the viewer, shown over the film until it has been read. */
    var playerNotice: String? by mutableStateOf(null)

    /** The transport of the film on the screen, for the controllers of the headset. */
    var playerRemote: PlayerRemote? = null

    /** True while player HUD controls, cinema options, or any modal/panel are visible over the film. */
    var playerControlsVisible: Boolean by mutableStateOf(false)

    /** True while the film is actively advancing frames (playing and not buffering). */
    var isFilmActivelyPlaying: Boolean by mutableStateOf(false)

    /** Live UI scale multiplier inside the headset (`1.0f` = default, `1.15f` = large). */
    var uiScaleFactor: Float by mutableStateOf(1.0f)

    /** Boosts dialogue/center channel (+4.5 dB) for clearer voices in 5.1/7.1 tracks. */
    var dialogueBoostEnabled: Boolean by mutableStateOf(false)

    private var pendingAppUrl: String? = null
    private var appUrlHandler: ((String) -> Unit)? = null

    /**
     * Hands a deep link or OAuth callback URL to the running app panel, or holds onto it until
     * [MainActivity] finishes starting up inside the immersive screen.
     */
    fun deliverAppUrl(url: String) {
        val normalized = url.trim()
        if (normalized.isBlank()) return
        val handler = appUrlHandler
        if (handler != null) {
            handler(normalized)
        } else {
            pendingAppUrl = normalized
        }
    }

    /** Registers [MainActivity]'s URL handler and replays any link that arrived before it was ready. */
    fun bindAppUrlHandler(handler: ((String) -> Unit)?) {
        appUrlHandler = handler
        if (handler != null) {
            val pending = pendingAppUrl
            pendingAppUrl = null
            if (!pending.isNullOrBlank()) handler(pending)
        }
    }
}

/** What a headset controller can do to a film without pointing at anything. */
class PlayerRemote(
    val togglePlayback: () -> Unit,
    val seekBackward: () -> Unit,
    val seekForward: () -> Unit,
    val volumeUp: () -> Unit,
    val volumeDown: () -> Unit,
    val toggleCinemaOptions: () -> Unit,
    val backOrTogglePlayback: () -> Unit = togglePlayback,
)

/**
 * Subtle pointer hover highlight for Meta Horizon OS ray/hand interaction. No-op outside Quest.
 */
@Composable
fun Modifier.questHoverHighlight(
    shape: Shape,
    enabled: Boolean = Stereo3d.cinema != null,
): Modifier {
    if (!enabled) return this
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val focusRing = MaterialTheme.nuvio.colors.focusRing
    val overlayColor = focusRing.copy(alpha = 0.14f)
    val borderColor = focusRing.copy(alpha = 0.7f)
    return this
        .hoverable(interactionSource = interactionSource)
        .then(
            if (isHovered) {
                Modifier
                    .drawWithContent {
                        drawContent()
                        drawOutline(
                            outline = shape.createOutline(size, layoutDirection, this),
                            color = overlayColor,
                        )
                    }
                    .border(1.5.dp, borderColor, shape)
            } else {
                Modifier
            },
        )
}

/**
 * Anti-glare subtitle defaults on Quest (soft white `#F2F4F8` with thicker black outline and
 * drop shadow to prevent lens halation in dark cinema rooms). Standard defaults elsewhere.
 */
internal fun defaultSubtitleStyle(): SubtitleStyleState =
    if (Stereo3d.cinema != null) {
        SubtitleStyleState(
            textColor = Color(0xFFF2F4F8),
            outlineColor = Color.Black,
            outlineEnabled = true,
            outlineWidth = 3,
            appearance = SubtitleAppearance(
                shadowEnabled = true,
                shadowOpacity = 90,
                shadowSize = 3,
            ),
        )
    } else {
        SubtitleStyleState.DEFAULT
    }

/** On Quest, Auto routes standard SDR to ExoPlayer and Dolby Vision / codec fallbacks to Libmpv. */
internal fun defaultAndroidPlaybackEngine(): AndroidPlaybackEngine =
    if (Stereo3d.cinema != null) AndroidPlaybackEngine.Auto else AndroidPlaybackEngine.ExoPlayer

private const val PLAYER_NOTICE_MS = 12_000L

/** The current notice, across the top of the film, for long enough to be read once. */
@Composable
private fun PlayerNotice() {
    val notice = Stereo3d.playerNotice ?: return
    LaunchedEffect(notice) {
        delay(PLAYER_NOTICE_MS)
        Stereo3d.playerNotice = null
    }
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopCenter) {
        Text(
            text = notice,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.nuvio.colors.textPrimary,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.nuvio.colors.surface)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

/**
 * Whether the long playback buffers start switched on. A headset streams over Wi-Fi with memory
 * to spare, and a stall fills the whole view there. The player settings still switch them off.
 */
internal fun longBuffersByDefault(): Boolean = Stereo3d.cinema != null

/**
 * Whether a source that fails to start is replaced by the next best one without asking. In a
 * headset the alternative is a spinner across the whole view, and reaching for the source list
 * means leaving the film. The player settings still switch it off.
 */
internal fun fallsBackToNextSourceByDefault(): Boolean = Stereo3d.cinema != null

// With the first pick that makes the three best sources, which is as far down a ranking as a
// source is still a good one.
private const val HEADSET_FALLBACK_SOURCES = 2

/** How many further sources are tried after the first one fails, unless the settings say otherwise. */
internal fun defaultFallbackSources(): Int =
    if (Stereo3d.cinema != null) HEADSET_FALLBACK_SOURCES else DEFAULT_SOURCE_FALLBACK_MAX_SOURCES

// On top of the time a source is given to start before the next one is tried.
private const val PATIENCE_WITH_A_SILENT_SOURCE_MS = 30_000L

/**
 * A file the player cannot make sense of raises no error: the player just keeps loading it. In a
 * headset that is a view filled with a spinner, so after a while the viewer is told to pick
 * another source. Call once the usual start-up time has run out.
 */
internal suspend fun PlayerScreenRuntime.reportSourceThatNeverStarts() {
    val cinema = Stereo3d.cinema ?: return
    delay(PATIENCE_WITH_A_SILENT_SOURCE_MS)
    if (!initialLoadCompleted && errorMessage == null) errorMessage = cinema.sourceNeverStartedMessage
}

// How the player engine names a film its decoders refused.
private const val DECODER_FAILURE_MARK = "ERROR_CODE_DECOD"

/**
 * A playback error as a headset viewer should read it. A film the decoders refuse is reported in
 * the decoder's own words, which fill the screen and say nothing about what to do next.
 */
internal fun errorForHeadsetViewer(message: String?): String? {
    val cinema = Stereo3d.cinema ?: return message
    return if (message != null && DECODER_FAILURE_MARK in message) cinema.sourceNotDecodableMessage else message
}

/** Non-null only for a player rendered inside the immersive screen. */
val LocalStereo3dImmersiveScreen = staticCompositionLocalOf<Stereo3dImmersiveScreen?> { null }

/** Dispatches platform Back inside [Quest3dPlayerHost]; returns true when a handler consumed it. */
internal val LocalStereo3dBackDispatcher = staticCompositionLocalOf<(() -> Boolean)?> { null }

private val LocalOpenCinemaOptions = staticCompositionLocalOf<(() -> Unit)?> { null }

private const val CINEMA_LABEL = "Cinema"

/**
 * Hands a launch to the immersive screen instead of playing it here, and leaves the player
 * route once that film is over. False where the launch should play in place: outside the
 * immersive screen, and in the player the immersive screen itself hosts.
 */
@Composable
internal fun playedInCinema(launchId: Long, launch: PlayerLaunch, onFinished: () -> Unit): Boolean {
    val cinema = Stereo3d.cinema
    if (cinema == null || LocalStereo3dImmersiveScreen.current != null) return false
    val currentOnFinished by rememberUpdatedState(onFinished)
    LaunchedEffect(launchId) {
        // A release that does not state a 3D layout is most likely a flat film.
        val layout = detectStereoLayout(launch.releaseNames()) ?: StereoLayout.Mono
        cinema.play(launchId, layout) { currentOnFinished() }
    }
    Box(Modifier.fillMaxSize().background(Color.Black))
    return true
}

/** Every name the release is known by; the 3D layout is usually stated in one of them. */
private fun PlayerLaunch.releaseNames(): List<String> =
    listOfNotNull(sourceFilename, torrentFilename, streamTitle, streamSubtitle, sourceUrl)

/** Provides the cinema options to the player controls, inside the immersive screen only. */
@Composable
internal fun PlayerScreenRuntime.WithStereo3d(content: @Composable () -> Unit) {
    val immersiveScreen = LocalStereo3dImmersiveScreen.current
    if (immersiveScreen == null) {
        content()
        return
    }
    ReportVideoSize(immersiveScreen)
    var optionsVisible by remember { mutableStateOf(false) }
    val dispatchBack = LocalStereo3dBackDispatcher.current
    val controlsShowing = controlsVisible || optionsVisible || isAnyOverlayVisible
    val activelyPlaying = playbackSnapshot.isPlaying && !playbackSnapshot.isLoading
    LaunchedEffect(controlsShowing) {
        Stereo3d.playerControlsVisible = controlsShowing
    }
    LaunchedEffect(activelyPlaying) {
        Stereo3d.isFilmActivelyPlaying = activelyPlaying
    }
    DisposableEffect(this, dispatchBack) {
        val remote = PlayerRemote(
            togglePlayback = { togglePlayback() },
            seekBackward = { seekBy(-skipStepMs(PlayerSeekDirection.Backward)) },
            seekForward = { seekBy(skipStepMs(PlayerSeekDirection.Forward)) },
            volumeUp = { changeVolumeBy(PlayerKeyVolumeStep) },
            volumeDown = { changeVolumeBy(-PlayerKeyVolumeStep) },
            toggleCinemaOptions = { optionsVisible = !optionsVisible },
            backOrTogglePlayback = {
                when {
                    optionsVisible -> optionsVisible = false
                    dispatchBack?.invoke() == true -> Unit
                    isAnyOverlayVisible -> dismissAllOverlays()
                    else -> togglePlayback()
                }
            },
        )
        Stereo3d.playerRemote = remote
        onDispose {
            if (Stereo3d.playerRemote === remote) Stereo3d.playerRemote = null
            Stereo3d.playerControlsVisible = false
            Stereo3d.isFilmActivelyPlaying = false
        }
    }
    val openOptions = remember { { optionsVisible = true } }
    CompositionLocalProvider(LocalOpenCinemaOptions provides openOptions) {
        Box(Modifier.fillMaxSize()) {
            content()
            // Stays open after a choice: the room changes around the viewer, who may want another.
            OptionChooser(
                visible = optionsVisible,
                groups = immersiveScreen.optionGroups,
                onDismiss = { optionsVisible = false },
            )
            PlayerNotice()
        }
    }
}

// Dark enough to read the app over a lit room, light enough for the room to show through.
private val CINEMA_BACKDROP = Color.Black.copy(alpha = 0.45f)

/**
 * The backdrop of the app while it is browsed inside the immersive screen: a veil instead of
 * the opaque app background, so the surroundings show through its panel. Null everywhere else.
 */
@Composable
internal fun cinemaBackdrop(): Color? =
    if (Stereo3d.cinema != null && LocalStereo3dImmersiveScreen.current == null) CINEMA_BACKDROP else null

/** The player backdrop: see-through over the video panel, opaque everywhere else. */
@Composable
internal fun Modifier.playerBackdrop(): Modifier =
    background(if (LocalStereo3dImmersiveScreen.current != null) Color.Transparent else Color.Black)

/** The cinema control for the action bar; empty outside the immersive screen. */
@Composable
internal fun stereo3dControlActions(): List<PlayerControlAction> {
    val openOptions = LocalOpenCinemaOptions.current ?: return emptyList()
    return listOf(PlayerControlAction(CINEMA_LABEL, openOptions, icon = Icons.Rounded.EventSeat))
}

/**
 * Guesses the layout from release names such as `Movie.2010.3D.HSBS.1080p`, or null when they
 * do not say. Bare `OU` and `TAB` only count next to a `3D` tag: both are ordinary words too.
 */
internal fun detectStereoLayout(names: List<String>): StereoLayout? {
    val text = names.joinToString(" ").lowercase()
    val isTagged3d = THREE_D_TAG.containsMatchIn(text)
    return when {
        EXPLICIT_OVER_UNDER_TAG.containsMatchIn(text) -> StereoLayout.OverUnder
        SIDE_BY_SIDE_TAG.containsMatchIn(text) -> StereoLayout.SideBySide
        isTagged3d && BARE_OVER_UNDER_TAG.containsMatchIn(text) -> StereoLayout.OverUnder
        else -> null
    }
}

private const val TAG_START = "(^|[^a-z0-9])"
private const val TAG_END = "([^a-z0-9]|$)"
private val THREE_D_TAG = Regex("${TAG_START}3d$TAG_END")
private val SIDE_BY_SIDE_TAG = Regex("$TAG_START(h|half|f|full)?[-. ]?sbs$TAG_END")
private val EXPLICIT_OVER_UNDER_TAG =
    Regex("$TAG_START((h|half|f|full)[-. ]?(ou|tab)|over[-. ]?under|top[-. ]?(and[-. ]?)?bottom)$TAG_END")
private val BARE_OVER_UNDER_TAG = Regex("$TAG_START(ou|tab)$TAG_END")

@Composable
private fun PlayerScreenRuntime.ReportVideoSize(immersiveScreen: Stereo3dImmersiveScreen) {
    // The snapshot changes four times per second; only the size is of interest here.
    val videoSize by remember(this) {
        derivedStateOf { IntSize(playbackSnapshot.videoWidth, playbackSnapshot.videoHeight) }
    }
    LaunchedEffect(videoSize) {
        if (videoSize.width > 0 && videoSize.height > 0) {
            immersiveScreen.onVideoSizeChanged(videoSize.width, videoSize.height)
        }
    }

}

/** A side panel with the cinema options, for the player. */
@Composable
private fun OptionChooser(visible: Boolean, groups: List<ImmersiveOptionGroup>, onDismiss: () -> Unit) {
    PlayerSidePanel(visible = visible, onDismiss = onDismiss) {
        CinemaOptionsList(groups, Modifier.fillMaxSize())
    }
}

/** The entry in the navigation bar of the app that opens the cinema options. Null outside the immersive screen. */
@Composable
internal fun cinemaNavigationItem(): FloatingNavigationItem? {
    if (Stereo3d.cinema == null) return null
    return FloatingNavigationItem(
        label = CINEMA_LABEL,
        selected = Stereo3d.browsingOptionsOpen,
        onClick = { Stereo3d.browsingOptionsOpen = true },
        icon = Icons.Rounded.EventSeat,
    )
}

/** The cinema options over the app, in the same side panel the player opens them in. */
@Composable
internal fun CinemaOptionsOverApp() {
    val cinema = Stereo3d.cinema ?: return
    OptionChooser(
        visible = Stereo3d.browsingOptionsOpen,
        groups = cinema.optionGroups,
        onDismiss = { Stereo3d.browsingOptionsOpen = false },
    )
}

private val DIALOG_SCRIM = Color.Black.copy(alpha = 0.6f)

/**
 * A dialog, drawn in place over the player inside the immersive screen. The player is drawn on a
 * panel there, and a panel has no window a dialog could open over: asking for one ends the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DialogOrInPlace(
    onDismissRequest: () -> Unit,
    properties: DialogProperties,
    content: @Composable () -> Unit,
) {
    if (LocalStereo3dImmersiveScreen.current == null) {
        BasicAlertDialog(onDismissRequest = onDismissRequest, properties = properties, content = content)
        return
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DIALOG_SCRIM)
            .pointerInput(onDismissRequest) { detectTapGestures { onDismissRequest() } },
        contentAlignment = Alignment.Center,
    ) {
        // Taps on the dialog itself stop here, so only a tap around it dismisses.
        Box(Modifier.widthIn(max = MaterialTheme.nuvio.components.dialogMaxWidth).pointerInput(Unit) { detectTapGestures { } }) {
            content()
        }
    }
}

/** One list of choices per group, each marking its current choice. */
@Composable
private fun CinemaOptionsList(groups: List<ImmersiveOptionGroup>, modifier: Modifier) {
    Column(
        modifier = modifier
            // The groups do not fit the height of a panel.
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PlayerPanelHeader(title = CINEMA_LABEL)
        groups.filter { it.isShown() }.forEach { group -> OptionGroupRows(group) }
    }
}

@Composable
private fun OptionGroupRows(group: ImmersiveOptionGroup) {
    Spacer(Modifier.height(8.dp))
    if (group.title.isNotBlank()) {
        Text(
            text = group.title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.nuvio.colors.textMuted,
        )
    }
    if (group.hint.isNotBlank()) {
        Text(
            text = group.hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.nuvio.colors.textMuted,
        )
    }
    if (group.labels.isNotEmpty()) {
        val selectedIndex = group.selectedIndex()
        group.labels.forEachIndexed { index, label ->
            OptionRow(
                label = label,
                isHighlighted = index == selectedIndex,
                isEnabled = group.isEnabled(index),
                onClick = { group.onSelected(index) },
            )
        }
    }
    group.slider?.let { SliderRow(it) }
}

@Composable
private fun SliderRow(slider: ImmersiveSliderOption) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(12.dp)
    val currentValue = slider.value().coerceIn(slider.valueRange.start, slider.valueRange.endInclusive)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.colors.surfaceCard)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = slider.formatValue(currentValue),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SliderStepButton("−") {
                    slider.onValueChange((currentValue - slider.step).coerceIn(slider.valueRange.start, slider.valueRange.endInclusive))
                }
                SliderStepButton("+") {
                    slider.onValueChange((currentValue + slider.step).coerceIn(slider.valueRange.start, slider.valueRange.endInclusive))
                }
            }
        }
        Slider(
            value = currentValue,
            onValueChange = { slider.onValueChange(it.coerceIn(slider.valueRange.start, slider.valueRange.endInclusive)) },
            valueRange = slider.valueRange,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun PlayerScreenRuntime.dismissAllOverlays() {
    showAudioModal = false
    showSubtitleModal = false
    showVideoSettingsModal = false
    showToolbarCustomizer = false
    showStreamInfoModal = false
    showStreamInfo = false
    showUserRatingSheet = false
    showSourcesPanel = false
    showQualityPanel = false
    showSpeedPanel = false
    showEpisodesPanel = false
    showChaptersPanel = false
    showDiscTitlesPanel = false
    showLiveChannelsPanel = false
    showSubmitIntroModal = false
    showParentalGuide = false
    if (episodeStreamsPanelState.showStreams) {
        episodeStreamsPanelState = episodeStreamsPanelState.copy(showStreams = false)
    }
}

@Composable
private fun SliderStepButton(symbol: String, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(shape)
            .background(tokens.colors.surface)
            .border(1.dp, tokens.colors.focusRing.copy(alpha = 0.4f), shape)
            .questHoverHighlight(shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol,
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.textPrimary,
        )
    }
}

// Faint enough to read as out of reach, strong enough to still be read.
private const val DISABLED_OPTION_ALPHA = 0.35f

@Composable
private fun OptionRow(label: String, isHighlighted: Boolean, isEnabled: Boolean, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 48.dp)
            .alpha(if (isEnabled) 1f else DISABLED_OPTION_ALPHA)
            .clip(shape)
            .background(tokens.colors.surfaceCard)
            .then(if (isHighlighted) Modifier.border(2.dp, tokens.colors.focusRing, shape) else Modifier)
            .questHoverHighlight(shape, enabled = isEnabled && Stereo3d.cinema != null)
            .clickable(enabled = isEnabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = if (isHighlighted) MaterialTheme.colorScheme.primary else tokens.colors.textPrimary,
        )
    }
}
