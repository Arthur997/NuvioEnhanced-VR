package com.nuvio.app.quest3d

import android.app.ActivityOptions
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import com.meta.spatial.compose.ComposeFeature
import com.meta.spatial.compose.composePanel
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Query
import com.meta.spatial.core.SpatialFeature
import com.meta.spatial.core.SystemBase
import com.meta.spatial.core.Vector2
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.isdk.IsdkCurvedPanel
import com.meta.spatial.isdk.IsdkGrabMovementType
import com.meta.spatial.isdk.IsdkGrabbable
import com.meta.spatial.isdk.IsdkPanelResize
import com.meta.spatial.isdk.IsdkSystem
import com.meta.spatial.isdk.ResizeMode
import com.meta.spatial.runtime.AddressMode
import com.meta.spatial.runtime.ButtonBits
import com.meta.spatial.runtime.LayerConfig
import com.meta.spatial.runtime.LayerFilters
import com.meta.spatial.runtime.PanelSceneObject
import com.meta.spatial.runtime.PanelShapeType
import com.meta.spatial.runtime.ReferenceSpace
import com.meta.spatial.runtime.SamplerConfig
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.runtime.SceneTexture
import com.meta.spatial.runtime.StereoMode
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.Controller
import com.meta.spatial.toolkit.Grabbable
import com.meta.spatial.toolkit.GrabbableType
import com.meta.spatial.toolkit.MediaPanelRenderOptions
import com.meta.spatial.toolkit.MediaPanelSettings
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.Panel
import com.meta.spatial.toolkit.PanelRegistration
import com.meta.spatial.toolkit.PanelRenderMode
import com.meta.spatial.toolkit.PixelDisplayOptions
import com.meta.spatial.toolkit.QuadShapeOptions
import com.meta.spatial.toolkit.ReadableMediaPanelRenderOptions
import com.meta.spatial.toolkit.ReadableMediaPanelSettings
import com.meta.spatial.toolkit.ReadableVideoSurfacePanelRegistration
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.SceneObjectSystem
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.VideoSurfacePanelRegistration
import com.meta.spatial.toolkit.Visible
import com.meta.spatial.vr.InputSystem
import com.meta.spatial.vr.LocomotionSystem
import com.meta.spatial.vr.VRFeature
import com.nuvio.android.R
import com.nuvio.app.MainActivity
import com.nuvio.app.features.player.ImmersiveOptionGroup
import com.nuvio.app.features.player.ImmersiveSliderOption
import com.nuvio.app.features.player.Stereo3d
import com.nuvio.app.features.player.Stereo3dCinema
import com.nuvio.app.features.player.Stereo3dImmersiveScreen
import com.nuvio.app.features.player.StereoLayout
import com.nuvio.app.features.player.quest3d.Quest3dPlayerHost
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private const val TAG = "Quest3d"

// Renders behind every UI panel layer.
private const val VIDEO_LAYER_Z_INDEX = -1

// The pointer reaches 5 m by default, short of a screen that is up to 15 m from the back row.
private const val POINTER_REACH_METERS = 40f
private const val POINTER_HIDDEN_REACH_METERS = 0.05f
private const val POINTER_IDLE_HIDE_MS = 3_000L
private const val POINTER_MOVE_THRESHOLD_METERS = 0.005f
// cos(0.5 deg) ~= 0.999962 -> detects ~1 degree of controller rotation.
private const val POINTER_ROTATION_DOT_THRESHOLD = 0.99996f

// Curved cylinder screen ratio (radius = width * 1.45) and concentric overlay offset (3 cm closer).
private const val CURVED_SCREEN_RADIUS_FACTOR = 1.45f
private const val CURVED_OVERLAY_RADIUS_DELTA_METERS = 0.03f

// Smooth cinema house-light fade durations when film plays vs pauses.
private const val HOUSE_LIGHT_FADE_DOWN_SECONDS = 1.2f
private const val HOUSE_LIGHT_FADE_UP_SECONDS = 0.6f

// Cold-start cinema entrance lighting: dark room (0%) smoothly rising to 80% in 1.0s (cubic ease-in-out).
private const val INTRO_LIGHT_TARGET_PERCENT = 0.80f
private const val INTRO_LIGHT_RISE_SECONDS = 1.0f
private const val INTRO_LIGHT_FALLBACK_START_SECONDS = 1.5f
private const val INTRO_LIGHT_HOLD_TIMEOUT_SECONDS = 5.5f

private enum class IntroLightPhase {
    WaitingForIntro,
    Rising,
    HoldingAtTarget,
    Idle,
}

/**
 * How the video screen is built. The room light needs a screen whose picture can be read back,
 * and each way of getting one has its own cost; the direct screen cannot be read at all.
 */
internal enum class VideoScreen(val isReadable: Boolean, val mipLevels: Int) {
    /** The frames go straight to the compositor: the sharpest and cheapest, with no room light. */
    Direct(isReadable = false, mipLevels = 1),

    /** Read back from a small mip level of the picture, on a compositor layer. */
    ReadableLayer(isReadable = true, mipLevels = 8),

    /** As [ReadableLayer] without the mip levels: reads are single pixels. */
    ReadableLayerWithoutMips(isReadable = true, mipLevels = 1),

    /** Read back from a small mip level, drawn in the scene instead of on a layer. */
    ReadableMesh(isReadable = true, mipLevels = 8),
    ;

    /** The smallest mip level that still covers a patch of the picture. */
    val sampleMipLevel: Int get() = (mipLevels - 2).coerceAtLeast(0)
}

// The layout the app and the player UI are drawn at, before being stretched over their panel.
// Fewer than the panel has pixels for, on purpose: a pointer held at arm's length is far less
// steady than a finger, and what it aims at is metres away. Everything comes out a tenth larger,
// which is as far as it goes before the app falls back to the layouts it has for narrow screens.
private const val PANEL_LAYOUT_WIDTH_DP = 1152f
private const val PANEL_LAYOUT_HEIGHT_DP = 648f

// A hidden panel is also moved out of the way, so the pointer cannot land on it.
private val PARKED_POSITION = Vector3(0f, -100f, 0f)

// A player that has just been told to stop may still push a frame; its panel outlives it by this.
private const val VIDEO_PANEL_RELEASE_DELAY_MS = 1_000L

// A corner dragged by less than this has not been dragged.
private const val SMALLEST_RESIZE_METERS = 0.005f

private const val PREVIEW_FRAME_RATE_DELAY_MS = 6_000L

// 16:9, until the film reports its real shape.
private const val DEFAULT_PICTURE_ASPECT = 16f / 9f

/** The film on the screen. */
private class Playback(val launchId: Long, val layout: StereoLayout)

/** The layouts that pack a picture for each eye, which are the ones whose eyes can be the wrong way round. */
private val LAYOUTS_WITH_TWO_PICTURES = listOf(StereoLayout.SideBySide, StereoLayout.OverUnder)

// A film that has just started shows logos and black; the look for 3D packing waits them out.
private const val LAYOUT_PROBE_DELAY_MS = 8_000L

/**
 * The immersive screen the whole app lives in on a headset. The app itself runs on a panel; a
 * film it starts is shown on a video panel in its place, with the regular player UI on a
 * transparent panel in front of it. All of them hang on the screen wall of the room chosen, or
 * float in the viewer's real room when passthrough is.
 *
 * The video needs a panel of its own because an app window shows the same image to both eyes,
 * while a stereo panel can show each eye its own half of a 3D frame.
 */
