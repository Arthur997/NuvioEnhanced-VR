package com.nuvio.app.quest3d

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import com.meta.spatial.isdk.IsdkPanelResize
import com.meta.spatial.isdk.IsdkSystem
import com.meta.spatial.isdk.ResizeMode
import com.meta.spatial.runtime.AddressMode
import com.meta.spatial.runtime.ButtonBits
import com.meta.spatial.runtime.LayerConfig
import com.meta.spatial.runtime.ReferenceSpace
import com.meta.spatial.runtime.SamplerConfig
import com.meta.spatial.runtime.SceneObject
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
import com.nuvio.app.features.player.Stereo3d
import com.nuvio.app.features.player.Stereo3dCinema
import com.nuvio.app.features.player.Stereo3dImmersiveScreen
import com.nuvio.app.features.player.StereoLayout
import com.nuvio.app.features.player.quest3d.Quest3dOptionsButtonHost
import com.nuvio.app.features.player.quest3d.Quest3dOptionsHost
import com.nuvio.app.features.player.quest3d.Quest3dPlayerHost
import kotlin.math.abs

private const val TAG = "Quest3d"

// Renders behind every UI panel layer.
private const val VIDEO_LAYER_Z_INDEX = -1

// The pointer reaches 5 m by default, short of a screen that is up to 15 m from the back row.
private const val POINTER_REACH_METERS = 40f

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

// The options panel is as tall as the floating screen and keeps its scale: 720 dp over its height.
private const val OPTIONS_PANEL_WIDTH_PER_HEIGHT = 0.55f
private const val OPTIONS_PANEL_LAYOUT_WIDTH_DP = PANEL_LAYOUT_HEIGHT_DP * OPTIONS_PANEL_WIDTH_PER_HEIGHT
private const val OPTIONS_PANEL_GAP_PER_HEIGHT = 0.055f

// The round button that opens the options, at the top of the gap between the app and them.
private const val OPTIONS_BUTTON_SIZE_PER_HEIGHT = 0.11f
private const val OPTIONS_BUTTON_LAYOUT_DP = PANEL_LAYOUT_HEIGHT_DP * OPTIONS_BUTTON_SIZE_PER_HEIGHT

// A hidden panel is also moved out of the way, so the pointer cannot land on it.
private val PARKED_POSITION = Vector3(0f, -100f, 0f)

// A player that has just been told to stop may still push a frame; its panel outlives it by this.
private const val VIDEO_PANEL_RELEASE_DELAY_MS = 1_000L

// A corner dragged by less than this has not been dragged.
private const val SMALLEST_RESIZE_METERS = 0.005f

private const val PREVIEW_FRAME_RATE_DELAY_MS = 6_000L

// One push of a thumbstick, the same step as the buttons of the player.
private const val THUMBSTICK_SEEK_MS = 10_000L

// 16:9, until the film reports its real shape.
private const val DEFAULT_PICTURE_ASPECT = 16f / 9f

/** The film on the screen. */
private class Playback(val launchId: Long, val layout: StereoLayout)

/** The layouts that pack a picture for each eye, which are the ones whose eyes can be the wrong way round. */
private val LAYOUTS_WITH_TWO_PICTURES = listOf(StereoLayout.SideBySide, StereoLayout.OverUnder)

// A film that has just started shows logos and black; the look for 3D packing waits them out.
private const val LAYOUT_PROBE_DELAY_MS = 8_000L

