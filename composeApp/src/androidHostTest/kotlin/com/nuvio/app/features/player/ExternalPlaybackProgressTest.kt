package com.nuvio.app.features.player

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressCodec
import com.nuvio.app.features.watchprogress.WatchProgressPlaybackSession
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExternalPlaybackProgressTest {
    private val source = "https://example.com/movie.mkv"
    private fun session(profileId: Int = ProfileRepository.activeProfileId) = WatchProgressPlaybackSession(
        profileId = profileId, contentType = "movie", parentMetaId = "tt123", parentMetaType = "movie",
        videoId = "tt123", title = "Movie", lastSourceUrl = source,
    )

    @Before
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        clearPreferences()
        WatchProgressStorage.initialize(context)
        PlayerSettingsStorage.initialize(context)
        ExternalPlayerPlatform.initialize(context)
        WatchProgressRepository.clearLocalState()
        WatchedRepository.clearLocalState()
    }

    @After
    fun cleanup() {
        WatchProgressRepository.clearLocalState()
        WatchedRepository.clearLocalState()
        clearPreferences()
    }

    @Test
    fun infuseReturnWithoutDurationPersistsResumeWithoutMarkingWatched() = runBlocking {
        val result = infuseResult(positionSeconds = 1800, durationMs = null)
        recordExternalPlaybackProgress(result, fallbackSession = null)
        WatchProgressRepository.clearLocalState()
        val entry = assertNotNull(WatchProgressRepository.progressForVideo("tt123"))
        assertEquals(1_800_000L, entry.lastPositionMs)
        assertEquals(0L, entry.durationMs)
        assertFalse(entry.isCompleted)
        assertTrue(entry.isResumable)
    }

    @Test
    fun infuseUsesKnownDurationToRecognizeCompletion() = runBlocking {
        recordExternalPlaybackProgress(infuseResult(3300, 3_600_000L), fallbackSession = null)
        val entry = assertNotNull(WatchProgressRepository.progressForVideo("tt123"))
        assertTrue(entry.isCompleted)
        assertEquals(3_600_000L, entry.durationMs)
    }

    @Test
    fun infuseReturnIsSavedForItsOriginalProfile() = runBlocking {
        val original = session(profileId = 99)
        recordExternalPlaybackProgress(infuseResult(1800, null, original), fallbackSession = session())
        val entries = WatchProgressCodec.decodeEntries(assertNotNull(WatchProgressStorage.loadPayload(99)))
        assertEquals(1_800_000L, entries.single().lastPositionMs)
        assertTrue(WatchProgressRepository.uiState.value.entries.isEmpty())
    }

    @Test
    fun androidStillSendsResumePositionAndRecordsCompatiblePlayerResults() = runBlocking {
        val request = ExternalPlayerPlaybackRequest(sourceUrl = source, title = "Movie", resumePositionMs = 125_000L)
        val built = assertIs<ExternalPlayerIntentResult.Success>(ExternalPlayerPlatform.buildIntent(request, "android_system"))
        val intent = assertIs<Intent>(built.intent)
        assertEquals(125_000, intent.getIntExtra("position", 0))
        assertEquals(125_000, intent.getIntExtra("startfrom", 0))
        assertTrue(intent.getBooleanExtra("return_result", false))
        val returned = Intent().apply {
            putExtra("position", 1_800_000)
            putExtra("duration", 3_600_000)
            putExtra("end_by", "user")
        }
        val result = assertNotNull(ExternalPlayerActivityContract().parseResult(Activity.RESULT_OK, returned))
        recordExternalPlaybackProgress(
            ExternalPlaybackResult(result.positionMs, result.durationMs, result.endedByUser),
            fallbackSession = session(),
        )
        val entry = assertNotNull(WatchProgressRepository.progressForVideo("tt123"))
        assertEquals(1_800_000L, entry.lastPositionMs)
        assertEquals(3_600_000L, entry.durationMs)
        assertFalse(entry.isCompleted)
    }

    @Test
    fun mxPlayerCompletionWithoutPositionIsRecordedAsWatched() = runBlocking {
        // MX Player omits "position" and "duration" when playback runs to the end.
        val returned = Intent().apply { putExtra("end_by", "playback_completion") }
        val result = assertNotNull(ExternalPlayerActivityContract().parseResult(Activity.RESULT_OK, returned))
        assertFalse(result.endedByUser)
        recordExternalPlaybackProgress(
            ExternalPlaybackResult(result.positionMs, result.durationMs, result.endedByUser),
            fallbackSession = session(),
        )
        assertTrue(WatchedRepository.isWatched(id = "tt123", type = "movie"))
        assertNull(WatchProgressRepository.progressForVideo("tt123"))
    }

    @Test
    fun mxPlayerCompletionClearsEarlierResumeProgress() = runBlocking {
        recordExternalPlaybackProgress(ExternalPlaybackResult(1_080_000L, 3_600_000L, endedByUser = true), session())
        assertNotNull(WatchProgressRepository.progressForVideo("tt123"))
        recordExternalPlaybackProgress(ExternalPlaybackResult(0L, null, endedByUser = false), session())
        assertTrue(WatchedRepository.isWatched(id = "tt123", type = "movie"))
        assertNull(WatchProgressRepository.progressForVideo("tt123"))
    }

    @Test
    fun mxPlayerCompletionWithoutPositionIsDroppedOnErrorResult() {
        val returned = Intent().apply { putExtra("end_by", "playback_completion") }
        assertNull(ExternalPlayerActivityContract().parseResult(Activity.RESULT_FIRST_USER, returned))
    }

    @Test
    fun targetedPlayerFallsBackToGenericVideoMimeForHlsStreams() {
        val context = RuntimeEnvironment.getApplication()
        registerVideoPlayerActivity(context, packageName = "cn.vr4p.oculus4xvrplayerov", appLabel = "4XVR Video Player")

        val request = ExternalPlayerPlaybackRequest(
            sourceUrl = "https://cdn.example/live/master.m3u8",
            title = "Movie",
        )
        val built = assertIs<ExternalPlayerIntentResult.Success>(
            ExternalPlayerPlatform.buildIntent(request, "pkg:cn.vr4p.oculus4xvrplayerov"),
        )
        val intent = assertIs<Intent>(built.intent)
        assertEquals("cn.vr4p.oculus4xvrplayerov", intent.`package`)
        assertEquals("video/*", intent.type)
    }

    @Test
    fun systemPlayerFallsBackToGenericVideoMimeWhenSpecificTypeHasNoHandler() {
        val context = RuntimeEnvironment.getApplication()
        registerVideoPlayerActivity(context, packageName = "org.videolan.vlc", appLabel = "VLC")

        val request = ExternalPlayerPlaybackRequest(
            sourceUrl = "https://cdn.example/stream.mpd",
            title = "Movie",
        )
        val built = assertIs<ExternalPlayerIntentResult.Success>(
            ExternalPlayerPlatform.buildIntent(request, "android_system"),
        )
        val intent = assertIs<Intent>(built.intent)
        assertNull(intent.`package`)
        assertEquals("video/*", intent.type)
    }

    @Test
    fun subtitleExtrasPreserveExtensionAndOnlyGrantClipDataForContentUris() {
        val request = ExternalPlayerPlaybackRequest(
            sourceUrl = source,
            title = "Movie",
            subtitles = listOf(
                SubtitleInput(url = "content://com.nuvio.app.fileprovider/nuvio_subtitles/pt_Brazilian.vtt", name = "Brazilian", lang = "pt"),
                SubtitleInput(url = "https://subs.example/en.ass", name = "English", lang = "en"),
            ),
        )
        val built = assertIs<ExternalPlayerIntentResult.Success>(
            ExternalPlayerPlatform.buildIntent(request, "android_system"),
        )
        val intent = assertIs<Intent>(built.intent)
        val filenames = assertNotNull(intent.getStringArrayExtra("subs.filename"))
        assertContentEquals(arrayOf("pt_Brazilian.vtt", "en_English.ass"), filenames)
        val clipData = assertNotNull(intent.clipData)
        assertEquals(1, clipData.itemCount)
        assertEquals("content://com.nuvio.app.fileprovider/nuvio_subtitles/pt_Brazilian.vtt", clipData.getItemAt(0).uri.toString())
    }

    @Test
    fun headersFormatAdaptsForMxPlayerVsOtherPlayers() {
        val request = ExternalPlayerPlaybackRequest(
            sourceUrl = source,
            title = "Movie",
            sourceHeaders = linkedMapOf("User-Agent" to "Nuvio", "Referer" to "https://example.com"),
        )
        val mxBuilt = assertIs<ExternalPlayerIntentResult.Success>(
            ExternalPlayerPlatform.buildIntent(request, "pkg:com.mxtech.videoplayer.pro"),
        )
        val mxHeaders = assertNotNull(assertIs<Intent>(mxBuilt.intent).getStringArrayExtra("headers"))
        assertContentEquals(arrayOf("User-Agent", "Nuvio", "Referer", "https://example.com"), mxHeaders)

        val vlcBuilt = assertIs<ExternalPlayerIntentResult.Success>(
            ExternalPlayerPlatform.buildIntent(request, "pkg:org.videolan.vlc"),
        )
        val vlcHeaders = assertNotNull(assertIs<Intent>(vlcBuilt.intent).getStringArrayExtra("headers"))
        assertContentEquals(arrayOf("User-Agent: Nuvio", "Referer: https://example.com"), vlcHeaders)
    }

    private fun registerVideoPlayerActivity(context: Context, packageName: String, appLabel: String) {
        val shadowPm = shadowOf(context.packageManager)
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                this.packageName = packageName
                this.name = "$packageName.PlayerActivity"
                this.exported = true
                this.applicationInfo = ApplicationInfo().apply {
                    this.packageName = packageName
                    this.nonLocalizedLabel = appLabel
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addDataScheme("https")
            addDataScheme("http")
            addDataType("video/*")
        }
        shadowPm.addActivityIfNotPresent(android.content.ComponentName(packageName, "$packageName.PlayerActivity"))
        shadowPm.addIntentFilterForActivity(
            android.content.ComponentName(packageName, "$packageName.PlayerActivity"),
            filter,
        )
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(android.net.Uri.parse("https://cdn.example/live/master.m3u8"), "video/*")
                addCategory(Intent.CATEGORY_DEFAULT)
                setPackage(packageName)
            },
            resolveInfo,
        )
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(android.net.Uri.parse("https://cdn.example/stream.mpd"), "video/*")
                addCategory(Intent.CATEGORY_DEFAULT)
            },
            resolveInfo,
        )
    }

    private fun infuseResult(
        positionSeconds: Int,
        durationMs: Long?,
        playbackSession: WatchProgressPlaybackSession = session(),
    ): ExternalPlaybackResult {
        val callbacks = InfusePlaybackCallbacks(
            load = PlayerSettingsStorage::loadPendingExternalPlayback,
            save = PlayerSettingsStorage::savePendingExternalPlayback,
        )
        val launch = Url(callbacks.prepare(ExternalPlayerPlaybackRequest(
            sourceUrl = source, title = "Movie", playbackSession = playbackSession, durationMs = durationMs,
        )))
        callbacks.handleUrl("${launch.parameters["x-success"]}?lastPlayedUrl=${source.encodeURLParameter()}&position=$positionSeconds")
        return assertNotNull(callbacks.results.value?.playbackResult())
    }

    private fun clearPreferences() {
        val context = RuntimeEnvironment.getApplication()
        listOf("nuvio_watch_progress", "nuvio_player_settings").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}