class Quest3dActivity : AppSystemActivity(), Stereo3dImmersiveScreen, Stereo3dCinema {
    private val preferences by lazy { CinemaPreferences(this) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var playback by mutableStateOf<Playback?>(null)
    private var onPlaybackFinished: (() -> Unit)? = null
    private var videoSurface by mutableStateOf<Surface?>(null)
    private var videoSurfaceSize by mutableStateOf<IntSize?>(null)
    private var pictureAspect = DEFAULT_PICTURE_ASPECT

    private var selectedSurroundings by mutableStateOf(Surroundings.Cinema)
    private var selectedSeat by mutableStateOf(CinemaSeat.Middle)
    private var houseLightPercent by mutableStateOf(DEFAULT_HOUSE_LIGHT_PERCENT)
    private var displayedHouseLightPercent = DEFAULT_HOUSE_LIGHT_PERCENT
    private var introLightPhase = IntroLightPhase.Idle
    private var introLightWaitElapsed = 0f
    private var introLightRiseElapsed = 0f
    private var introLightHoldElapsed = 0f
    private var autoDimHouseLightsOnPlay by mutableStateOf(true)
    private var houseLightManualOverrideDuringPlayback = false
    private var floatingWidthMeters by mutableStateOf(FloatingScreenSize.Large.widthMeters)
    private var areEyesSwapped by mutableStateOf(false)
    private var subtitleDepth by mutableStateOf(SubtitleDepth.OnScreen)
    private var screenCurved by mutableStateOf(false)
    private var passthroughDimPercent by mutableStateOf(0f)
    private var uiScaleLarge by mutableStateOf(false)
    private var dialogueBoostEnabled by mutableStateOf(false)
    private var seatHeightOffsetMeters by mutableStateOf(0f)

    private var videoPanelHasSwappedEyes = false
    private var videoPanelIsReadable = false

    /** The video panel whose eyes have been swapped, so each one is only swapped once. */
    private var panelWithSwappedEyes: Entity? = null

    /** Set while a film that plays as flat is being checked for 3D packing. */
    private var layoutProbe: StereoLayoutProbe? = null
    private var selectedFloatingDistance by mutableStateOf(FloatingScreenDistance.Middle)
    private var screenGlowEnabled by mutableStateOf(true)
    private var screenGlowIntensity by mutableStateOf(DEFAULT_SCREEN_GLOW_INTENSITY)

    private var previewPlayer: MediaPlayer? = null

    /** Set when the screen was opened to look at the empty room, without the app. */
    private var roomPreview by mutableStateOf<RoomPreview?>(null)

    private var videoPanelEntity: Entity? = null
    private var videoPanelLayout = StereoLayout.SideBySide
    private var overlayPanelEntity: Entity? = null
    private var appPanelEntity: Entity? = null
    private var screenFrame: ScreenFrame? = null
    private var floatingWindowChrome: FloatingWindowChrome? = null
    private var passthroughDimmer: PassthroughDimmer? = null
    private var roomEntity: Entity? = null

    /** The room whose model is loaded. Only one is at a time: each is some megabytes of textures. */
    private var shownRoom: Room? = null
    private var lighting: CinemaLighting? = null

    /**
     * Where the floating screen hangs in the viewer's real room. Null until it has been put in
     * front of the viewer, and again whenever it must go back there.
     */
    private var floatingAnchor: Pose? = null

    /** Optional free-placed anchor in Void (e.g. Bed Mode looking up at the ceiling). */
    private var voidAnchor: Pose? = null
    private var pendingVoidAnchorAhead = false

    private var viewerSeating: ViewerSeating? = null

    /** The seat the viewer was last put in. Null when the viewer must be put in a seat again. */
    private var seatedIn: Triple<Room, CinemaSeat, Float>? = null
    private var panelsAreGrabbable: Boolean? = null
    private val roomScreenLighting = RoomScreenLighting()
    private var videoTextureFailureLogged = false

    private val controllerQuery = Query.where { has(Controller.id) }
    private val lastControllerPoses = HashMap<Long, Pose>()
    private var lastControllerActivityMs = 0L
    private var pointersHidden = false
    private var lastFrameTimeNs = 0L
    private var lastControlsVisibleForDepth = false
    private var ignoreFloatingReadbackFrames = 0
    private val appliedPanelShapes = HashMap<Long, Pair<Boolean, Float>>()

    /**
     * Every setting of the screen. Each is shown only where it changes something: those of the
     * film while one plays, those of the window in the real room, the others in a room of the app.
     */
    override val optionGroups: List<ImmersiveOptionGroup> by lazy {
        val isWatching = { playback != null }
        val isInRoom = { !isInRealRoom() }
        val isInFurnishedRoom = { !isInRealRoom() && selectedSurroundings.room.modelUri != null }
        val hasLightFromTheScreen = { !isInRealRoom() && selectedSurroundings.room.hasLightFromItsScreen }
        val canPlaceAhead = { isInRealRoom() || selectedSurroundings == Surroundings.Void }
        val isFreePlacementActive = { isInRealRoom() || (selectedSurroundings == Surroundings.Void && voidAnchor != null) }
        listOf(
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_surroundings_title),
                hint = getString(R.string.quest3d_surroundings_hint),
                labels = Surroundings.entries.map { getString(it.labelRes) },
                selectedIndex = { selectedSurroundings.ordinal },
                onSelected = { index -> selectSurroundings(Surroundings.entries[index]) },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_format_title),
                hint = getString(R.string.quest3d_format_hint),
                labels = StereoLayout.entries.map { it.label },
                selectedIndex = { (playback?.layout ?: StereoLayout.Mono).ordinal },
                onSelected = { index -> selectLayout(StereoLayout.entries[index]) },
                isShown = isWatching,
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_eyes_title),
                hint = getString(R.string.quest3d_eyes_hint),
                labels = listOf(getString(R.string.quest3d_eyes_as_packed), getString(R.string.quest3d_eyes_swapped)),
                selectedIndex = { if (areEyesSwapped) 1 else 0 },
                onSelected = { index -> selectEyes(areSwapped = index == 1) },
                isShown = { playback?.layout in LAYOUTS_WITH_TWO_PICTURES },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_screen_shape_title),
                hint = getString(R.string.quest3d_screen_shape_hint),
                labels = listOf(
                    getString(R.string.quest3d_screen_shape_flat),
                    getString(R.string.quest3d_screen_shape_curved),
                ),
                selectedIndex = { if (screenCurved) 1 else 0 },
                onSelected = { index -> selectScreenCurved(curved = index == 1) },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_subtitle_depth_title),
                hint = getString(R.string.quest3d_subtitle_depth_hint),
                labels = SubtitleDepth.entries.map { getString(it.labelRes) },
                selectedIndex = { subtitleDepth.ordinal },
                onSelected = { index -> selectSubtitleDepth(SubtitleDepth.entries[index]) },
                isShown = { isWatching() && isInRoom() },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_seat_title),
                hint = getString(R.string.quest3d_seat_hint),
                labels = CinemaSeat.entries.map { getString(it.labelRes) },
                selectedIndex = { seat().ordinal },
                onSelected = { index -> selectSeat(CinemaSeat.entries[index]) },
                isShown = isInRoom,
                // A room with one place to sit shows the others, out of reach.
                isEnabled = { index -> selectedSurroundings.room.has(CinemaSeat.entries[index]) },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_seat_height_title),
                hint = getString(R.string.quest3d_seat_height_hint),
                isShown = isInRoom,
                slider = ImmersiveSliderOption(
                    value = { seatHeightOffsetMeters },
                    onValueChange = ::selectSeatHeightOffset,
                    valueRange = MIN_SEAT_HEIGHT_OFFSET_METERS..MAX_SEAT_HEIGHT_OFFSET_METERS,
                    step = 0.05f,
                    formatValue = { meters ->
                        val cm = (meters * 100f).roundToInt()
                        when {
                            cm > 0 -> "+$cm cm"
                            cm < 0 -> "$cm cm"
                            else -> "0 cm"
                        }
                    },
                ),
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_house_light_title),
                hint = getString(R.string.quest3d_house_light_hint),
                isShown = isInFurnishedRoom,
                slider = ImmersiveSliderOption(
                    value = { houseLightPercent },
                    onValueChange = ::selectHouseLightPercent,
                    valueRange = 0f..1f,
                    step = 0.05f,
                    formatValue = { percent ->
                        val pct = (percent * 100f).roundToInt()
                        if (pct <= 0) getString(R.string.quest3d_house_light_off) else "$pct%"
                    },
                ),
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_auto_dim_lights_title),
                hint = getString(R.string.quest3d_auto_dim_lights_hint),
                labels = listOf(getString(R.string.quest3d_screen_glow_on), getString(R.string.quest3d_screen_glow_off)),
                selectedIndex = { if (autoDimHouseLightsOnPlay) 0 else 1 },
                onSelected = { index -> selectAutoDimHouseLights(enabled = index == 0) },
                isShown = isInFurnishedRoom,
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_screen_glow_title),
                hint = getString(R.string.quest3d_screen_glow_hint),
                labels = listOf(getString(R.string.quest3d_screen_glow_on), getString(R.string.quest3d_screen_glow_off)),
                selectedIndex = { if (screenGlowEnabled) 0 else 1 },
                onSelected = { index -> selectScreenGlow(enabled = index == 0) },
                isShown = hasLightFromTheScreen,
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_screen_glow_intensity_title),
                hint = getString(R.string.quest3d_screen_glow_intensity_hint),
                isShown = { hasLightFromTheScreen() && screenGlowEnabled },
                slider = ImmersiveSliderOption(
                    value = { screenGlowIntensity },
                    onValueChange = ::selectScreenGlowIntensity,
                    valueRange = MIN_SCREEN_GLOW_INTENSITY..MAX_SCREEN_GLOW_INTENSITY,
                    step = 0.10f,
                    formatValue = { gain -> "${(gain * 100f).roundToInt()}%" },
                ),
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_passthrough_dim_title),
                hint = getString(R.string.quest3d_passthrough_dim_hint),
                isShown = ::isInRealRoom,
                slider = ImmersiveSliderOption(
                    value = { passthroughDimPercent },
                    onValueChange = ::selectPassthroughDimPercent,
                    valueRange = 0f..MAX_PASSTHROUGH_DIM_PERCENT,
                    step = 0.05f,
                    formatValue = { dim ->
                        val pct = (dim * 100f).roundToInt()
                        if (pct <= 0) getString(R.string.quest3d_passthrough_dim_off) else "$pct%"
                    },
                ),
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_floating_size_title),
                labels = FloatingScreenSize.entries.map { getString(it.labelRes) },
                // None is marked once a corner has been dragged to a size of the viewer's own.
                selectedIndex = { FloatingScreenSize.entries.indexOfFirst { it.widthMeters == floatingWidthMeters } },
                onSelected = { index -> selectFloatingSize(FloatingScreenSize.entries[index]) },
                isShown = isFreePlacementActive,
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_floating_distance_title),
                labels = FloatingScreenDistance.entries.map { getString(it.labelRes) },
                selectedIndex = { selectedFloatingDistance.ordinal },
                onSelected = { index -> selectFloatingDistance(FloatingScreenDistance.entries[index]) },
                isShown = isFreePlacementActive,
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_floating_position_title),
                labels = listOf(getString(R.string.quest3d_floating_position_ahead)),
                // An action, not a choice: nothing stays marked.
                selectedIndex = { NO_SELECTION },
                onSelected = { bringFloatingScreenAhead() },
                isShown = canPlaceAhead,
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_ui_scale_title),
                hint = getString(R.string.quest3d_ui_scale_hint),
                labels = listOf(
                    getString(R.string.quest3d_ui_scale_default),
                    getString(R.string.quest3d_ui_scale_large),
                ),
                selectedIndex = { if (uiScaleLarge) 1 else 0 },
                onSelected = { index -> selectUiScaleLarge(large = index == 1) },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_dialogue_boost_title),
                hint = getString(R.string.quest3d_dialogue_boost_hint),
                labels = listOf(
                    getString(R.string.quest3d_dialogue_boost_normal),
                    getString(R.string.quest3d_dialogue_boost_boosted),
                ),
                selectedIndex = { if (dialogueBoostEnabled) 1 else 0 },
                onSelected = { index -> selectDialogueBoost(enabled = index == 1) },
            ),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Read before super: panels are registered during onCreate and depend on these.
        roomPreview = intent.roomPreview()
        selectedSurroundings = roomPreview?.surroundings ?: preferences.surroundings
        selectedSeat = roomPreview?.seat ?: preferences.seat
        houseLightPercent = roomPreview?.houseLight?.sliderPercent ?: preferences.houseLightPercent
        if (roomPreview == null) {
            displayedHouseLightPercent = 0f
            introLightPhase = IntroLightPhase.WaitingForIntro
            introLightWaitElapsed = 0f
            introLightRiseElapsed = 0f
            introLightHoldElapsed = 0f
        } else {
            displayedHouseLightPercent = houseLightPercent
            introLightPhase = IntroLightPhase.Idle
        }
        autoDimHouseLightsOnPlay = preferences.autoDimHouseLightsOnPlay
        floatingWidthMeters = (roomPreview?.floatingScreenSize?.widthMeters ?: preferences.floatingScreenWidthMeters)
            .coerceIn(SMALLEST_FLOATING_SCREEN_WIDTH_METERS, LARGEST_FLOATING_SCREEN_WIDTH_METERS)
        selectedFloatingDistance = roomPreview?.floatingScreenDistance ?: preferences.floatingScreenDistance
        screenGlowEnabled = if (roomPreview?.videoScreen?.isReadable == true) true else preferences.screenGlowEnabled
        screenGlowIntensity = preferences.screenGlowIntensity
        subtitleDepth = roomPreview?.subtitleDepth ?: preferences.subtitleDepth
        screenCurved = preferences.screenCurved
        passthroughDimPercent = preferences.passthroughDimPercent
        uiScaleLarge = preferences.uiScaleLarge
        dialogueBoostEnabled = preferences.dialogueBoostEnabled
        seatHeightOffsetMeters = preferences.seatHeightOffsetMeters
        areEyesSwapped = roomPreview?.areEyesSwapped ?: false
        // Sync shared VR preferences before the app panel starts MainActivity.
        Stereo3d.uiScaleFactor = if (uiScaleLarge) UI_SCALE_LARGE else UI_SCALE_DEFAULT
        Stereo3d.dialogueBoostEnabled = dialogueBoostEnabled
        // Before the app panel starts the app, which looks this up to know where it is running.
        Stereo3d.cinema = this
        forwardIncomingAppLink(intent)
        super.onCreate(savedInstanceState)
    }

    // singleTask: starting the screen again while it is alive lands here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.roomPreview()?.let(::showPreview)
        forwardIncomingAppLink(intent)
    }

    private fun forwardIncomingAppLink(intent: Intent?) {
        val link = (intent?.dataString ?: intent?.getStringExtra(com.nuvio.app.LinkActivity.EXTRA_LINK))
            ?.trim()
            .orEmpty()
        if (link.isNotBlank()) {
            Stereo3d.deliverAppUrl(link)
        }
    }

    override fun registerFeatures(): List<SpatialFeature> = listOf(VRFeature(this), ComposeFeature())

    override fun registerPanels(): List<PanelRegistration> =
        StereoLayout.entries.map(::directVideoPanelRegistration) +
            StereoLayout.entries.map(::readableVideoPanelRegistration) +
            LAYOUTS_WITH_TWO_PICTURES.map(::swappedEyesPanelRegistration) +
            listOf(
                overlayPanelRegistration(),
                appPanelRegistration(),
            )

    override fun onSceneReady() {
        super.onSceneReady()
        scene.setReferenceSpace(ReferenceSpace.LOCAL_FLOOR)
        viewerSeating = ViewerSeating(scene)
        lastControllerActivityMs = SystemClock.elapsedRealtime()
        lastFrameTimeNs = SystemClock.elapsedRealtimeNanos()
        extendPointerReach()
        // A cinema seat does not move, and a thumbstick that walks the viewer away from it is a
        // way to get lost. The thumbsticks work the film instead.
        systemManager.tryFindSystem(LocomotionSystem::class)?.enableLocomotion(false)

        overlayPanelEntity = createPanelEntity(R.id.quest3d_overlay_panel)
        // The empty room is looked at without the app in the way.
        if (roomPreview == null) {
            appPanelEntity = createPanelEntity(R.id.quest3d_app_panel)
            floatingWindowChrome = FloatingWindowChrome()
        }
        passthroughDimmer = PassthroughDimmer(::sceneObjectOf)

        lighting = CinemaLighting(scene).also { it.houseLightPercent = displayedHouseLightPercent }
        screenFrame = ScreenFrame()
        registerLayoutProbeSystem()
        systemManager.registerSystem(EveryFrameSystem(::everyFrame))
        // The empty room gets a test card on its screen, so the glow has something to follow.
        roomPreview?.let { preview ->
            showVideoPanel(preview.layout)
            if (preview.layout == StereoLayout.Mono) startLayoutProbe(delayMs = 0L)
        }
        arrangeScene()
        // As a film does: its rate is only known some seconds into it.
        roomPreview?.framesPerSecond?.let { rate -> mainHandler.postDelayed({ onVideoFrameRateMeasured(rate) }, PREVIEW_FRAME_RATE_DELAY_MS) }
    }

    override val sourceNeverStartedMessage: String
        get() = getString(R.string.quest3d_source_never_started)

    override val sourceNotDecodableMessage: String
        get() = getString(R.string.quest3d_source_not_decodable)

    override fun onPause() {
        // A size dragged by hand is only worth keeping once the viewer is done with it.
        preferences.floatingScreenWidthMeters = floatingWidthMeters
        super.onPause()
    }

    override fun onDestroy() {
        if (Stereo3d.cinema === this) Stereo3d.cinema = null
        mainHandler.removeCallbacksAndMessages(null)
        previewPlayer?.release()
        videoSurface = null
        videoSurfaceSize = null
        super.onDestroy()
    }

    override fun play(launchId: Long, layout: StereoLayout, onFinished: () -> Unit) {
        Log.i(TAG, "Playing launch $launchId as $layout")
        onPlaybackFinished = onFinished
        playback = Playback(launchId, layout)
        houseLightManualOverrideDuringPlayback = false
        // The options were opened over the app, which now makes way for the film.
        Stereo3d.browsingOptionsOpen = false
        pictureAspect = DEFAULT_PICTURE_ASPECT
        // Each film is shown as it was packed until the viewer says otherwise.
        areEyesSwapped = false
        applyAutoSubtitleDepthFor(layout)
        // The player starts the next source without leaving first when one fails: the screen of
        // the source that failed would stay behind, lit with its last picture.
        removeVideoPanel(clearSurface = true)
        showVideoPanel(layout)
        arrangeScene()
        // A name that does not say 3D gets a flat screen, which is right for most films. The
        // picture itself has the last word.
        if (layout == StereoLayout.Mono) startLayoutProbe(LAYOUT_PROBE_DELAY_MS)
    }

    /**
     * Looks at the film for a while to see whether it is packed for two eyes. Only where the
     * picture can be read back (room with screen glow on, or readable room preview).
     */
    private fun startLayoutProbe(delayMs: Long) {
        layoutProbe = null
        mainHandler.removeCallbacks(beginLayoutProbe)
        val canReadCurrentPanel = (screenGlowEnabled && !isInRealRoom() && selectedSurroundings.room.hasLightFromItsScreen) ||
            roomPreview?.videoScreen?.isReadable == true
        if (canReadCurrentPanel) mainHandler.postDelayed(beginLayoutProbe, delayMs)
    }

    private val beginLayoutProbe = Runnable { layoutProbe = StereoLayoutProbe() }

    private fun stopLayoutProbe() {
        mainHandler.removeCallbacks(beginLayoutProbe)
        layoutProbe = null
    }

    /** Runs every frame: takes the answer of the probe once it has one. */
    private fun followLayoutProbe() {
        val probe = layoutProbe?.takeIf { it.isDone } ?: return
        layoutProbe = null
        val detected = probe.detected ?: return
        Log.i(TAG, "The picture is packed as $detected")
        if (playback == null) return
        Stereo3d.playerNotice = getString(R.string.quest3d_layout_detected, detected.label)
        selectLayout(detected)
    }

    /** Stops the film and brings the app panel back. */
    override fun exit() {
        if (playback == null) return
        val finished = onPlaybackFinished
        onPlaybackFinished = null
        playback = null
        houseLightManualOverrideDuringPlayback = false
        stopLayoutProbe()
        restorePointerReach()
        scene.requestExactDisplayRate(BROWSING_DISPLAY_RATE_HZ)
        removeVideoPanel(clearSurface = true)
        arrangeScene()
        finished?.invoke()
    }

    /** Reshapes the video panel to the film; the UI panel keeps the whole screen area. */
    override fun onVideoSizeChanged(widthPx: Int, heightPx: Int) {
        val layout = playback?.layout ?: return
        pictureAspect = eyeAspectRatio(widthPx, heightPx, layout)
        Log.i(TAG, "Video ${widthPx}x$heightPx ($layout) -> picture aspect $pictureAspect")
        arrangeScene()
    }

    override fun onVideoDecodedBySoftware() {
        Log.w(TAG, "Film decoded by software")
        Stereo3d.playerNotice = getString(R.string.quest3d_decoded_by_software)
    }

    override fun onVideoFrameRateMeasured(framesPerSecond: Float) {
        // Asked for exactly: a preferred rate is quietly swapped for the nearest one on offer.
        val accepted = displayRatesFor(framesPerSecond).firstOrNull(scene::requestExactDisplayRate)
        Log.i(TAG, "Film at $framesPerSecond frames per second -> display at ${accepted ?: "its own rate"} Hz")
    }

    override fun launchExternalActivity(intent: Any): Boolean {
        val sourceIntent = intent as? Intent ?: return false
        val launchIntent = Intent(sourceIntent).apply {
            // External players must leave our immersive VR task and embedded panel VirtualDisplay
            // so Horizon OS opens them as their own app/window with video, audio and subtitles only.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ActivityOptions.makeBasic()
                .setLaunchDisplayId(Display.DEFAULT_DISPLAY)
                .toBundle()
        } else {
            null
        }
        return try {
            Log.i(
                TAG,
                "Launching external activity pkg=${launchIntent.`package` ?: "<system>"} type=${launchIntent.type ?: "<none>"} scheme=${launchIntent.data?.scheme ?: "<none>"}",
            )
            startActivity(launchIntent, options)
            true
        } catch (error: Throwable) {
            Log.w(TAG, "Failed to launch external activity", error)
            false
        }
    }

    private fun selectSurroundings(surroundings: Surroundings) {
        selectedSurroundings = surroundings
        preferences.surroundings = surroundings
        voidAnchor = null
        pendingVoidAnchorAhead = false
        floatingAnchor = null
        syncVideoPanelModeIfNeeded()
        arrangeScene()
        syncRoomLighting()
    }

    /**
     * For releases whose name does not say how they are packed. The player restarts on the new
     * panel, from where it was.
     */
    private fun selectLayout(layout: StereoLayout) {
        val current = playback ?: return
        if (current.layout == layout) return
        // Whoever picked this layout, the viewer or the probe, the question is settled.
        stopLayoutProbe()
        playback = Playback(current.launchId, layout)
        pictureAspect = DEFAULT_PICTURE_ASPECT
        applyAutoSubtitleDepthFor(layout)
        removeVideoPanel(clearSurface = false)
        showVideoPanel(layout)
        arrangeScene()
    }

    private fun applyAutoSubtitleDepthFor(layout: StereoLayout) {
        if (preferences.hasCustomSubtitleDepth || roomPreview?.subtitleDepth != null) return
        subtitleDepth = if (layout in LAYOUTS_WITH_TWO_PICTURES) SubtitleDepth.InFront else SubtitleDepth.OnScreen
    }

    private fun selectFloatingSize(size: FloatingScreenSize) {
        floatingWidthMeters = size.widthMeters
        preferences.floatingScreenWidthMeters = size.widthMeters
        arrangeScene()
    }

    private fun selectFloatingDistance(distance: FloatingScreenDistance) {
        selectedFloatingDistance = distance
        preferences.floatingScreenDistance = distance
        bringFloatingScreenAhead()
    }

    /** In the real room or Void, brings the screen directly ahead of the viewer (6DoF Bed Mode when tilted > 18 deg). */
    private fun bringFloatingScreenAhead() {
        if (selectedSurroundings == Surroundings.Void) {
            val ahead = screenAnchorAheadOfViewer()
            if (ahead != null) {
                voidAnchor = ahead
                pendingVoidAnchorAhead = false
            } else {
                pendingVoidAnchorAhead = true
            }
            arrangeScene()
            return
        }
        floatingAnchor = null
        arrangeScene()
    }

    private fun toggleCinemaOptions() {
        val remote = Stereo3d.playerRemote
        if (playback != null && remote != null) {
            remote.toggleCinemaOptions()
        } else {
            Stereo3d.browsingOptionsOpen = !Stereo3d.browsingOptionsOpen
        }
    }

    private fun closeFloatingApp() {
        if (playback != null) exit()
        finish()
    }

    private fun selectSubtitleDepth(depth: SubtitleDepth) {
        subtitleDepth = depth
        preferences.subtitleDepth = depth
        arrangeScene()
    }

    /** As with the layout, the player restarts on the other screen, from where it was. */
    private fun selectEyes(areSwapped: Boolean) {
        if (areEyesSwapped == areSwapped) return
        areEyesSwapped = areSwapped
        if (videoPanelEntity == null || videoPanelLayout !in LAYOUTS_WITH_TWO_PICTURES) return
        removeVideoPanel(clearSurface = false)
        showVideoPanel(videoPanelLayout)
        arrangeScene()
    }

    /**
     * Runs every frame: once the screen for swapped eyes has been built, which takes some frames,
     * moves what it reads by a whole picture, so each eye is shown the other one's.
     */
    private fun swapEyesOfNewVideoPanel() {
        val panel = videoPanelEntity?.takeIf { videoPanelHasSwappedEyes && it != panelWithSwappedEyes } ?: return
        val material = sceneObjectOf(panel)?.mesh?.materials?.firstOrNull() ?: return
        // A picture is one unit wide and one tall to the eye it is for, whatever the frame packs.
        when (videoPanelLayout) {
            StereoLayout.SideBySide -> material.setAttribute("albedoUVTransformM00", Vector4(1f, 0f, 1f, 0f))
            StereoLayout.OverUnder -> material.setAttribute("albedoUVTransformM10", Vector4(0f, 1f, 1f, 0f))
            else -> Unit
        }
        panelWithSwappedEyes = panel
    }

    /**
     * Runs every frame: maps headset controllers directly to cinema transport without needing to
     * aim at the player bar, and auto-hides idle rays after 3 s while watching with HUD hidden.
     */
    private fun followControllers() {
        val remote = Stereo3d.playerRemote
        val nowMs = SystemClock.elapsedRealtime()
        var hadActivity = false
        for (entity in controllerQuery.eval()) {
            val controller = entity.getComponent<Controller>()
            if (!controller.isActive) continue
            val pose = entity.tryGetComponent<Transform>()?.transform
            if (pose != null) {
                val prev = lastControllerPoses[entity.id]
                if (prev == null ||
                    pose.t.minus(prev.t).length() > POINTER_MOVE_THRESHOLD_METERS ||
                    abs(pose.q.dot(prev.q)) < POINTER_ROTATION_DOT_THRESHOLD
                ) {
                    hadActivity = true
                    lastControllerPoses[entity.id] = pose
                }
            }
            if (controller.buttonState != 0 || controller.changedButtons != 0) {
                hadActivity = true
            }
            val action: (() -> Unit)? = if (remote != null) {
                when {
                    controller.isPressed(ButtonBits.ButtonThumbLL) || controller.isPressed(ButtonBits.ButtonThumbRL) ->
                        remote.seekBackward
                    controller.isPressed(ButtonBits.ButtonThumbLR) || controller.isPressed(ButtonBits.ButtonThumbRR) ->
                        remote.seekForward
                    controller.isPressed(ButtonBits.ButtonThumbLU) || controller.isPressed(ButtonBits.ButtonThumbRU) ->
                        remote.volumeUp
                    controller.isPressed(ButtonBits.ButtonThumbLD) || controller.isPressed(ButtonBits.ButtonThumbRD) ->
                        remote.volumeDown
                    controller.isPressed(ButtonBits.ButtonB) || controller.isPressed(ButtonBits.ButtonY) ->
                        remote.backOrTogglePlayback
                    controller.isPressed(ButtonBits.ButtonMenu) ||
                        controller.isPressed(ButtonBits.ButtonThumbLClick) ||
                        controller.isPressed(ButtonBits.ButtonThumbRClick) ->
                        remote.toggleCinemaOptions
                    else -> null
                }
            } else if (controller.isPressed(ButtonBits.ButtonMenu)) {
                { Stereo3d.browsingOptionsOpen = !Stereo3d.browsingOptionsOpen }
            } else {
                null
            }
            // The player and Compose state belong to the main thread, whichever thread this runs on.
            action?.let { mainHandler.post(it) }
        }

        val canHidePointers = playback != null && !Stereo3d.playerControlsVisible
        if (!canHidePointers || hadActivity) {
            lastControllerActivityMs = nowMs
            restorePointerReach()
        } else if (!pointersHidden && nowMs - lastControllerActivityMs >= POINTER_IDLE_HIDE_MS) {
            pointersHidden = true
            setPointerReach(POINTER_HIDDEN_REACH_METERS)
        }
    }

    /**
     * Runs every frame: keeps the custom room shader synced with the active room mesh, house light
     * level, screen geometry and live mipmapped video texture. Zero GPU uploads once settled.
     */
    private fun syncRoomLighting() {
        if (isInRealRoom()) return
        val room = shownRoom ?: return
        val roomMesh = roomEntity?.let(::sceneObjectOf)?.mesh ?: return
        val film = selectedSurroundings.room.screen
        val picture = pictureSizeFor(pictureAspect, film)
        val hasLiveVideo = videoSurface != null && videoPanelEntity != null
        val videoTexture = if (hasLiveVideo && videoPanelIsReadable) readableVideoTexture() else null
        roomScreenLighting.sync(
            roomMesh = roomMesh,
            room = room,
            houseLightLevel = houseLightLinearLevel(displayedHouseLightPercent),
            screenGlowEnabled = screenGlowEnabled && hasLiveVideo,
            screenGlowIntensity = screenGlowIntensity,
            videoTexture = videoTexture,
            screenCenter = film.videoPose.t,
            pictureSize = picture,
            stereoLayout = videoPanelLayout,
            mipLevels = if (videoPanelIsReadable) readableVideoScreen().mipLevels else 1,
        )
    }

    private fun readableVideoTexture(): SceneTexture? =
        try {
            (videoPanelEntity?.let(::sceneObjectOf) as? PanelSceneObject)?.texture
        } catch (error: RuntimeException) {
            if (!videoTextureFailureLogged) {
                Log.w(TAG, "Video panel texture is not readable", error)
                videoTextureFailureLogged = true
            }
            null
        }

    private fun everyFrame() {
        val nowNs = SystemClock.elapsedRealtimeNanos()
        val dtSeconds = if (lastFrameTimeNs == 0L) 0f else ((nowNs - lastFrameTimeNs) / 1_000_000_000f).coerceIn(0f, 0.1f)
        lastFrameTimeNs = nowNs

        updateHouseLightsFade(dtSeconds)
        syncRoomLighting()
        viewerSeating?.settle()
        followControllers()
        followFloatingScreen()
        syncSubtitleDepthForControls()
        syncPanelCurvature()
        passthroughDimmer?.syncSidednessAndPosition(
            isInRealRoom = isInRealRoom(),
            dimPercent = passthroughDimPercent,
            viewerPosition = scene.getViewerPose().t,
        )
        swapEyesOfNewVideoPanel()
        followLayoutProbe()
    }

    override fun onAppIntroStarted() {
        mainHandler.post {
            if (introLightPhase == IntroLightPhase.WaitingForIntro) {
                introLightPhase = IntroLightPhase.Rising
                introLightRiseElapsed = 0f
            }
        }
    }

    override fun onAppIntroFinished() {
        mainHandler.post {
            if (introLightPhase != IntroLightPhase.Idle) {
                introLightPhase = IntroLightPhase.Idle
            }
        }
    }

    private fun updateHouseLightsFade(dtSeconds: Float) {
        when (introLightPhase) {
            IntroLightPhase.WaitingForIntro -> {
                displayedHouseLightPercent = 0f
                lighting?.houseLightPercent = 0f
                introLightWaitElapsed += dtSeconds
                if (introLightWaitElapsed >= INTRO_LIGHT_FALLBACK_START_SECONDS) {
                    introLightPhase = IntroLightPhase.Rising
                    introLightRiseElapsed = 0f
                }
                return
            }
            IntroLightPhase.Rising -> {
                introLightRiseElapsed += dtSeconds
                val progress = (introLightRiseElapsed / INTRO_LIGHT_RISE_SECONDS).coerceIn(0f, 1f)
                val eased = if (progress < 0.5f) {
                    4f * progress * progress * progress
                } else {
                    1f - (-2f * progress + 2f).pow(3) / 2f
                }
                displayedHouseLightPercent = INTRO_LIGHT_TARGET_PERCENT * eased
                lighting?.houseLightPercent = displayedHouseLightPercent
                if (progress >= 1f) {
                    introLightPhase = IntroLightPhase.HoldingAtTarget
                    introLightHoldElapsed = 0f
                }
                return
            }
            IntroLightPhase.HoldingAtTarget -> {
                displayedHouseLightPercent = INTRO_LIGHT_TARGET_PERCENT
                lighting?.houseLightPercent = INTRO_LIGHT_TARGET_PERCENT
                introLightHoldElapsed += dtSeconds
                if (introLightHoldElapsed >= INTRO_LIGHT_HOLD_TIMEOUT_SECONDS) {
                    introLightPhase = IntroLightPhase.Idle
                }
                return
            }
            IntroLightPhase.Idle -> Unit
        }
        val activelyPlaying = playback != null && Stereo3d.isFilmActivelyPlaying
        if (!activelyPlaying) {
            houseLightManualOverrideDuringPlayback = false
        }
        val target = if (autoDimHouseLightsOnPlay && activelyPlaying && !houseLightManualOverrideDuringPlayback) {
            0f
        } else {
            houseLightPercent
        }
        val diff = target - displayedHouseLightPercent
        if (abs(diff) <= 0.001f) {
            if (displayedHouseLightPercent != target) {
                displayedHouseLightPercent = target
                lighting?.houseLightPercent = displayedHouseLightPercent
            }
            return
        }
        val duration = if (diff < 0f) HOUSE_LIGHT_FADE_DOWN_SECONDS else HOUSE_LIGHT_FADE_UP_SECONDS
        val step = (dtSeconds / duration).coerceAtLeast(0f)
        displayedHouseLightPercent = if (abs(diff) <= step) {
            target
        } else {
            (displayedHouseLightPercent + if (diff > 0f) step else -step).coerceIn(0f, 1f)
        }
        lighting?.houseLightPercent = displayedHouseLightPercent
    }

    private fun syncSubtitleDepthForControls() {
        val controlsNow = Stereo3d.playerControlsVisible
        if (controlsNow == lastControlsVisibleForDepth) return
        lastControlsVisibleForDepth = controlsNow
        if (playback != null && !isInRealRoom()) {
            arrangeScene()
        }
    }

    private fun selectSeat(seat: CinemaSeat) {
        selectedSeat = seat
        preferences.seat = seat
        voidAnchor = null
        pendingVoidAnchorAhead = false
        arrangeScene()
    }

    private fun selectSeatHeightOffset(offsetMeters: Float) {
        val clamped = offsetMeters.coerceIn(MIN_SEAT_HEIGHT_OFFSET_METERS, MAX_SEAT_HEIGHT_OFFSET_METERS)
        seatHeightOffsetMeters = clamped
        preferences.seatHeightOffsetMeters = clamped
        arrangeScene()
    }

    private fun selectHouseLightPercent(percent: Float) {
        val clamped = percent.coerceIn(0f, 1f)
        introLightPhase = IntroLightPhase.Idle
        houseLightPercent = clamped
        preferences.houseLightPercent = clamped
        if (playback != null && Stereo3d.isFilmActivelyPlaying) {
            houseLightManualOverrideDuringPlayback = true
        }
        displayedHouseLightPercent = clamped
        lighting?.houseLightPercent = clamped
        syncRoomLighting()
    }

    private fun selectAutoDimHouseLights(enabled: Boolean) {
        autoDimHouseLightsOnPlay = enabled
        preferences.autoDimHouseLightsOnPlay = enabled
        if (!enabled) {
            houseLightManualOverrideDuringPlayback = false
        }
    }

    /**
     * Switches live between Direct (compositor super-sampling + lower GPU) and ReadableLayer
     * (mipmapped texture for real-time room lighting) without restarting the app or video.
     */
    private fun selectScreenGlow(enabled: Boolean) {
        screenGlowEnabled = enabled
        preferences.screenGlowEnabled = enabled
        syncVideoPanelModeIfNeeded()
        syncRoomLighting()
    }

    private fun selectScreenGlowIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(MIN_SCREEN_GLOW_INTENSITY, MAX_SCREEN_GLOW_INTENSITY)
        screenGlowIntensity = clamped
        preferences.screenGlowIntensity = clamped
        syncRoomLighting()
    }

    private fun selectScreenCurved(curved: Boolean) {
        screenCurved = curved
        preferences.screenCurved = curved
        arrangeScene()
    }

    private fun selectPassthroughDimPercent(dimPercent: Float) {
        val clamped = dimPercent.coerceIn(0f, MAX_PASSTHROUGH_DIM_PERCENT)
        passthroughDimPercent = clamped
        preferences.passthroughDimPercent = clamped
        passthroughDimmer?.update(clamped, isInRealRoom(), scene.getViewerPose().t)
    }

    private fun selectUiScaleLarge(large: Boolean) {
        uiScaleLarge = large
        preferences.uiScaleLarge = large
        Stereo3d.uiScaleFactor = if (large) UI_SCALE_LARGE else UI_SCALE_DEFAULT
    }

    private fun selectDialogueBoost(enabled: Boolean) {
        dialogueBoostEnabled = enabled
        preferences.dialogueBoostEnabled = enabled
        Stereo3d.dialogueBoostEnabled = enabled
    }

    private fun showPreview(preview: RoomPreview) {
        roomPreview = preview
        preview.surroundings?.let { selectedSurroundings = it }
        // A model file given with the preview replaces the one on show.
        if (preview.modelPath != null) shownRoom = null
        floatingAnchor = null
        voidAnchor = null
        preview.floatingScreenSize?.let { floatingWidthMeters = it.widthMeters }
        preview.floatingScreenDistance?.let { selectedFloatingDistance = it }
        preview.seat?.let { selectedSeat = it }
        if (preview.videoScreen?.isReadable == true) screenGlowEnabled = true
        preview.houseLight?.let {
            houseLightPercent = it.sliderPercent
            displayedHouseLightPercent = it.sliderPercent
            lighting?.houseLightPercent = it.sliderPercent
        }
        syncVideoPanelModeIfNeeded()
        arrangeScene()
        syncRoomLighting()
    }

    /** Puts the viewer, the room and every panel where the current choices say they belong. */
    private fun arrangeScene() {
        showChosenRoom()
        moveViewerToSeat()
        scene.enablePassthrough(isInRealRoom())
        roomEntity?.setComponent(Visible(!isInRealRoom()))
        passthroughDimmer?.update(passthroughDimPercent, isInRealRoom(), scene.getViewerPose().t)
        letPanelsBeGrabbed(isFreePlacementScreen())

        if (isInRealRoom() && floatingAnchor == null) {
            screenAnchorAheadOfViewer()?.let { ahead ->
                floatingAnchor = ahead
                Log.i(
                    TAG,
                    "Passthrough screen placed immediately ahead at ${ahead.t} (width=$floatingWidthMeters dist=${selectedFloatingDistance.meters})",
                )
            }
        }

        val floating = floatingScreen()
        val film = filmScreen(floating)
        val isPlaying = playback != null
        val curved = shouldCurvePanels()
        val worldRadiusOverlay = curvedOverlayRadiusMeters(film)
        // Keep controls flush with the screen edges (no parallax) whenever controls are open,
        // or in free-floating real-room mode; push subtitles forward only when HUD is hidden.
        val towardsViewer = if (isFreePlacementScreen() || Stereo3d.playerControlsVisible) 0f else subtitleDepth.towardsViewer
        lastControlsVisibleForDepth = Stereo3d.playerControlsVisible
        // Towards the seat, where the viewer has been put, and not towards wherever the head is
        // just now: the player UI must cover the picture exactly, and keep doing so.
        val eyes = eyesInSeat()
        val overlayBasePose = film.overlayPose.movedTowards(eyes, towardsViewer)
        val overlayCurvedRadius = worldRadiusOverlay * (1f - towardsViewer)
        overlayPanelEntity?.placeOrPark(
            isPlaying,
            panelPoseFor(overlayBasePose, curved, overlayCurvedRadius),
            film.scaleOfRegisteredPanels() * (1f - towardsViewer),
            uniformDepthScale = curved,
        )
        // The app is browsed where a film is watched: on the screen of the room.
        appPanelEntity?.placeOrPark(
            !isPlaying,
            panelPoseFor(film.overlayPose, curved, worldRadiusOverlay),
            film.scaleOfRegisteredPanels(),
            uniformDepthScale = curved,
        )
        if (isFreePlacementScreen()) {
            ignoreFloatingReadbackFrames = 2
        }
        placeFollowingPanels()
        syncPanelCurvature()
    }

    /**
     * Seats the viewer in the active room. Full yaw recentering only happens on first launch or
     * explicit recenter (`seatedIn == null`); switching rooms, seats, or height keeps yaw locked
     * so turning the head toward the options panel never decentralizes the screen.
     * Entering Passthrough while already seated keeps the viewer right in place so the floating
     * window can appear immediately in front of them with zero settling delay.
     */
    private fun moveViewerToSeat() {
        if (isInRealRoom() && seatedIn != null) return
        val room = selectedSurroundings.room
        val targetSeat = Triple(room, seat(), seatHeightOffsetMeters)
        if (targetSeat == seatedIn) return
        val needsYawRealignment = seatedIn == null
        seatedIn = targetSeat
        viewerSeating?.seatAt(eyesInSeat(), realignYaw = needsYawRealignment)
    }

    private fun eyesInSeat(): Vector3 {
        val base = selectedSurroundings.room.eyesIn(seat())
        return Vector3(base.x, base.y + seatHeightOffsetMeters, base.z)
    }

    /**
     * Where the viewer sits: the seat chosen, or the only one a room with a single seat has. The
     * choice itself is kept, for the rooms that have it.
     */
    private fun seat(): CinemaSeat = selectedSurroundings.room.seatNearest(selectedSeat)

    /**
     * Swaps the model and the light of its screen for those of the chosen room.
     * The real room shows none, and leaves whichever was loaded where it is, out of sight.
     */
    private fun showChosenRoom() {
        val room = selectedSurroundings.room
        if (isInRealRoom() || room == shownRoom) return
        shownRoom = room
        roomEntity?.destroy()
        roomScreenLighting.reset()
        val modelUri = roomPreview?.modelPath?.let { "file://$it" } ?: room.modelUri
        roomEntity = modelUri?.let {
            // Not hittable: the room must never come between the pointer and the panels.
            Entity.create(
                listOf(
                    Mesh(
                        Uri.parse(it),
                        hittable = MeshCollision.NoCollision,
                        defaultShaderOverride = CINEMA_ROOM_SHADER,
                    ),
                    Transform(Pose(Vector3(0f))),
                ),
            )
        }
    }

    /**
     * The viewer has sat down somewhere else, or has asked the headset to recentre: the seat and
     * the floating screen go back in front of them.
     */
    private fun putViewerBackInPlace() {
        seatedIn = null
        floatingAnchor = null
        if (selectedSurroundings == Surroundings.Void && voidAnchor != null) {
            pendingVoidAnchorAhead = true
        }
        arrangeScene()
    }

    override fun onRecenter(isUserInitiated: Boolean) {
        super.onRecenter(isUserInitiated)
        putViewerBackInPlace()
    }

    override fun onHMDMounted() {
        super.onHMDMounted()
        putViewerBackInPlace()
    }

    /**
     * In the real room (or Void Bed Mode) the screen is a free window: dragged smoothly while
     * staying upright (yaw-only, zero pitch, zero roll) and resized by its 4 white corner handles.
     */
    private fun letPanelsBeGrabbed(isGrabbable: Boolean) {
        if (panelsAreGrabbable == isGrabbable) return
        panelsAreGrabbable = isGrabbable
        val resize = IsdkPanelResize(
            enabled = isGrabbable,
            resizeMode = ResizeMode.Simple,
            minDimensions = widescreenOfWidth(SMALLEST_FLOATING_SCREEN_WIDTH_METERS),
            maxDimensions = widescreenOfWidth(LARGEST_FLOATING_SCREEN_WIDTH_METERS),
            preserveAspectRatio = true,
        )
        val grabHandle = floatingWindowGrabHandle()
        val isdkGrabbable = IsdkGrabbable(
            enabled = isGrabbable,
            movementType = IsdkGrabMovementType.AxialBillboard,
        )
        listOfNotNull(appPanelEntity, overlayPanelEntity).forEach { panel ->
            panel.setComponents(
                Grabbable(enabled = isGrabbable, type = GrabbableType.PIVOT_Y),
                isdkGrabbable,
                resize,
                grabHandle,
            )
        }
    }

    /** What hangs where the dragged panel is: the picture behind it, the frame, and the Quest bar. */
    private fun placeFollowingPanels(moveGrabBar: Boolean = true) {
        val floating = floatingScreen()
        val film = filmScreen(floating)
        val picture = pictureSizeFor(pictureAspect, film)
        val curved = shouldCurvePanels()
        val worldRadiusVideo = curvedVideoRadiusMeters(film)
        videoPanelEntity?.placeScaled(
            panelPoseFor(film.videoPose, curved, worldRadiusVideo),
            picture.width / SCREEN_WIDTH_METERS,
            picture.height / SCREEN_HEIGHT_METERS,
            uniformDepthScale = curved,
        )
        if (isFreePlacementScreen()) {
            screenFrame?.hide()
            floatingWindowChrome?.placeBelow(floating, moveGrabBar = moveGrabBar)
        } else {
            if (curved) screenFrame?.hide() else screenFrame?.surround(picture, film)
            floatingWindowChrome?.hide()
        }
    }

    private fun floatingScreen(): ScreenPlacement {
        val seated = seatedScreenAnchor(selectedSurroundings.room.floorUnder(seat()), selectedFloatingDistance)
        val anchor = when {
            isInRealRoom() -> floatingAnchor ?: seated
            selectedSurroundings == Surroundings.Void && voidAnchor != null -> voidAnchor!!
            else -> seated
        }
        return floatingScreen(anchor, floatingWidthMeters)
    }

    private fun filmScreen(floating: ScreenPlacement): ScreenPlacement =
        if (isFreePlacementScreen()) floating else selectedSurroundings.room.screen

    private fun isFreePlacementScreen(): Boolean =
        isInRealRoom() || (selectedSurroundings == Surroundings.Void && voidAnchor != null)

    private fun shouldCurvePanels(): Boolean = screenCurved

    private fun curvedVideoRadiusMeters(film: ScreenPlacement): Float =
        (film.widthMeters * CURVED_SCREEN_RADIUS_FACTOR).coerceAtLeast(1.0f)

    private fun curvedOverlayRadiusMeters(film: ScreenPlacement): Float =
        (curvedVideoRadiusMeters(film) - CURVED_OVERLAY_RADIUS_DELTA_METERS).coerceAtLeast(0.5f)

    /**
     * In Meta Spatial SDK, a `CYLINDER` panel is centered on its entity's Transform and its
     * visible curved surface sits at `+radius` along local +Z. Pulling the Transform back by
     * `-worldRadiusMeters` keeps the center of the curved screen anchored right at [surfaceCenterPose]
     * (never behind the cinema/loft wall) while its left and right edges curve gracefully toward the viewer.
     */
    private fun panelPoseFor(surfaceCenterPose: Pose, curved: Boolean, worldRadiusMeters: Float): Pose =
        if (curved) surfaceCenterPose.movedLocally(Vector3(0f, 0f, -worldRadiusMeters)) else surfaceCenterPose

    /**
     * Applies flat (`QUAD`) or curved (`CYLINDER`) shape live to the active panels in every
     * environment, keeping the overlay panel concentric 3 cm inside the video panel to avoid
     * z-fighting and keep laser aim exact.
     */
    private fun syncPanelCurvature() {
        val curved = shouldCurvePanels()
        val film = filmScreen(floatingScreen())
        val picture = pictureSizeFor(pictureAspect, film)
        val worldRadiusVideo = curvedVideoRadiusMeters(film)
        val worldRadiusOverlay = curvedOverlayRadiusMeters(film)
        val appScale = film.scaleOfRegisteredPanels().coerceAtLeast(0.05f)
        val videoWidthScale = (picture.width / SCREEN_WIDTH_METERS).coerceAtLeast(0.05f)
        val fovDegrees = Math.toDegrees((film.widthMeters / worldRadiusOverlay).toDouble()).toFloat()

        videoPanelEntity?.let { panel ->
            applyPanelShape(
                entity = panel,
                curved = curved,
                localRadius = worldRadiusVideo / videoWidthScale,
                isInteractiveUiPanel = false,
                fovDegrees = fovDegrees,
            )
        }
        overlayPanelEntity?.let { panel ->
            applyPanelShape(
                entity = panel,
                curved = curved,
                localRadius = worldRadiusOverlay / appScale,
                isInteractiveUiPanel = true,
                fovDegrees = fovDegrees,
            )
        }
        appPanelEntity?.let { panel ->
            applyPanelShape(
                entity = panel,
                curved = curved,
                localRadius = worldRadiusOverlay / appScale,
                isInteractiveUiPanel = true,
                fovDegrees = fovDegrees,
            )
        }
    }

    private fun applyPanelShape(
        entity: Entity,
        curved: Boolean,
        localRadius: Float,
        isInteractiveUiPanel: Boolean,
        fovDegrees: Float,
    ) {
        val panelObject = sceneObjectOf(entity) as? PanelSceneObject ?: return
        val prev = appliedPanelShapes[entity.id]
        if (prev == null && !curved) {
            // Panels are registered as QUAD by default; avoid unnecessary reshape() on startup.
            appliedPanelShapes[entity.id] = false to 0f
            return
        }
        val radiusChanged = prev == null || prev.first != curved || (curved && abs(prev.second - localRadius) > 0.02f)
        if (!radiusChanged) return

        val config = panelObject.panelShapeConfig ?: return
        try {
            config.panelShapeType = if (curved) PanelShapeType.CYLINDER else PanelShapeType.QUAD
            if (curved) {
                config.radiusForCylinderOrSphere = localRadius
            }
            config.sceneMeshCreator = null
            panelObject.reshape(config)
            Log.i(TAG, "Reshaped panel ${entity.id} -> curved=$curved localRadius=$localRadius fov=$fovDegrees")
        } catch (error: Throwable) {
            Log.w(TAG, "Failed to reshape panel ${entity.id} (curved=$curved)", error)
            return
        }

        if (isInteractiveUiPanel) {
            if (curved) {
                entity.setComponent(IsdkCurvedPanel(fieldOfView = fovDegrees))
            } else {
                entity.tryRemoveComponent<IsdkCurvedPanel>()
            }
        }
        appliedPanelShapes[entity.id] = curved to localRadius
    }

    /** The panel the viewer drags: the one in front, which is the app or the player UI. */
    private fun draggedPanel(): Entity? = if (playback != null) overlayPanelEntity else appPanelEntity

    /**
     * Runs every frame in the real room or Void Bed Mode: hangs the screen ahead of the viewer
     * when requested, and keeps window and bottom grab bar synchronized with zero roll.
     */
    private fun followFloatingScreen() {
        if (selectedSurroundings == Surroundings.Void && pendingVoidAnchorAhead) {
            val ahead = screenAnchorAheadOfViewer()
            if (ahead != null) {
                Log.i(TAG, "Void screen placed ahead of the viewer at ${ahead.t}")
                voidAnchor = ahead
                pendingVoidAnchorAhead = false
                arrangeScene()
                return
            }
        }
        if (!isFreePlacementScreen()) return
        if (isInRealRoom() && floatingAnchor == null) {
            val ahead = screenAnchorAheadOfViewer() ?: return
            Log.i(
                TAG,
                "Floating screen placed ahead of the viewer at ${ahead.t} (width=$floatingWidthMeters dist=${selectedFloatingDistance.meters})",
            )
            floatingAnchor = ahead
            arrangeScene()
            return
        }
        if (ignoreFloatingReadbackFrames > 0) {
            ignoreFloatingReadbackFrames--
            return
        }
        val floating = floatingScreen()
        val curved = shouldCurvePanels()
        val worldRadiusOverlay = curvedOverlayRadiusMeters(floating)
        val draggedFromBar = floatingWindowChrome?.draggedAnchorFor(floating)
        if (draggedFromBar != null) {
            if (isInRealRoom()) floatingAnchor = draggedFromBar else voidAnchor = draggedFromBar
            val updated = floatingScreen()
            val updatedOverlayRadius = curvedOverlayRadiusMeters(updated)
            val isPlaying = playback != null
            val panelPose = panelPoseFor(updated.overlayPose, curved, updatedOverlayRadius)
            overlayPanelEntity?.placeOrPark(isPlaying, panelPose, updated.scaleOfRegisteredPanels(), uniformDepthScale = curved)
            appPanelEntity?.placeOrPark(!isPlaying, panelPose, updated.scaleOfRegisteredPanels(), uniformDepthScale = curved)
            placeFollowingPanels(moveGrabBar = false)
            return
        }
        val dragged = draggedPanel() ?: return
        val pose = dragged.getComponent<Transform>().transform
        if (pose.t.y < -20f || !pose.t.x.isFinite() || !pose.t.z.isFinite()) return
        val rawScaleX = dragged.getComponent<Scale>().scale.x
        if (!rawScaleX.isFinite() || rawScaleX <= 0.05f) return
        val widthMeters = (rawScaleX * FLOATING_SCREEN_WIDTH_METERS)
            .coerceIn(SMALLEST_FLOATING_SCREEN_WIDTH_METERS, LARGEST_FLOATING_SCREEN_WIDTH_METERS)
        val expectedPanelPose = panelPoseFor(floating.overlayPose, curved, worldRadiusOverlay)
        val isMoved = !pose.isAt(expectedPanelPose)
        val isResized = abs(widthMeters - floatingWidthMeters) > SMALLEST_RESIZE_METERS
        if (!isMoved && !isResized) return
        if (isMoved) {
            val uprightPanelPose = pose.upright()
            val surfaceAnchor = if (curved) {
                uprightPanelPose.movedLocally(Vector3(0f, 0f, worldRadiusOverlay))
            } else {
                uprightPanelPose
            }
            if (isInRealRoom()) floatingAnchor = surfaceAnchor else voidAnchor = surfaceAnchor
            dragged.setComponent(Transform(uprightPanelPose))
        }
        if (isResized) {
            floatingWidthMeters = widthMeters
            val updated = floatingScreen()
            val updatedOverlayRadius = curvedOverlayRadiusMeters(updated)
            if (curved) {
                dragged.setComponent(Transform(panelPoseFor(updated.overlayPose, true, updatedOverlayRadius)))
            }
            syncPanelCurvature()
        }
        placeFollowingPanels(moveGrabBar = true)
    }

    /** Null while tracking has not found the viewer's head. */
    private fun screenAnchorAheadOfViewer(): Pose? {
        // Until the viewer is in the seat the head is still being measured from somewhere else.
        if (viewerSeating?.isSettling != false) return null
        return screenAnchorAheadOf(scene.getViewerPose(), selectedFloatingDistance)
    }

    private fun isInRealRoom(): Boolean = selectedSurroundings.isRealRoom

    private fun readableVideoScreen(): VideoScreen =
        roomPreview?.videoScreen?.takeIf { it.isReadable } ?: VideoScreen.ReadableLayer

    private fun needsReadableVideoPanel(): Boolean =
        (screenGlowEnabled && !isInRealRoom() && selectedSurroundings.room.hasLightFromItsScreen) ||
            layoutProbe != null ||
            roomPreview?.videoScreen?.isReadable == true

    private fun syncVideoPanelModeIfNeeded() {
        val current = playback ?: return
        if (videoPanelHasSwappedEyes) return
        val wantReadable = needsReadableVideoPanel()
        if (wantReadable == videoPanelIsReadable && videoPanelEntity != null) return
        Log.i(TAG, "Live switching video panel: readable=$wantReadable (${current.layout})")
        removeVideoPanel(clearSurface = false)
        showVideoPanel(current.layout)
        arrangeScene()
    }

    private fun showVideoPanel(layout: StereoLayout) {
        videoPanelLayout = layout
        videoPanelHasSwappedEyes = areEyesSwapped && layout in LAYOUTS_WITH_TWO_PICTURES
        videoPanelIsReadable = videoPanelHasSwappedEyes || needsReadableVideoPanel()
        val panelId = when {
            videoPanelHasSwappedEyes -> layout.swappedEyesPanelId()
            videoPanelIsReadable -> layout.readableVideoPanelId()
            else -> layout.directVideoPanelId()
        }
        videoPanelEntity = createPanelEntity(panelId)
    }

    private fun removeVideoPanel(clearSurface: Boolean = true) {
        if (clearSurface) {
            videoSurface = null
            videoSurfaceSize = null
        }
        val entity = videoPanelEntity ?: return
        videoPanelEntity = null
        appliedPanelShapes.remove(entity.id)
        entity.setComponent(Visible(false))
        mainHandler.postDelayed({ entity.destroy() }, VIDEO_PANEL_RELEASE_DELAY_MS)
    }

    private fun onVideoSurfaceReady(
        layout: StereoLayout,
        hasSwappedEyes: Boolean,
        isReadable: Boolean,
        surface: Surface,
    ) {
        // A panel that was replaced while it was still being built reports too late to matter.
        val isCurrentPanel = layout == videoPanelLayout &&
            hasSwappedEyes == videoPanelHasSwappedEyes &&
            (hasSwappedEyes || isReadable == videoPanelIsReadable)
        if (!isCurrentPanel || videoPanelEntity == null) return
        val frameSize = layout.largestFrameSizePx()
        videoSurfaceSize = IntSize(frameSize.width, frameSize.height)
        videoSurface = surface
        val preview = roomPreview ?: return
        val videoPath = preview.videoPath
        if (videoPath == null) {
            val isPictureShown = preview.picturePath?.let { drawPicture(surface, frameSize, it) } ?: false
            if (!isPictureShown) drawGlowTestCard(surface, frameSize)
        } else {
            previewPlayer?.release()
            previewPlayer = playTestVideo(surface, videoPath)
        }
    }

    /** Reads a few pixels only while [StereoLayoutProbe] checks whether a film is packed 3D. */
    private fun registerLayoutProbeSystem() {
        val system = LayoutProbeSystem(
            videoPanel = { videoPanelEntity },
            isReadablePanel = { videoPanelIsReadable },
            sceneObjectOf = ::sceneObjectOf,
            sampleMipLevel = { readableVideoScreen().sampleMipLevel },
            layoutProbe = { layoutProbe },
        )
        systemManager.registerSystem(system)
    }

    /** The rendered object of an entity, once the scene has finished building it. */
    private fun sceneObjectOf(entity: Entity): SceneObject? =
        systemManager.findSystem(SceneObjectSystem::class).getSceneObject(entity)
            ?.takeIf { it.isDone && !it.isCompletedExceptionally }
            ?.get()

    /** Only one of the two input systems is registered, depending on how the VR feature is set up. */
    private fun extendPointerReach() {
        pointersHidden = false
        setPointerReach(POINTER_REACH_METERS)
    }

    private fun restorePointerReach() {
        if (!pointersHidden) return
        pointersHidden = false
        setPointerReach(POINTER_REACH_METERS)
    }

    private fun setPointerReach(distanceMeters: Float) {
        systemManager.tryFindSystem(IsdkSystem::class)?.setScenePointerDistance(distanceMeters)
        systemManager.tryFindSystem(InputSystem::class)?.maxPointerDistance = distanceMeters
    }

    /** Panels start parked; [arrangeScene] brings out the ones in use. */
    private fun createPanelEntity(registrationId: Int): Entity =
        Entity.create(listOf(Panel(registrationId), Transform(Pose(PARKED_POSITION))))

    /** Direct compositor video panel with hardware super-sampling + sharpening (`HIGHEST_QUALITY`). */
    private fun directVideoPanelRegistration(layout: StereoLayout): PanelRegistration {
        val frameSize = layout.largestFrameSizePx()
        val shape = QuadShapeOptions(SCREEN_WIDTH_METERS, SCREEN_HEIGHT_METERS)
        val display = PixelDisplayOptions(frameSize.width, frameSize.height)
        val stereoMode = layout.toStereoMode()
        return VideoSurfacePanelRegistration(
            layout.directVideoPanelId(),
            { _, surface -> onVideoSurfaceReady(layout, hasSwappedEyes = false, isReadable = false, surface) },
            { _ ->
                MediaPanelSettings(
                    shape,
                    display,
                    MediaPanelRenderOptions(
                        stereoMode = stereoMode,
                        layerFilters = LayerFilters.HIGHEST_QUALITY,
                        zIndex = VIDEO_LAYER_Z_INDEX,
                    ),
                )
            },
        )
    }

    /** Readable mipmapped video panel that feeds the real-time room screen-illumination shader. */
    private fun readableVideoPanelRegistration(layout: StereoLayout): PanelRegistration {
        val frameSize = layout.largestFrameSizePx()
        val shape = QuadShapeOptions(SCREEN_WIDTH_METERS, SCREEN_HEIGHT_METERS)
        val display = PixelDisplayOptions(frameSize.width, frameSize.height)
        val stereoMode = layout.toStereoMode()
        val readableMode = readableVideoScreen()
        return ReadableVideoSurfacePanelRegistration(
            layout.readableVideoPanelId(),
            { _, surface -> onVideoSurfaceReady(layout, hasSwappedEyes = false, isReadable = true, surface) },
            { _ ->
                ReadableMediaPanelSettings(
                    shape,
                    display,
                    ReadableMediaPanelRenderOptions(
                        mips = readableMode.mipLevels,
                        stereoMode = stereoMode,
                        renderMode = if (readableMode == VideoScreen.ReadableMesh) PanelRenderMode.Mesh() else PanelRenderMode.Layer(),
                        zIndex = VIDEO_LAYER_Z_INDEX,
                    ),
                )
            },
        )
    }

    /**
     * The screen for a film whose eyes are the wrong way round. A screen on a compositor layer
     * shows each eye its own half of the frame and nothing can change which. One drawn in the
     * scene reads the frame through coordinates that can be moved, at some cost in sharpness,
     * so it is only used for such a film.
     */
    private fun swappedEyesPanelRegistration(layout: StereoLayout): PanelRegistration {
        val frameSize = layout.largestFrameSizePx()
        return ReadableVideoSurfacePanelRegistration(
            layout.swappedEyesPanelId(),
            { _, surface -> onVideoSurfaceReady(layout, hasSwappedEyes = true, isReadable = true, surface) },
            { _ ->
                ReadableMediaPanelSettings(
                    QuadShapeOptions(SCREEN_WIDTH_METERS, SCREEN_HEIGHT_METERS),
                    PixelDisplayOptions(frameSize.width, frameSize.height),
                    ReadableMediaPanelRenderOptions(
                        mips = VideoScreen.ReadableMesh.mipLevels,
                        stereoMode = layout.toStereoMode(),
                        // Moving the coordinates by a whole picture runs off the frame, and must come round again.
                        samplerConfig = SamplerConfig(addressModeU = AddressMode.REPEAT, addressModeV = AddressMode.REPEAT),
                        renderMode = PanelRenderMode.Mesh(),
                        zIndex = VIDEO_LAYER_Z_INDEX,
                    ),
                )
            },
        )
    }

    private fun overlayPanelRegistration(): PanelRegistration =
        PanelRegistration(R.id.quest3d_overlay_panel) {
            config {
                themeResourceId = com.meta.spatial.toolkit.R.style.SpatialSDKTransparentTheme
                // As the app panel: both are stretched over whichever screen is in use.
                width = FLOATING_SCREEN_WIDTH_METERS
                height = FLOATING_SCREEN_HEIGHT_METERS
                layoutWidthInDp = PANEL_LAYOUT_WIDTH_DP
                layoutHeightInDp = PANEL_LAYOUT_HEIGHT_DP
                layerConfig = LayerConfig(filters = LayerFilters.HIGHEST_QUALITY)
                enableTransparent = true
                includeGlass = false
            }
            composePanel {
                setContent {
                    val film = playback
                    if (film != null) {
                        Quest3dPlayerHost(
                            launchId = film.launchId,
                            videoSurface = videoSurface,
                            immersiveScreen = this@Quest3dActivity,
                            videoSurfaceSize = videoSurfaceSize,
                        )
                    }
                }
            }
        }

    /** The app itself: its own Activity, hosted on a panel instead of a window. */
    private fun appPanelRegistration(): PanelRegistration =
        PanelRegistration(R.id.quest3d_app_panel) {
            config {
                width = FLOATING_SCREEN_WIDTH_METERS
                height = FLOATING_SCREEN_HEIGHT_METERS
                layoutWidthInDp = PANEL_LAYOUT_WIDTH_DP
                layoutHeightInDp = PANEL_LAYOUT_HEIGHT_DP
                layerConfig = LayerConfig(filters = LayerFilters.HIGHEST_QUALITY)
                // The app draws a veil instead of its background here, so the room shows through.
                enableTransparent = true
                includeGlass = false
            }
            activityClass = MainActivity::class.java
        }

}