/**
 * The immersive screen the whole app lives in on a headset. The app itself runs on a floating
 * panel; a film it starts is shown on a video panel, with the regular player UI on a
 * transparent panel in front of it. Both hang on the screen wall of a cinema room, or float in
 * the viewer's real room when passthrough is chosen.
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
    private var pictureAspect = DEFAULT_PICTURE_ASPECT

    private var selectedSurroundings by mutableStateOf(Surroundings.Cinema)
    private var selectedSeat by mutableStateOf(CinemaSeat.Middle)
    private var selectedHouseLight by mutableStateOf(HouseLight.Medium)
    private var floatingWidthMeters by mutableStateOf(FloatingScreenSize.Medium.widthMeters)
    private var areEyesSwapped by mutableStateOf(false)
    private var subtitleDepth by mutableStateOf(SubtitleDepth.OnScreen)

    private var videoPanelHasSwappedEyes = false

    /** The video panel whose eyes have been swapped, so each one is only swapped once. */
    private var panelWithSwappedEyes: Entity? = null

    /** Set while a film that plays as flat is being checked for 3D packing. */
    private var layoutProbe: StereoLayoutProbe? = null
    private var selectedFloatingDistance by mutableStateOf(FloatingScreenDistance.Far)
    private var screenGlowEnabled by mutableStateOf(true)

    /** While browsing, the options stay out of sight until their button is pressed. */
    private var optionsAreOpen by mutableStateOf(false)

    // The panel type is fixed once registered.
    private var videoScreen = VideoScreen.Direct
    private var previewPlayer: MediaPlayer? = null

    /** Set when the screen was opened to look at the empty room, without the app. */
    private var roomPreview by mutableStateOf<RoomPreview?>(null)

    private var videoPanelEntity: Entity? = null
    private var videoPanelLayout = StereoLayout.SideBySide
    private var overlayPanelEntity: Entity? = null
    private var appPanelEntity: Entity? = null
    private var optionsPanelEntity: Entity? = null
    private var optionsButtonEntity: Entity? = null
    private var screenFrame: ScreenFrame? = null
    private var roomEntity: Entity? = null
    private var lighting: CinemaLighting? = null

    /**
     * Where the floating screen hangs in the viewer's real room. Null until it has been put in
     * front of the viewer, and again whenever it must go back there.
     */
    private var floatingAnchor: Pose? = null

    private var viewerSeating: ViewerSeating? = null

    /** The seat the viewer was last put in. Null when the viewer must be put in a seat again. */
    private var seatedIn: CinemaSeat? = null
    private var panelsAreGrabbable: Boolean? = null
    private var screenGlow: ScreenGlow? = null

    private val formatOptions by lazy {
        ImmersiveOptionGroup(
            title = getString(R.string.quest3d_format_title),
            labels = StereoLayout.entries.map { it.label },
            selectedIndex = { (playback?.layout ?: StereoLayout.Mono).ordinal },
            onSelected = { index -> selectLayout(StereoLayout.entries[index]) },
        )
    }

    /** The options that make sense with no film on the screen. */
    private val roomOptionGroups: List<ImmersiveOptionGroup> by lazy {
        listOf(
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_surroundings_title),
                labels = Surroundings.entries.map { getString(it.labelRes) },
                selectedIndex = { selectedSurroundings.ordinal },
                onSelected = { index -> selectSurroundings(Surroundings.entries[index]) },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_floating_size_title),
                labels = FloatingScreenSize.entries.map { getString(it.labelRes) },
                // None is marked once a corner has been dragged to a size of the viewer's own.
                selectedIndex = { FloatingScreenSize.entries.indexOfFirst { it.widthMeters == floatingWidthMeters } },
                onSelected = { index -> selectFloatingSize(FloatingScreenSize.entries[index]) },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_floating_distance_title),
                labels = FloatingScreenDistance.entries.map { getString(it.labelRes) },
                selectedIndex = { selectedFloatingDistance.ordinal },
                onSelected = { index -> selectFloatingDistance(FloatingScreenDistance.entries[index]) },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_floating_position_title),
                labels = listOf(getString(R.string.quest3d_floating_position_ahead)),
                // An action, not a choice: nothing stays marked.
                selectedIndex = { NO_SELECTION },
                onSelected = { bringFloatingScreenAhead() },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_seat_title),
                labels = CinemaSeat.entries.map { getString(it.labelRes) },
                selectedIndex = { selectedSeat.ordinal },
                onSelected = { index -> selectSeat(CinemaSeat.entries[index]) },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_house_light_title),
                labels = HouseLight.entries.map { getString(it.labelRes) },
                selectedIndex = { selectedHouseLight.ordinal },
                onSelected = { index -> selectHouseLight(HouseLight.entries[index]) },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_screen_glow_title),
                labels = listOf(getString(R.string.quest3d_screen_glow_on), getString(R.string.quest3d_screen_glow_off)),
                selectedIndex = { if (screenGlowEnabled) 0 else 1 },
                onSelected = { index -> selectScreenGlow(enabled = index == 0) },
            ),
        )
    }

    /** The options that only make sense with a film on the screen. */
    private val filmOptionGroups: List<ImmersiveOptionGroup> by lazy {
        listOf(
            formatOptions,
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_eyes_title),
                labels = listOf(getString(R.string.quest3d_eyes_as_packed), getString(R.string.quest3d_eyes_swapped)),
                selectedIndex = { if (areEyesSwapped) 1 else 0 },
                onSelected = { index -> selectEyes(areSwapped = index == 1) },
            ),
            ImmersiveOptionGroup(
                title = getString(R.string.quest3d_subtitle_depth_title),
                labels = SubtitleDepth.entries.map { getString(it.labelRes) },
                selectedIndex = { subtitleDepth.ordinal },
                onSelected = { index -> selectSubtitleDepth(SubtitleDepth.entries[index]) },
            ),
        )
    }

    override val optionGroups: List<ImmersiveOptionGroup> by lazy {
        roomOptionGroups.take(1) + filmOptionGroups + roomOptionGroups.drop(1)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Read before super: panels are registered during onCreate and depend on these.
        roomPreview = intent.roomPreview()
        selectedSurroundings = roomPreview?.surroundings ?: preferences.surroundings
        selectedSeat = roomPreview?.seat ?: preferences.seat
        selectedHouseLight = roomPreview?.houseLight ?: preferences.houseLight
        floatingWidthMeters = roomPreview?.floatingScreenSize?.widthMeters ?: preferences.floatingScreenWidthMeters
        selectedFloatingDistance = roomPreview?.floatingScreenDistance ?: preferences.floatingScreenDistance
        screenGlowEnabled = preferences.screenGlowEnabled
        subtitleDepth = roomPreview?.subtitleDepth ?: preferences.subtitleDepth
        areEyesSwapped = roomPreview?.areEyesSwapped ?: false
        videoScreen = roomPreview?.videoScreen
            ?: if (screenGlowEnabled) VideoScreen.ReadableLayer else VideoScreen.Direct
        // Before the app panel starts the app, which looks this up to know where it is running.
        Stereo3d.cinema = this
        super.onCreate(savedInstanceState)
    }

    // singleTask: starting the screen again while it is alive lands here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.roomPreview()?.let(::showPreview)
    }

    override fun registerFeatures(): List<SpatialFeature> = listOf(VRFeature(this), ComposeFeature())

    override fun registerPanels(): List<PanelRegistration> =
        StereoLayout.entries.map(::videoPanelRegistration) +
            LAYOUTS_WITH_TWO_PICTURES.map(::swappedEyesPanelRegistration) +
            listOf(
                overlayPanelRegistration(),
                appPanelRegistration(),
                optionsPanelRegistration(),
                optionsButtonRegistration(),
            )

    override fun onSceneReady() {
        super.onSceneReady()
        scene.setReferenceSpace(ReferenceSpace.LOCAL_FLOOR)
        viewerSeating = ViewerSeating(scene)
        extendPointerReach()
        // A cinema seat does not move, and a thumbstick that walks the viewer away from it is a
        // way to get lost. The thumbsticks work the film instead.
        systemManager.tryFindSystem(LocomotionSystem::class)?.enableLocomotion(false)

        // Not hittable: the room must never come between the pointer and the panels.
        val roomMesh = Mesh(Uri.parse(CINEMA_ROOM_MODEL_URI), hittable = MeshCollision.NoCollision)
        roomEntity = Entity.create(listOf(roomMesh, Transform(Pose(Vector3(0f)))))
        overlayPanelEntity = createPanelEntity(R.id.quest3d_overlay_panel)
        // The empty room is looked at without the app in the way.
        if (roomPreview == null) {
            appPanelEntity = createPanelEntity(R.id.quest3d_app_panel)
            optionsPanelEntity = createPanelEntity(R.id.quest3d_options_panel)
            optionsButtonEntity = createPanelEntity(R.id.quest3d_options_button_panel)
        }

        lighting = CinemaLighting(scene).also { it.houseLight = selectedHouseLight }
        screenFrame = ScreenFrame()
        if (videoScreen.isReadable) startScreenGlow()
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
        super.onDestroy()
    }

    override fun play(launchId: Long, layout: StereoLayout, onFinished: () -> Unit) {
        Log.i(TAG, "Playing launch $launchId as $layout")
        onPlaybackFinished = onFinished
        playback = Playback(launchId, layout)
        pictureAspect = DEFAULT_PICTURE_ASPECT
        // Each film is shown as it was packed until the viewer says otherwise.
        areEyesSwapped = false
        // The player starts the next source without leaving first when one fails: the screen of
        // the source that failed would stay behind, lit with its last picture.
        removeVideoPanel()
        showVideoPanel(layout)
        arrangeScene()
        // A name that does not say 3D gets a flat screen, which is right for most films. The
        // picture itself has the last word.
        if (layout == StereoLayout.Mono) startLayoutProbe(LAYOUT_PROBE_DELAY_MS)
    }

    /**
     * Looks at the film for a while to see whether it is packed for two eyes. Only where the
     * picture can be read back, which is where the room light is on.
     */
    private fun startLayoutProbe(delayMs: Long) {
        layoutProbe = null
        mainHandler.removeCallbacks(beginLayoutProbe)
        if (videoScreen.isReadable) mainHandler.postDelayed(beginLayoutProbe, delayMs)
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
        stopLayoutProbe()
        scene.requestExactDisplayRate(BROWSING_DISPLAY_RATE_HZ)
        removeVideoPanel()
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

    private fun selectSurroundings(surroundings: Surroundings) {
        selectedSurroundings = surroundings
        preferences.surroundings = surroundings
        bringFloatingScreenAhead()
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
        removeVideoPanel()
        showVideoPanel(layout)
        arrangeScene()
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

    private fun toggleOptions() {
        optionsAreOpen = !optionsAreOpen
        placeFollowingPanels()
    }

    /** In the real room, the screen goes back to straight ahead of the viewer, wherever it was dragged. */
    private fun bringFloatingScreenAhead() {
        floatingAnchor = null
        arrangeScene()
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
        removeVideoPanel()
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
     * Runs every frame: a thumbstick pushed sideways jumps the film back or ahead, and the upper
     * face button pauses it. The lower one and the trigger are left alone: they click.
     */
    private fun followControllers() {
        val remote = Stereo3d.playerRemote ?: return
        for (entity in Query.where { has(Controller.id) }.eval()) {
            val controller = entity.getComponent<Controller>()
            if (!controller.isActive) continue
            val action: (() -> Unit)? = when {
                controller.isPressed(ButtonBits.ButtonThumbLL) || controller.isPressed(ButtonBits.ButtonThumbRL) ->
                    { { remote.seekBy(-THUMBSTICK_SEEK_MS) } }
                controller.isPressed(ButtonBits.ButtonThumbLR) || controller.isPressed(ButtonBits.ButtonThumbRR) ->
                    { { remote.seekBy(THUMBSTICK_SEEK_MS) } }
                controller.isPressed(ButtonBits.ButtonB) || controller.isPressed(ButtonBits.ButtonY) ->
                    { { remote.togglePlayback() } }
                else -> null
            }
            // The player belongs to the main thread, whichever thread this runs on.
            action?.let { mainHandler.post(it) }
        }
    }

    private fun everyFrame() {
        viewerSeating?.settle()
        followControllers()
        followFloatingScreen()
        swapEyesOfNewVideoPanel()
        followLayoutProbe()
    }

    private fun selectSeat(seat: CinemaSeat) {
        selectedSeat = seat
        preferences.seat = seat
        arrangeScene()
    }

    private fun selectHouseLight(houseLight: HouseLight) {
        selectedHouseLight = houseLight
        preferences.houseLight = houseLight
        lighting?.houseLight = houseLight
    }

    /**
     * Turning the glow off takes effect at once. Turning it on needs readable video panels, so
     * when this screen was opened without them it only applies the next time the app opens.
     */
    private fun selectScreenGlow(enabled: Boolean) {
        screenGlowEnabled = enabled
        preferences.screenGlowEnabled = enabled
    }

    private fun showPreview(preview: RoomPreview) {
        roomPreview = preview
        preview.surroundings?.let { selectedSurroundings = it }
        floatingAnchor = null
        preview.floatingScreenSize?.let { floatingWidthMeters = it.widthMeters }
        preview.floatingScreenDistance?.let { selectedFloatingDistance = it }
        preview.seat?.let { selectedSeat = it }
        preview.houseLight?.let {
            selectedHouseLight = it
            lighting?.houseLight = it
        }
        arrangeScene()
    }

    /** Puts the viewer, the room and every panel where the current choices say they belong. */
    private fun arrangeScene() {
        moveViewerToSeat()
        scene.enablePassthrough(isInRealRoom())
        roomEntity?.setComponent(Visible(showsRoom()))
        screenGlow?.setVisible(showsRoom())
        letPanelsBeGrabbed(isInRealRoom())

        val floating = floatingScreen()
        val film = filmScreen(floating)
        val isPlaying = playback != null
        // In the real room the player UI is what the viewer drags, so it stays on the screen there.
        val towardsViewer = if (isInRealRoom()) 0f else subtitleDepth.towardsViewer
        overlayPanelEntity?.placeOrPark(
            isPlaying,
            film.overlayPose.movedTowards(scene.getViewerPose().t, towardsViewer),
            film.widthMeters / SCREEN_WIDTH_METERS * (1f - towardsViewer),
        )
        // Browsing always happens on the floating screen, also inside the cinema.
        appPanelEntity?.placeOrPark(!isPlaying, floating.overlayPose, floating.scaleOfRegisteredPanels())
        placeFollowingPanels()
    }

    /** Asked for only on a change of seat: the viewer is free to lean and look around in between. */
    private fun moveViewerToSeat() {
        if (selectedSeat == seatedIn) return
        seatedIn = selectedSeat
        viewerSeating?.seatAt(selectedSeat.eyePosition)
    }

    /**
     * The viewer has sat down somewhere else, or has asked the headset to recentre: the seat and
     * the floating screen go back in front of them.
     */
    private fun putViewerBackInPlace() {
        seatedIn = null
        floatingAnchor = null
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
     * In the real room the screen is a free window: it is dragged by its handle and resized by
     * its corners, like a system one.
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
        listOfNotNull(appPanelEntity, overlayPanelEntity).forEach { panel ->
            panel.setComponents(Grabbable(enabled = isGrabbable, type = GrabbableType.PIVOT_Y), resize)
        }
    }

    /** The panels that hang where the dragged one is: the picture behind it, the options beside it. */
    private fun placeFollowingPanels() {
        val floating = floatingScreen()
        val film = filmScreen(floating)
        val picture = pictureSizeFor(pictureAspect, film)
        videoPanelEntity?.placeScaled(
            film.videoPose,
            picture.width / SCREEN_WIDTH_METERS,
            picture.height / SCREEN_HEIGHT_METERS,
        )
        if (isInRealRoom()) screenFrame?.hide() else screenFrame?.surround(picture)
        // During a film the same options open from the player controls instead.
        val isBrowsing = playback == null
        val panelScale = floating.scaleOfRegisteredPanels()
        optionsButtonEntity?.placeOrPark(isBrowsing, optionsButtonPose(floating), panelScale)
        optionsPanelEntity?.placeOrPark(isBrowsing && optionsAreOpen, optionsPanelPose(floating), panelScale)
    }

    private fun floatingScreen(): ScreenPlacement {
        val seated = seatedScreenAnchor(selectedSeat.floorPosition, selectedFloatingDistance)
        val anchor = if (isInRealRoom()) floatingAnchor ?: seated else seated
        return floatingScreen(anchor, floatingWidthMeters)
    }

    private fun filmScreen(floating: ScreenPlacement): ScreenPlacement = if (isInRealRoom()) floating else CINEMA_SCREEN

    /** The panel the viewer drags: the one in front, which is the app or the player UI. */
    private fun draggedPanel(): Entity? = if (playback != null) overlayPanelEntity else appPanelEntity

    /**
     * Runs every frame in the real room: hangs the screen ahead of the viewer when it has no place
     * yet, and keeps the other panels with the one being dragged.
     */
    private fun followFloatingScreen() {
        if (!isInRealRoom()) return
        if (floatingAnchor == null) {
            val ahead = screenAnchorAheadOfViewer()
            if (ahead != null) {
                Log.i(TAG, "Floating screen placed ahead of the viewer at ${ahead.t}")
                floatingAnchor = ahead
                arrangeScene()
                return
            }
        }
        val dragged = draggedPanel() ?: return
        val pose = dragged.getComponent<Transform>().transform
        val widthMeters = dragged.getComponent<Scale>().scale.x * registeredWidthOfDraggedPanel()
        val isMoved = !pose.isAt(floatingScreen().overlayPose)
        val isResized = abs(widthMeters - floatingWidthMeters) > SMALLEST_RESIZE_METERS
        if (!isMoved && !isResized) return
        if (isMoved) floatingAnchor = pose
        if (isResized) floatingWidthMeters = widthMeters
        placeFollowingPanels()
    }

    /** The app panel is registered at the large floating size, the player UI at the cinema screen's. */
    private fun registeredWidthOfDraggedPanel(): Float =
        if (playback != null) SCREEN_WIDTH_METERS else FLOATING_SCREEN_WIDTH_METERS

    /** Null while tracking has not found the viewer's head. */
    private fun screenAnchorAheadOfViewer(): Pose? {
        // Until the viewer is in the seat the head is still being measured from somewhere else.
        if (viewerSeating?.isSettling != false) return null
        return screenAnchorAheadOf(scene.getViewerPose(), selectedFloatingDistance)
    }

    private fun isInRealRoom(): Boolean = selectedSurroundings == Surroundings.Passthrough

    private fun showsRoom(): Boolean = selectedSurroundings == Surroundings.Cinema && selectedSeat.showsRoom

    private fun showVideoPanel(layout: StereoLayout) {
        videoPanelLayout = layout
        videoPanelHasSwappedEyes = areEyesSwapped && layout in LAYOUTS_WITH_TWO_PICTURES
        videoPanelEntity = createPanelEntity(
            if (videoPanelHasSwappedEyes) layout.swappedEyesPanelId() else layout.videoPanelId(),
        )
    }

    private fun removeVideoPanel() {
        videoSurface = null
        val entity = videoPanelEntity ?: return
        videoPanelEntity = null
        entity.setComponent(Visible(false))
        mainHandler.postDelayed({ entity.destroy() }, VIDEO_PANEL_RELEASE_DELAY_MS)
    }

    private fun onVideoSurfaceReady(layout: StereoLayout, hasSwappedEyes: Boolean, surface: Surface) {
        // A panel that was replaced while it was still being built reports too late to matter.
        val isCurrentPanel = layout == videoPanelLayout && hasSwappedEyes == videoPanelHasSwappedEyes
        if (!isCurrentPanel || videoPanelEntity == null) return
        videoSurface = surface
        val preview = roomPreview ?: return
        val videoPath = preview.videoPath
        if (videoPath == null) {
            val frameSize = layout.largestFrameSizePx()
            val isPictureShown = preview.picturePath?.let { drawPicture(surface, frameSize, it) } ?: false
            if (!isPictureShown) drawGlowTestCard(surface, frameSize)
        } else {
            previewPlayer?.release()
            previewPlayer = playTestVideo(surface, videoPath)
        }
    }

    private fun startScreenGlow() {
        val glow = ScreenGlow(::sceneObjectOf)
        screenGlow = glow
        systemManager.registerSystem(
            ScreenGlowSystem(
                videoPanel = { videoPanelEntity },
                sceneObjectOf = ::sceneObjectOf,
                stereoLayout = { videoPanelLayout },
                isEnabled = { screenGlowEnabled && showsRoom() && videoSurface != null },
                sampleMipLevel = videoScreen.sampleMipLevel,
                layoutProbe = { layoutProbe },
                onColorChanged = glow::setColor,
            ),
        )
    }

    /** The rendered object of an entity, once the scene has finished building it. */
    private fun sceneObjectOf(entity: Entity): SceneObject? =
        systemManager.findSystem(SceneObjectSystem::class).getSceneObject(entity)
            ?.takeIf { it.isDone && !it.isCompletedExceptionally }
            ?.get()

    /** Only one of the two input systems is registered, depending on how the VR feature is set up. */
    private fun extendPointerReach() {
        systemManager.tryFindSystem(IsdkSystem::class)?.setScenePointerDistance(POINTER_REACH_METERS)
        systemManager.tryFindSystem(InputSystem::class)?.maxPointerDistance = POINTER_REACH_METERS
    }

    /** Panels start parked; [arrangeScene] brings out the ones in use. */
    private fun createPanelEntity(registrationId: Int): Entity =
        Entity.create(listOf(Panel(registrationId), Transform(Pose(PARKED_POSITION))))

    /**
     * The readable panel keeps the video in a texture the room light can sample. The direct one
     * hands the frames straight to the compositor, which is the sharper path when no glow is wanted.
     */
    private fun videoPanelRegistration(layout: StereoLayout): PanelRegistration {
        val frameSize = layout.largestFrameSizePx()
        val shape = QuadShapeOptions(SCREEN_WIDTH_METERS, SCREEN_HEIGHT_METERS)
        val display = PixelDisplayOptions(frameSize.width, frameSize.height)
        val stereoMode = layout.toStereoMode()
        if (!videoScreen.isReadable) {
            return VideoSurfacePanelRegistration(
                layout.videoPanelId(),
                { _, surface -> onVideoSurfaceReady(layout, hasSwappedEyes = false, surface) },
                { _ ->
                    MediaPanelSettings(
                        shape,
                        display,
                        MediaPanelRenderOptions(stereoMode = stereoMode, zIndex = VIDEO_LAYER_Z_INDEX),
                    )
                },
            )
        }
        return ReadableVideoSurfacePanelRegistration(
            layout.videoPanelId(),
            { _, surface -> onVideoSurfaceReady(layout, hasSwappedEyes = false, surface) },
            { _ ->
                ReadableMediaPanelSettings(
                    shape,
                    display,
                    ReadableMediaPanelRenderOptions(
                        mips = videoScreen.mipLevels,
                        stereoMode = stereoMode,
                        renderMode = if (videoScreen == VideoScreen.ReadableMesh) PanelRenderMode.Mesh() else PanelRenderMode.Layer(),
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
            { _, surface -> onVideoSurfaceReady(layout, hasSwappedEyes = true, surface) },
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
                width = SCREEN_WIDTH_METERS
                height = SCREEN_HEIGHT_METERS
                layoutWidthInDp = PANEL_LAYOUT_WIDTH_DP
                layoutHeightInDp = PANEL_LAYOUT_HEIGHT_DP
                layerConfig = LayerConfig()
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
                layerConfig = LayerConfig()
                // The app draws a veil instead of its background here, so the room shows through.
                enableTransparent = true
                includeGlass = false
            }
            activityClass = MainActivity::class.java
        }

    /** The button that shows and hides the room options while browsing. */
    private fun optionsButtonRegistration(): PanelRegistration =
        PanelRegistration(R.id.quest3d_options_button_panel) {
            config {
                themeResourceId = com.meta.spatial.toolkit.R.style.SpatialSDKTransparentTheme
                width = FLOATING_SCREEN_HEIGHT_METERS * OPTIONS_BUTTON_SIZE_PER_HEIGHT
                height = FLOATING_SCREEN_HEIGHT_METERS * OPTIONS_BUTTON_SIZE_PER_HEIGHT
                layoutWidthInDp = OPTIONS_BUTTON_LAYOUT_DP
                layoutHeightInDp = OPTIONS_BUTTON_LAYOUT_DP
                layerConfig = LayerConfig()
                enableTransparent = true
                includeGlass = false
            }
            composePanel {
                setContent { Quest3dOptionsButtonHost(isOpen = optionsAreOpen, onToggle = ::toggleOptions) }
            }
        }

    /** The room options, next to the app while browsing. */
    private fun optionsPanelRegistration(): PanelRegistration =
        PanelRegistration(R.id.quest3d_options_panel) {
            config {
                themeResourceId = com.meta.spatial.toolkit.R.style.SpatialSDKTransparentTheme
                width = FLOATING_SCREEN_HEIGHT_METERS * OPTIONS_PANEL_WIDTH_PER_HEIGHT
                height = FLOATING_SCREEN_HEIGHT_METERS
                layoutWidthInDp = OPTIONS_PANEL_LAYOUT_WIDTH_DP
                layoutHeightInDp = PANEL_LAYOUT_HEIGHT_DP
                layerConfig = LayerConfig()
                enableTransparent = true
                includeGlass = false
            }
            composePanel {
                setContent { Quest3dOptionsHost(roomOptionGroups) }
            }
        }
}

/** Beside the right edge of the floating screen, on the same plane. */
/** Beside the top right corner of the floating screen. */
private fun optionsButtonPose(floating: ScreenPlacement): Pose {
    val gap = floating.heightMeters * OPTIONS_PANEL_GAP_PER_HEIGHT
    val halfSize = floating.heightMeters * OPTIONS_BUTTON_SIZE_PER_HEIGHT / 2f
    return floating.overlayPose.movedLocally(
        Vector3(floating.widthMeters / 2f + gap + halfSize, floating.heightMeters / 2f - halfSize, 0f),
    )
}

/** Past the options button, as tall as the floating screen. */
private fun optionsPanelPose(floating: ScreenPlacement): Pose {
    val gap = floating.heightMeters * OPTIONS_PANEL_GAP_PER_HEIGHT
    val buttonSize = floating.heightMeters * OPTIONS_BUTTON_SIZE_PER_HEIGHT
    val halfWidth = floating.heightMeters * OPTIONS_PANEL_WIDTH_PER_HEIGHT / 2f
    return floating.overlayPose.movedLocally(
        Vector3(floating.widthMeters / 2f + gap + buttonSize + gap + halfWidth, 0f, 0f),
    )
}

/** How much the panels registered at the size of the large floating screen are stretched for this one. */
private fun ScreenPlacement.scaleOfRegisteredPanels(): Float = heightMeters / FLOATING_SCREEN_HEIGHT_METERS

/*
 * A panel only takes new dimensions while it is being built: afterwards it keeps the size it was
 * registered with. Panels are therefore stretched from that size instead of being resized.
 */

private fun Entity.placeOrPark(isShown: Boolean, pose: Pose, scale: Float) {
    if (isShown) {
        placeScaled(pose, scale, scale)
    } else {
        setComponents(Transform(Pose(PARKED_POSITION)), Visible(false))
    }
}

private fun Entity.placeScaled(pose: Pose, widthScale: Float, heightScale: Float) {
    setComponents(Transform(pose), Scale(Vector3(widthScale, heightScale, 1f)), Visible(true))
}

private fun widescreenOfWidth(widthMeters: Float): Vector2 = Vector2(widthMeters, widthMeters * 9f / 16f)

private const val NO_SELECTION = -1

/** Calls [onFrame] once per rendered frame. */
private class EveryFrameSystem(private val onFrame: () -> Unit) : SystemBase() {
    override fun execute() = onFrame()
}

private fun StereoLayout.videoPanelId(): Int =
    when (this) {
        StereoLayout.Mono -> R.id.quest3d_video_panel_mono
        StereoLayout.SideBySide -> R.id.quest3d_video_panel_side_by_side
        StereoLayout.OverUnder -> R.id.quest3d_video_panel_over_under
        StereoLayout.SideBySideFlat -> R.id.quest3d_video_panel_side_by_side_flat
        StereoLayout.OverUnderFlat -> R.id.quest3d_video_panel_over_under_flat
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
