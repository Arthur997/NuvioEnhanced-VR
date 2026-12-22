package com.nuvio.app.features.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.external_player_android_system
import org.jetbrains.compose.resources.getString
import java.io.File
import java.net.URI

private const val AndroidSystemPlayerId = "android_system"
private const val AndroidPackagePlayerPrefix = "pkg:"
private val VideoProbeUris = listOf(
    "https://example.com/video.mp4",
    "http://example.com/video.mp4",
    "content://media/external/video/media/1",
)
private val MxPlayerPackages = setOf(
    "com.mxtech.videoplayer.ad",
    "com.mxtech.videoplayer.pro",
)

internal actual object ExternalPlayerPlatform {
    private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    actual fun defaultPlayerId(): String? = AndroidSystemPlayerId

    actual fun availablePlayers(): List<ExternalPlayerApp> {
        val systemDefault = ExternalPlayerApp(
            AndroidSystemPlayerId,
            runBlocking { getString(Res.string.external_player_android_system) },
        )
        val context = appContext ?: return listOf(systemDefault)
        return listOf(systemDefault) + installedVideoPlayers(context)
    }

    private fun installedVideoPlayers(context: Context): List<ExternalPlayerApp> {
        val packageManager = context.packageManager
        val ownPackage = context.packageName
        val found = linkedMapOf<String, String>()
        val probeIntents = VideoProbeUris.map { probe ->
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(probe), "video/*")
                addCategory(Intent.CATEGORY_DEFAULT)
            }
        } + Intent(Intent.ACTION_VIEW).apply {
            type = "video/*"
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        probeIntents.forEach { probeIntent ->
            val resolved = runCatching { packageManager.queryVideoActivities(probeIntent) }.getOrDefault(emptyList())
            resolved.forEach { info ->
                val activityInfo = info.activityInfo ?: return@forEach
                if (!activityInfo.exported) return@forEach
                val packageName = activityInfo.packageName ?: return@forEach
                if (packageName == ownPackage || packageName == "android" || packageName in found) return@forEach
                val appLabel = runCatching {
                    activityInfo.applicationInfo?.let { packageManager.getApplicationLabel(it).toString() }
                }.getOrNull()?.takeIf(String::isNotBlank)
                val activityLabel = runCatching { info.loadLabel(packageManager).toString() }
                    .getOrNull()?.takeIf(String::isNotBlank)
                found[packageName] = appLabel ?: activityLabel ?: packageName
            }
        }
        return found.entries
            .sortedBy { it.value.lowercase() }
            .map { (packageName, label) -> ExternalPlayerApp("$AndroidPackagePlayerPrefix$packageName", label) }
    }

    private fun PackageManager.queryVideoActivities(intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }

    private fun Intent.resolveForPlayer(
        context: Context,
        uri: Uri,
        playerId: String?,
    ): Intent {
        val packageManager = context.packageManager
        val packageName = playerId?.removePrefix(AndroidPackagePlayerPrefix)
            ?.takeIf { playerId.startsWith(AndroidPackagePlayerPrefix) && it.isNotBlank() }

        fun canHandle(candidate: Intent): Boolean =
            runCatching { packageManager.queryVideoActivities(candidate).isNotEmpty() }.getOrDefault(false)

        if (packageName != null) {
            val withExactMime = Intent(this).setPackage(packageName)
            if (canHandle(withExactMime)) return withExactMime

            if (type != "video/*") {
                val withGenericVideoMime = Intent(this).setPackage(packageName).apply {
                    setDataAndType(uri, "video/*")
                }
                if (canHandle(withGenericVideoMime)) return withGenericVideoMime
            }

            // Some VR players (and web-capable players) only match ACTION_VIEW on http/https without a MIME type.
            val withoutMime = Intent(this).setPackage(packageName).apply {
                setDataAndType(uri, null)
            }
            if (canHandle(withoutMime)) return withoutMime
        }

        if (canHandle(this)) return this
        if (type != "video/*") {
            val genericFallback = Intent(this).apply {
                setDataAndType(uri, "video/*")
            }
            if (canHandle(genericFallback)) return genericFallback
        }
        return this
    }

    actual fun open(
        request: ExternalPlayerPlaybackRequest,
        playerId: String?,
    ): ExternalPlayerOpenResult {
        val context = appContext ?: return ExternalPlayerOpenResult.Failed
        val uri = request.sourceUrl.toExternalPlaybackUri(context)
            ?: return ExternalPlayerOpenResult.Failed
        val intent = buildExternalPlayerIntent(context, request, uri, playerId)
            .resolveForPlayer(context, uri, playerId)
            .apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        return try {
            context.startActivity(intent)
            ExternalPlayerOpenResult.Opened
        } catch (_: ActivityNotFoundException) {
            ExternalPlayerOpenResult.NoPlayerAvailable
        } catch (_: Throwable) {
            ExternalPlayerOpenResult.Failed
        }
    }

    actual fun buildIntent(
        request: ExternalPlayerPlaybackRequest,
        playerId: String?,
    ): ExternalPlayerIntentResult {
        val context = appContext ?: return ExternalPlayerIntentResult.Failed
        val uri = request.sourceUrl.toExternalPlaybackUri(context)
            ?: return ExternalPlayerIntentResult.Failed
        val intent = buildExternalPlayerIntent(context, request, uri, playerId)
            .resolveForPlayer(context, uri, playerId)
        return ExternalPlayerIntentResult.Success(intent)
    }

    private fun buildExternalPlayerIntent(
        context: Context,
        request: ExternalPlayerPlaybackRequest,
        uri: Uri,
        playerId: String?,
    ): Intent = Intent(Intent.ACTION_VIEW).apply {
        val targetPackage = playerId?.removePrefix(AndroidPackagePlayerPrefix)
            ?.takeIf { playerId.startsWith(AndroidPackagePlayerPrefix) }
        setDataAndType(uri, request.sourceUrl.videoMimeType())
        addCategory(Intent.CATEGORY_DEFAULT)
        if (uri.scheme.equals("content", ignoreCase = true)) {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        // Title extras
        val displayTitle = request.buildPlayerTitle(includeEpisodeTitle = true)
        putExtra(Intent.EXTRA_TITLE, displayTitle)
        putExtra("title", displayTitle)
        putExtra("forcename", displayTitle) // Vimu Player

        // Resume position extras
        if (request.resumePositionMs > 0L) {
            putExtra("position", request.resumePositionMs.toInt())   // MX Player / Just Player / mpv
            putExtra("startfrom", request.resumePositionMs.toInt()) // Vimu Player
            putExtra("forceresume", true)                           // Vimu: enable resume for network streams
            putExtra("from_start", false)                           // VLC: don't force start from beginning
        }

        // Request that the player returns result with position/duration.
        // Required by MX Player; harmless for other players.
        putExtra("return_result", true)

        // Episode/movie skip segments; the receiving player controls their handling.
        // Players that don't understand this extra simply ignore it.
        request.skipSegmentsJson?.let { putExtra("skip_segments", it) }

        // Headers
        if (request.sourceHeaders.isNotEmpty()) {
            val headerArray = if (targetPackage in MxPlayerPackages) {
                // MX Player expects alternating [key, value, key, value] pairs.
                request.sourceHeaders.entries
                    .flatMap { listOf(it.key, it.value) }
                    .toTypedArray()
            } else {
                request.sourceHeaders.entries
                    .map { "${it.key}: ${it.value}" }
                    .toTypedArray()
            }
            putExtra("headers", headerArray)
        }

        // Subtitle extras
        val subtitles = request.subtitles
        if (!subtitles.isNullOrEmpty()) {
            val subtitleUris = subtitles.map { Uri.parse(it.url) }.toTypedArray()
            val subtitleNames = subtitles.map { it.name }.toTypedArray()
            val subtitleFilenames = subtitles.map { sub ->
                val ext = subtitleExtension(sub.url)
                "${sub.lang}_${sub.name}.$ext"
            }.toTypedArray()

            // Grant read permission for content:// URIs via ClipData.
            // FLAG_GRANT_READ_URI_PERMISSION only covers intent.data, not extras.
            // Adding all content:// URIs (and the video URI if content://) to ClipData ensures
            // the receiving player gets read access to all of them.
            val grantUris = buildList {
                if (uri.scheme.equals("content", ignoreCase = true)) add(uri)
                subtitleUris.filterTo(this) { it.scheme.equals("content", ignoreCase = true) }
            }
            if (grantUris.isNotEmpty()) {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val clipData = android.content.ClipData(
                    "subtitles",
                    arrayOf("application/x-subrip", "text/vtt"),
                    android.content.ClipData.Item(grantUris.first()),
                )
                grantUris.drop(1).forEach { grantUri ->
                    clipData.addItem(android.content.ClipData.Item(grantUri))
                }
                setClipData(clipData)
            }

            // MX Player / mpv-android / Nova
            putExtra("subs", subtitleUris)
            putExtra("subs.name", subtitleNames)
            putExtra("subs.filename", subtitleFilenames)
            putExtra("subs.enable", arrayOf(subtitleUris.first()))

            // Just Player
            putExtra("subtitle_uri", subtitleUris)
            putExtra("subtitle_name", subtitleNames)

            // VLC (single subtitle — use first one)
            putExtra("subtitles_location", subtitleUris.first())

            // Vimu Player
            putExtra("forcedsrt", subtitles.first().url)
        }
    }

    private fun subtitleExtension(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".vtt") -> "vtt"
            path.endsWith(".ass") -> "ass"
            path.endsWith(".ssa") -> "ssa"
            path.endsWith(".ttml") -> "ttml"
            path.endsWith(".dfxp") -> "dfxp"
            else -> "srt"
        }
    }

    private fun String.toExternalPlaybackUri(context: Context): Uri? {
        val trimmed = trim()
        if (trimmed.isBlank()) return null
        if (!trimmed.startsWith("file:", ignoreCase = true)) {
            return Uri.parse(trimmed)
        }

        val localFile = runCatching { File(URI(trimmed)) }.getOrNull() ?: return Uri.parse(trimmed)
        return runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                localFile,
            )
        }.getOrNull()
    }
}

private fun String.videoMimeType(): String {
    val normalized = substringBefore('?').substringBefore('#').lowercase()
    return when {
        normalized.endsWith(".m3u8") -> "application/x-mpegURL"
        normalized.endsWith(".mpd") -> "application/dash+xml"
        normalized.endsWith(".mkv") -> "video/x-matroska"
        normalized.endsWith(".webm") -> "video/webm"
        normalized.endsWith(".avi") -> "video/x-msvideo"
        normalized.endsWith(".mov") -> "video/quicktime"
        else -> "video/*"
    }
}