/** How much the panels registered at the size of the large floating screen are stretched for this one. */
private fun ScreenPlacement.scaleOfRegisteredPanels(): Float = heightMeters / FLOATING_SCREEN_HEIGHT_METERS

/*
 * A panel only takes new dimensions while it is being built: afterwards it keeps the size it was
 * registered with. Panels are therefore stretched from that size instead of being resized.
 */

private fun Entity.placeOrPark(
    isShown: Boolean,
    pose: Pose,
    scale: Float,
    uniformDepthScale: Boolean = false,
) {
    if (isShown) {
        placeScaled(pose, scale, scale, uniformDepthScale = uniformDepthScale)
    } else {
        setComponents(Transform(Pose(PARKED_POSITION)), Visible(false))
    }
}

private fun Entity.placeScaled(
    pose: Pose,
    widthScale: Float,
    heightScale: Float,
    uniformDepthScale: Boolean = false,
) {
    val depthScale = if (uniformDepthScale) widthScale else 1f
    setComponents(Transform(pose), Scale(Vector3(widthScale, heightScale, depthScale)), Visible(true))
}

private fun widescreenOfWidth(widthMeters: Float): Vector2 = Vector2(widthMeters, widthMeters * 9f / 16f)

private const val NO_SELECTION = -1

/** Calls [onFrame] once per rendered frame. */
private class EveryFrameSystem(private val onFrame: () -> Unit) : SystemBase() {
    override fun execute() = onFrame()
}

