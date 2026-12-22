package com.nuvio.app

import android.content.Context
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.poster.CustomPosterUrlStorage
import com.nuvio.app.core.storage.AppFileCache
import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.nuvio.app.core.sync.SyncClientIdentityStorage
import com.nuvio.app.core.ui.CardDepthStyleStorage
import com.nuvio.app.core.ui.PosterCardStyleStorage
import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.anilist.PlatformAniListAuthPersistence
import com.nuvio.app.features.anilist.PlatformAniListSyncStorage
import com.nuvio.app.features.audiosync.AudioSyncFallback
import com.nuvio.app.features.autosync.AutoSyncPreferencesAndroid
import com.nuvio.app.features.calendar.CalendarStorage
import com.nuvio.app.features.collection.CollectionMobileSettingsStorage
import com.nuvio.app.features.collection.CollectionStorage
import com.nuvio.app.features.debrid.DebridSettingsStorage
import com.nuvio.app.features.details.MetaScreenSettingsStorage
import com.nuvio.app.features.details.OmdbEpisodeRatingsStorage
import com.nuvio.app.features.details.OmdbSettingsStorage
import com.nuvio.app.features.details.SeasonViewModeStorage
import com.nuvio.app.features.discord.DiscordRpcStorage
import com.nuvio.app.features.downloads.DownloadNetworkGuard
import com.nuvio.app.features.downloads.DownloadsLiveStatusPlatform
import com.nuvio.app.features.downloads.DownloadsPlatformDownloader
import com.nuvio.app.features.downloads.DownloadsSettingsStorage
import com.nuvio.app.features.downloads.DownloadsStorage
import com.nuvio.app.features.downloads.DownloadsStoragePlatform
import com.nuvio.app.features.home.HomeCatalogSettingsStorage
import com.nuvio.app.features.library.LibraryDisplaySettingsStorage
import com.nuvio.app.features.library.LibraryReleaseScheduleStorage
import com.nuvio.app.features.library.LibraryStorage
import com.nuvio.app.features.livetv.LiveTvStorage
import com.nuvio.app.features.mdblist.MdbListSettingsStorage
import com.nuvio.app.features.mdblist.PlatformMdbListAuthPersistence
import com.nuvio.app.features.mdblist.PlatformMdbListSyncStorage
import com.nuvio.app.features.membership.MemberAssetStorage
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationPlatform
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationsStorage
import com.nuvio.app.features.p2p.P2pSettingsStorage
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.player.ExternalPlayerPlatform
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.player.PlayerTrackPreferenceStorage
import com.nuvio.app.features.player.SubtitleFileCache
import com.nuvio.app.features.plugins.PluginStorage
import com.nuvio.app.features.profiles.AvatarStorage
import com.nuvio.app.features.profiles.ProfilePinCacheStorage
import com.nuvio.app.features.profiles.ProfileStorage
import com.nuvio.app.features.publicmetadb.PlatformPublicMetaDbAuthPersistence
import com.nuvio.app.features.publicmetadb.PlatformPublicMetaDbSyncStorage
import com.nuvio.app.features.ratings.UserRatingsStorage
import com.nuvio.app.features.search.DiscoverSelectionStorage
import com.nuvio.app.features.search.SearchHistoryStorage
import com.nuvio.app.features.servers.ServerStorage
import com.nuvio.app.features.settings.ProfileTitleFactsStorage
import com.nuvio.app.features.simkl.SimklAuthStorage
import com.nuvio.app.features.simkl.SimklSyncStorage
import com.nuvio.app.features.streams.BingeGroupCacheStorage
import com.nuvio.app.features.streams.SmartStreamSettingsStorage
import com.nuvio.app.features.streams.StreamBadgeSettingsStorage
import com.nuvio.app.features.streams.StreamLinkCacheStorage
import com.nuvio.app.features.tmdb.TmdbSettingsStorage
import com.nuvio.app.features.trakt.TraktAuthStorage
import com.nuvio.app.features.trakt.TraktCommentsStorage
import com.nuvio.app.features.trakt.TraktLibraryStorage
import com.nuvio.app.features.trakt.TraktSettingsStorage
import com.nuvio.app.features.trakt.TraktSyncStorage
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.features.usenet.UsenetPlatform
import com.nuvio.app.features.watched.WatchedStorage
import com.nuvio.app.features.watching.domain.WatchedThresholdStorage
import com.nuvio.app.features.watchprogress.ContinueWatchingEnrichmentStorage
import com.nuvio.app.features.watchprogress.ContinueWatchingPreferencesStorage
import com.nuvio.app.features.watchprogress.ResumePromptStorage
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import com.nuvio.app.features.wetrakr.PlatformWeTrakrAuthPersistence
import com.nuvio.app.features.wetrakr.PlatformWeTrakrSyncStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Runs non-visual Android storage and platform subsystem initialization off the main thread,
 * started eagerly in [NuvioApplication.onCreate] so OpenXR / Quest3dActivity startup overlaps
 * with disk initialization instead of blocking [MainActivity.onCreate].
 */
object PlatformStorageBootstrap {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    @Volatile
    private var deferred: CompletableDeferred<Unit>? = null

    val isComplete: Boolean
        get() = deferred?.isCompleted == true