private fun StereoLayout.readableVideoPanelId(): Int =
    when (this) {
        StereoLayout.Mono -> R.id.quest3d_video_panel_mono
        StereoLayout.SideBySide -> R.id.quest3d_video_panel_side_by_side
        StereoLayout.OverUnder -> R.id.quest3d_video_panel_over_under
        StereoLayout.SideBySideFlat -> R.id.quest3d_video_panel_side_by_side_flat
        StereoLayout.OverUnderFlat -> R.id.quest3d_video_panel_over_under_flat
    }

private fun StereoLayout.directVideoPanelId(): Int =
    when (this) {
        StereoLayout.Mono -> R.id.quest3d_video_panel_direct_mono
        StereoLayout.SideBySide -> R.id.quest3d_video_panel_direct_side_by_side
        StereoLayout.OverUnder -> R.id.quest3d_video_panel_direct_over_under
        StereoLayout.SideBySideFlat -> R.id.quest3d_video_panel_direct_side_by_side_flat
        StereoLayout.OverUnderFlat -> R.id.quest3d_video_panel_direct_over_under_flat
    }

private fun StereoLayout.swappedEyesPanelId(): Int =
    when (this) {
        StereoLayout.SideBySide -> R.id.quest3d_video_panel_side_by_side_swapped
        StereoLayout.OverUnder -> R.id.quest3d_video_panel_over_under_swapped
        else -> error("$this shows both eyes one picture, so it has no eyes to swap")
    }

private fun StereoLayout.toStereoMode(): StereoMode =
    when (this) {
        StereoLayout.Mono -> StereoMode.None
        StereoLayout.SideBySide -> StereoMode.LeftRight
        StereoLayout.OverUnder -> StereoMode.UpDown
        StereoLayout.SideBySideFlat -> StereoMode.MonoLeft
        StereoLayout.OverUnderFlat -> StereoMode.MonoUp
    }