    fun ensureInitializedAsync(context: Context): Deferred<Unit> {
        deferred?.let { return it }
        val appContext = context.applicationContext
        val created = synchronized(lock) {
            deferred?.let { return it }
            CompletableDeferred<Unit>().also { deferred = it }
        }
        scope.launch {
            try {
                initializeAll(appContext)
                created.complete(Unit)
            } catch (error: Throwable) {
                synchronized(lock) {
                    if (deferred === created) deferred = null
                }
                created.completeExceptionally(error)
            }
        }
        return created
    }

    private fun initializeAll(appContext: Context) {
        com.nuvio.app.features.plugins.PluginScrapingStorage.initialize(appContext)
        com.nuvio.app.features.cloud.WebDavStorage.initialize(appContext)
        AutoSyncPreferencesAndroid.initialize(appContext)
        AudioSyncFallback.initialize(appContext)
        SyncClientIdentityStorage.initialize(appContext)
        AddonHttpClientProvider.initialize(appContext)
        AddonStorage.initialize(appContext)
        AuthStorage.initialize(appContext)
        ServerConfigurationStorage.initialize(appContext)
        LibraryStorage.initialize(appContext)
        LiveTvStorage.initialize(appContext)
        AppFileCache.initialize(appContext)
        WatchedStorage.initialize(appContext)
        MetaScreenSettingsStorage.initialize(appContext)
        com.nuvio.app.features.shuffle.EpisodeShuffleStorage.initialize(appContext)
        HomeCatalogSettingsStorage.initialize(appContext)
        PlayerSettingsStorage.initialize(appContext)
        com.nuvio.app.features.player.seekpreview.SeekPreviewAndroid.initialize(appContext)
        PlayerTrackPreferenceStorage.initialize(appContext)
        P2pSettingsStorage.initialize(appContext)
        P2pStreamingEngine.initialize(appContext)
        UsenetPlatform.initialize(appContext)
        ExternalPlayerPlatform.initialize(appContext)
        SubtitleFileCache.initialize(appContext)
        ProfileStorage.initialize(appContext)
        AvatarStorage.initialize(appContext)
        ProfilePinCacheStorage.initialize(appContext)
        MemberAssetStorage.initialize(appContext)
        DiscoverSelectionStorage.initialize(appContext)
        SearchHistoryStorage.initialize(appContext)
        SeasonViewModeStorage.initialize(appContext)
        PosterCardStyleStorage.initialize(appContext)
        CustomPosterUrlStorage.initialize(appContext)
        CardDepthStyleStorage.initialize(appContext)
        DebridSettingsStorage.initialize(appContext)
        TmdbSettingsStorage.initialize(appContext)
        OmdbEpisodeRatingsStorage.initialize(appContext)
        OmdbSettingsStorage.initialize(appContext)
        UserRatingsStorage.initialize(appContext)
        MdbListSettingsStorage.initialize(appContext)
        TraktAuthStorage.initialize(appContext)
        TraktCommentsStorage.initialize(appContext)
        TraktLibraryStorage.initialize(appContext)
        TraktSettingsStorage.initialize(appContext)
        TraktSyncStorage.initialize(appContext)
        PlatformMdbListAuthPersistence.initialize(appContext)
        ServerStorage.initialize(appContext)
        PlatformMdbListSyncStorage.initialize(appContext)
        PlatformAniListAuthPersistence.initialize(appContext)
        PlatformAniListSyncStorage.initialize(appContext)
        PlatformWeTrakrAuthPersistence.initialize(appContext)
        PlatformWeTrakrSyncStorage.initialize(appContext)
        PlatformPublicMetaDbAuthPersistence.initialize(appContext)
        PlatformPublicMetaDbSyncStorage.initialize(appContext)
        DiscordRpcStorage.initialize(appContext)
        SimklAuthStorage.initialize(appContext)
        SimklSyncStorage.initialize(appContext)
        LibraryDisplaySettingsStorage.initialize(appContext)
        LibraryReleaseScheduleStorage.initialize(appContext)
        ContinueWatchingPreferencesStorage.initialize(appContext)
        ResumePromptStorage.initialize(appContext)
        ContinueWatchingEnrichmentStorage.initialize(appContext)
        EpisodeReleaseNotificationsStorage.initialize(appContext)
        CalendarStorage.initialize(appContext)
        WatchProgressStorage.initialize(appContext)
        StreamLinkCacheStorage.initialize(appContext)
        SmartStreamSettingsStorage.initialize(appContext)
        WatchedThresholdStorage.initialize(appContext)
        StreamBadgeSettingsStorage.initialize(appContext)
        BingeGroupCacheStorage.initialize(appContext)
        ProfileTitleFactsStorage.initialize(appContext)
        PluginStorage.initialize(appContext)
        CollectionMobileSettingsStorage.initialize(appContext)
        CollectionStorage.initialize(appContext)
        DownloadsStorage.initialize(appContext)
        DownloadsStoragePlatform.initialize(appContext)
        DownloadsPlatformDownloader.initialize(appContext)
        DownloadsLiveStatusPlatform.initialize(appContext)
        DownloadsSettingsStorage.initialize(appContext)
        DownloadNetworkGuard.initialize(appContext)
        AndroidAppUpdaterPlatform.initialize(appContext)
        PlatformLocalAccountDataCleaner.initialize(appContext)
        EpisodeReleaseNotificationPlatform.initialize(appContext)
    }
}
