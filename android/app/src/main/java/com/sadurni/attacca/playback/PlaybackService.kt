package com.sadurni.attacca.playback

import com.google.common.collect.ImmutableList
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.LibraryResult
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.Context
import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import android.os.Bundle
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.sadurni.attacca.R
import com.sadurni.attacca.analysis.AnalysisManager
import com.sadurni.attacca.app
import com.sadurni.attacca.library.ListLoader
import com.sadurni.attacca.library.ListSource
import com.sadurni.attacca.library.MediaItems
import com.sadurni.attacca.settings.OutputDevice
import com.sadurni.attacca.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Playback service. A [MediaLibraryService] rather than a plain session service so the system can
 * offer playback resumption: "play" from headphones or a car with the app closed restarts it, and
 * [MediaLibrarySession.Callback.onPlaybackResumption] decides what to play.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {

    private var session: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer
    private lateinit var analysis: AnalysisManager
    private lateinit var tails: CrossfadeTails
    private lateinit var listeningTracker: ListeningTracker
    private lateinit var focusKeeper: AudioFocusKeeper
    private lateinit var shake: ShakeDetector
    private var closing = false

    /** Set when the user closed everything; a restart by the system then stays closed. */
    private var closedByUser: Boolean
        get() = getSharedPreferences("service", MODE_PRIVATE).getBoolean("closed_by_user", false)
        set(value) = getSharedPreferences("service", MODE_PRIVATE).edit().putBoolean("closed_by_user", value).commit().let { }
    private lateinit var fading: FadingPlayer
    private lateinit var extras: PlaybackExtras
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    /** Tracks that could not be played one after another (see onPlayerError), so a list of only missing files ends. */
    private var failedInARow = 0

    /** A track's storage is being waited for (see onPlayerError). */
    private var waitingStorage = false

    /** The list the player's items belong to (resume points are saved under it). */
    private var itemsSource: ListSource? = null

    /**
     * The current list changed and its items have not reached the player yet: until they do,
     * the player still holds the previous list and nothing is saved.
     */
    private var awaitingItems = false
    private var pendingSource: ListSource? = null

    /** A device's list is being loaded on connection; its rule must not change meanwhile. */
    private var switchingList = false

    /** When the current output device became current. */
    private var deviceSince = 0L

    private val periodicSave = object : Runnable {
        override fun run() {
            saveQueue()
            handler.postDelayed(this, SAVE_INTERVAL_MS)
        }
    }

    /** Keeps other apps' effects off Attacca's audio session (see [SystemEffects]). */
    private val effectGuard = SessionEffectGuard()

    override fun onCreate() {
        super.onCreate()
        com.sadurni.attacca.ui.art.ArtNow.alive = true
        // The lock screen's picture follows its setting: set from the track playing, or given back.
        scope.launch {
            app.settings.ui.map { it.lockWallpaper }.distinctUntilChanged().drop(1).collect { mode ->
                if (mode == LockWallpaper.Mode.OFF) {
                    kotlinx.coroutines.withContext(com.sadurni.attacca.Background.dispatcher) { LockWallpaper.clear(this@PlaybackService) }
                } else {
                    updateWidget()
                }
            }
        }
        // No library scan here: the system also creates this service by itself (at boot, for the
        // resume card, when a device connects) and then freezes the process, which left the scan's
        // notification stuck. It starts with the app or once something plays.
        val engine = app.dspEngine
        com.sadurni.attacca.dsp.TransitionLog.file = java.io.File(com.sadurni.attacca.library.UserLists.directory, "attacca-transitions.txt")

        player = ExoPlayer.Builder(this, AttaccaRenderersFactory(this, engine) { app.settings.audioBufferMs })
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(this, RepeatSkippingExtractorsFactory()))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                // Audio focus as set by the user (AudioFocusKeeper), not the player's own.
                /* handleAudioFocus= */ false,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .experimentalSetDynamicSchedulingEnabled(app.settings.playback.value.efficientScheduling)
            .build()

        if (app.settings.playback.value.guardEffects) {
            effectGuard.attach(player.audioSessionId)
            player.addListener(object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) = effectGuard.attach(audioSessionId)
            })
        }

        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long,
            ) {
                if (!player.isPlaying) return
                // The output also runs dry at the very end of the list; that is no dropout.
                if (!player.hasNextMediaItem() && player.duration - player.currentPosition < END_OF_LIST_MARGIN_MS) return
                android.util.Log.w(TAG, "dropout: $bufferSizeMs ms buffer, fed $elapsedSinceLastFeedMs ms ago")
                com.sadurni.attacca.dsp.TransitionLog.note("DROPOUT  at ${player.currentPosition / 1000} s of “${com.sadurni.attacca.dsp.TransitionLog.nameOf(player.currentMediaItem?.mediaId)}”: $bufferSizeMs ms buffer, fed $elapsedSinceLastFeedMs ms ago")
                app.settings.recordDropout()
            }
        })

        player.addListener(object : Player.Listener {
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = saveQueue()

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                engine.isPlaying = isPlaying
                publishArt()
                updateShake()
                // Playing keeps the service in the foreground, so a scan can run without being frozen.
                if (isPlaying) app.scheduleStartupScan()
                if (isPlaying) app.backUpIfDue()
                NowPlayingWidget.updatePlaying(this@PlaybackService, isPlaying, player.currentPosition)
                updateWidgetScene(isPlaying)
                if (isPlaying) closedByUser = false
                handler.removeCallbacks(periodicSave)
                if (isPlaying) handler.postDelayed(periodicSave, SAVE_INTERVAL_MS) else saveQueue()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // The one before played to its end: its painting is the wallpaper's once the app closes.
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) artSong?.let { com.sadurni.attacca.ui.art.ArtNow.finished(this@PlaybackService, it) }
                publishArt()
                saveQueue()
                refreshFavorite()
            }

            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) = updateWidget()

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                publishArt()
                // A seek: the widget's time counts on from the new place.
                if (reason == Player.DISCONTINUITY_REASON_SEEK) NowPlayingWidget.updatePlaying(this@PlaybackService, player.isPlaying, player.currentPosition)
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
                if (awaitingItems || pendingSource != null) {
                    // The new list's items have arrived.
                    awaitingItems = false
                    handler.removeCallbacks(stopAwaitingItems)
                    itemsSource = pendingSource
                    pendingSource = null
                }
                saveQueue()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) saveQueue()
                // The last one played to its end too.
                if (playbackState == Player.STATE_ENDED) artSong?.let { com.sadurni.attacca.ui.art.ArtNow.finished(this@PlaybackService, it) }
                if (playbackState == Player.STATE_READY) failedInARow = 0
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // A file that is missing or cannot be read (a list from another device, a deleted
                // file): on to the next one rather than stopping. Output errors are not the file's.
                android.util.Log.w(TAG, "cannot play ${player.currentMediaItem?.mediaId}: ${error.errorCodeName}")
                if (error.errorCode !in SKIPPABLE_ERRORS) return
                // Its storage is not there (yet): wait for it rather than skip the whole list.
                val id = player.currentMediaItem?.mediaId
                if (id != null && com.sadurni.attacca.library.AudioFiles.onAbsentStorage(id)) {
                    if (waitingStorage) return
                    waitingStorage = true
                    val play = player.playWhenReady
                    scope.launch {
                        com.sadurni.attacca.library.AudioFiles.awaitStorage(listOf(id))
                        waitingStorage = false
                        if (player.currentMediaItem?.mediaId == id && player.playerError != null) {
                            player.prepare()
                            player.playWhenReady = play
                        }
                    }
                    return
                }
                // The file is there but cannot be played: damaged.
                if (id != null && java.io.File(id).isFile) {
                    com.sadurni.attacca.library.DamagedTracks.report(id, com.sadurni.attacca.library.DamagedTracks.Kind.PLAY_ERROR)
                }
                if (!player.hasNextMediaItem() || failedInARow >= player.mediaItemCount) {
                    failedInARow = 0
                    // On the road the music goes on with a song chosen now.
                    if (!player.hasNextMediaItem()) extras.roadNow()
                    return
                }
                failedInARow++
                val play = player.playWhenReady
                player.seekToNextMediaItem()
                player.prepare()
                player.playWhenReady = play
            }
        })

        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            player.addAnalyticsListener(androidx.media3.exoplayer.util.EventLogger())
        }

        fading = FadingPlayer(
            player,
            fadeMs = { app.settings.playback.value.fadeMs },
            rewind = { app.settings.playback.value.let { it.rewindAfterPauseS to it.rewindSeconds } },
            pauseStore = getSharedPreferences("service", MODE_PRIVATE),
            // The blend's audio is decoded at normal speed and pitch: none when changed.
            skipCrossfade = SkipCrossfade(this, player, engine, scope) {
                if (player.playbackParameters.speed == 1f && player.playbackParameters.pitch == 1f) app.settings.playback.value.skipCrossfadeMs else 0
            },
        )
        extras = PlaybackExtras(app, player, fading, scope)
        extras.start()
        // Next on the last song of a road list: the road's next chosen then.
        fading.onNoNext = { extras.roadNow() }
        fading.nextAlways = { extras.roadGoesOn() }
        focusKeeper = AudioFocusKeeper(this, player, { app.settings.playback.value.focusDuck }, { app.settings.playback.value.focusResume })
        focusKeeper.start()
        app.extras.value = extras
        // Shaking the phone while music plays starts a random list.
        shake = ShakeDetector(this) {
            com.sadurni.attacca.chain.RandomList.request(app, player.currentMediaItem?.mediaId, extras::playNewList)
        }
        scope.launch { app.settings.chain.collect { updateShake() } }

        analysis = AnalysisManager(
            player, app.analysisDb, extras.effectiveTrim, extras.crossfadeRule, scope, app.analysisResults, engine,
            blendToNext = { plan -> fading.blendToNext(plan) },
            blendPlanned = { ms -> fading.blendPlanned(ms) },
            blendEarlyMs = { fading.blendEarlyMs() },
        )
        analysis.start()
        tails = CrossfadeTails(player, app.dspEngine, scope)
        tails.start()
        listeningTracker = ListeningTracker(player, handler, { recordListen(it, played = true) }, { recordListen(it, played = false) })
        listeningTracker.start()

        app.beforeListChange = ::onListChanging
        app.onListAdopted = { source ->
            // Only once the items are the list's own; a list change in progress decides itself.
            if (!awaitingItems) {
                itemsSource = source
                saveQueue()
            }
        }
        app.onListDropped = { source ->
            // The deleted list must not come back as the device's list or with a resume point.
            if (itemsSource?.key == source.key) {
                itemsSource = null
                saveQueue()
            }
        }
        restoreQueue()

        scope.launch {
            app.outputMonitor.connected.collect(::onDeviceConnected)
        }
        scope.launch {
            var lastKey: String? = null
            app.outputMonitor.current.collect { device ->
                if (device?.key != lastKey) deviceSince = SystemClock.elapsedRealtime()
                lastKey = device?.key
            }
        }
        scope.launch { app.shutdownRequests.collect { closeCompletely() } }

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val closeButton = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(R.drawable.ic_close)
            .setDisplayName(getString(R.string.action_close))
            .setSessionCommand(CLOSE_COMMAND)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
        this.closeButton = closeButton
        session = MediaLibrarySession.Builder(this, fading, SessionCallback())
            .setSessionActivity(openApp)
            .setMediaButtonPreferences(mediaButtons())
            .build()
        // The favorite button shows whether the track is one; the buttons follow the setting.
        refreshFavorite()
        scope.launch { app.favoritesChanged.collect { refreshFavorite() } }
        scope.launch {
            app.settings.playback.collect { if (it.carButtons != shownCarButtons) updateMediaButtons() }
        }

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply {
                setSmallIcon(R.drawable.ic_notification)
            },
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    /** A track counted as played or skipped: into the statistics and, if wanted, the listening log. */
    private fun recordListen(listen: Listen, played: Boolean) {
        if (listen.mediaId.contains("://")) return
        val log = app.settings.playback.value.listenLog
        // The app's scope: a write started while closing must still finish.
        app.appScope.launch(com.sadurni.attacca.Background.dispatcher) {
            runCatching {
                if (played) app.listening.recordPlay(listen.mediaId, listen.startedAtMs) else app.listening.recordSkip(listen.mediaId, System.currentTimeMillis())
            }.onFailure { android.util.Log.w(TAG, "listening statistics", it) }
            if (log) {
                runCatching { com.sadurni.attacca.library.ListenLog.append(listen, played, com.sadurni.attacca.BuildConfig.VERSION_NAME) }
                    .onFailure { android.util.Log.w(TAG, "listening log", it) }
            }
        }
    }

    /** The song playing, as the wallpaper would paint it again (kept when it changes). */
    private var artSong: com.sadurni.attacca.ui.art.ArtNow.Song? = null

    /** What plays and where, for Art-tacca painting the wallpaper. */
    private fun publishArt() {
        val item = player.currentMediaItem
        val title = item?.let { MediaItems.displayTitle(it, player.mediaMetadata) }
        val start = item?.let { com.sadurni.attacca.library.MediaItems.clipStartMs(it) } ?: 0L
        val end = item?.let { com.sadurni.attacca.library.MediaItems.clipEndMs(it) }
        com.sadurni.attacca.ui.art.ArtNow.publish(item?.mediaId, player.currentPosition, player.isPlaying, start, end, title)
        if (item != null) {
            // (Its length: the clip's end, else the file's as the player knows it.)
            val length = end ?: player.duration.takeIf { it > 0 }?.let { start + it } ?: 0L
            val song = com.sadurni.attacca.ui.art.ArtNow.Song(item.mediaId, title, start, length)
            if (song.id != artSong?.id || song.clipEndMs != artSong?.clipEndMs || song.title != artSong?.title) {
                artSong = song
                com.sadurni.attacca.ui.art.ArtNow.playingNow(this, song)
            }
        }
    }

    /** The home-screen widget: the playing track's title, artist, album, cover, what comes next, the list and the time. */
    private fun updateWidget() {
        val item = player.currentMediaItem ?: return
        val metadata = player.mediaMetadata
        val title = MediaItems.displayTitle(item, metadata)
        val nextIndex = player.nextMediaItemIndex
        val next = if (nextIndex != androidx.media3.common.C.INDEX_UNSET && nextIndex != player.currentMediaItemIndex) {
            player.getMediaItemAt(nextIndex).let { MediaItems.displayTitle(it, it.mediaMetadata) }
        } else {
            null
        }
        val info = NowPlayingWidget.Info(
            title = title,
            artist = metadata.artist?.toString(),
            album = metadata.albumTitle?.toString(),
            next = next,
            list = app.currentListName.value.ifBlank { null },
            playing = player.isPlaying,
            positionMs = player.currentPosition,
            durationMs = player.duration.takeIf { it > 0 } ?: 0L,
            mediaId = item.mediaId,
            favorite = favorite,
        )
        val data = metadata.artworkData
        val file = metadata.artworkUri?.takeIf { it.scheme == "file" }?.path?.let { java.io.File(it) }
        scope.launch(com.sadurni.attacca.Background.dispatcher) {
            val art = com.sadurni.attacca.ui.theme.ArtworkLoader.decode(data, file, maxSize = WIDGET_ART_PX)
            widgetArt = art
            NowPlayingWidget.update(this@PlaybackService, info, art)
            renderWidgetScene()
            // The lock screen's picture from this track, when chosen.
            val lockMode = app.settings.ui.value.lockWallpaper
            if (lockMode != LockWallpaper.Mode.OFF) {
                LockWallpaper.apply(this@PlaybackService, lockMode, item.mediaId, title, info.artist, info.album, info.positionMs, art)
            }
        }
    }

    /** The playing track's cover as the widget has it (also painted in the landscape). */
    @Volatile private var widgetArt: android.graphics.Bitmap? = null

    private var sceneJob: kotlinx.coroutines.Job? = null

    /** While playing, a new still of the landscape for the large widget now and then (only with such a widget placed). */
    private fun updateWidgetScene(playing: Boolean) {
        sceneJob?.cancel()
        if (!playing) return
        sceneJob = scope.launch {
            while (true) {
                kotlinx.coroutines.delay(WIDGET_SCENE_MS)
                renderWidgetScene()
            }
        }
    }

    private suspend fun renderWidgetScene() {
        if (!NowPlayingWidget.wantsScene(this)) return
        val (id, position) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            (player.currentMediaItem?.mediaId to player.currentPosition)
        }
        if (id == null || id.contains("://")) return
        val metadata = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { player.mediaMetadata }
        val (w, h) = NowPlayingWidget.sceneSize(this)
        val still = kotlinx.coroutines.withContext(com.sadurni.attacca.Background.dispatcher) {
            OramaStill.render(this@PlaybackService, id, metadata.title?.toString(), metadata.artist?.toString(), metadata.albumTitle?.toString(), null, position, widgetArt, w, h)
        }
        if (still != null) NowPlayingWidget.updateScene(this, still, id)
    }

    /** Listens for a shake only while music plays and shaking is on. */
    private fun updateShake() {
        if (!::shake.isInitialized) return
        val chain = app.settings.chain.value
        if (chain.randomShake && player.isPlaying) shake.start(chain.shakeKind, chain.shakeStrength) else shake.stop()
    }

    override fun onDestroy() {
        // The app closed: the wallpaper turns to the last painting finished.
        com.sadurni.attacca.ui.art.ArtNow.alive = false
        com.sadurni.attacca.ui.art.ArtNow.publish(null, 0L, false, 0L, null)
        NowPlayingWidget.updatePlaying(this, false)
        effectGuard.release()
        if (::focusKeeper.isInitialized) focusKeeper.stop()
        if (::shake.isInitialized) shake.stop()
        handler.removeCallbacks(periodicSave)
        handler.removeCallbacks(tvOramaTick)
        handler.removeCallbacks(tvWorldTick)
        tvDrawer?.shutdownNow()
        tvArt?.close()
        tvArt = null
        handler.removeCallbacks(stopAwaitingItems)
        // When closing, all this already happened before the player was released.
        if (!closing) {
            saveQueue()
            listeningTracker.stop()
            analysis.stop()
            tails.stop()
            extras.stop()
        }
        app.extras.value = null
        app.beforeListChange = null
        app.onListAdopted = null
        app.onListDropped = null
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
        if (closing) {
            getSystemService(android.app.NotificationManager::class.java).cancelAll()
            // Give the activity a moment to finish, then end the process.
            val main = Handler(Looper.getMainLooper())
            val since = android.os.SystemClock.elapsedRealtime()
            main.postDelayed(object : Runnable {
                override fun run() {
                    val waited = android.os.SystemClock.elapsedRealtime() - since
                    if (waited > CLOSE_DELAY_MS * 2 && app.extras.value != null) return // Opened again meanwhile.
                    // A drive just ended is still being kept: a little longer.
                    if (app.road.finishing && waited < CLOSE_WAIT_MS) main.postDelayed(this, CLOSE_DELAY_MS)
                    else android.os.Process.killProcess(android.os.Process.myPid())
                }
            }, CLOSE_DELAY_MS)
        }
    }

    /**
     * Opening the player: the list the current output device continues (the phone speaker when
     * nothing is connected), if it has one; otherwise the saved queue. Not played automatically.
     */
    private fun restoreQueue() {
        val saved = app.queueStore.load()?.takeIf { it.locations.isNotEmpty() }
        // Right after the phone restarts the system may start the player before the memory card
        // with the music is mounted: lists loaded then had no covers and would not play until the
        // app was killed. Wait for it first (the music folder and the saved track).
        val needed = listOfNotNull(app.settings.musicFolder?.let { "$it/." }, saved?.locations?.getOrNull(saved.index))
        if (needed.any(com.sadurni.attacca.library.AudioFiles::onAbsentStorage)) {
            scope.launch {
                val waited = com.sadurni.attacca.library.AudioFiles.awaitStorage(needed)
                com.sadurni.attacca.ExitLog.note(this@PlaybackService, "music storage not ready at start: waited ${waited / 1000} s")
                if (player.mediaItemCount == 0) restoreQueue(saved)
            }
            return
        }
        restoreQueue(saved)
    }

    private fun restoreQueue(found: SavedQueue?) {
        app.outputMonitor.refresh()
        var saved = found
        // Lists deleted while something still referred to them: those references go now.
        val rule = app.settings.profiles.state.value.rule(app.outputMonitor.current.value?.key)
        if (listOfNotNull(rule?.resumeList, saved?.source).distinctBy { it.key }.count(::forgetIfDeleted) > 0) {
            saved = app.queueStore.load()
        }
        val here = app.outputMonitor.current.value?.key
        val deviceList = app.settings.profiles.state.value.rule(here)?.resumeList
        // What was playing when the app was left, on this same device, goes on (another list chosen
        // since, a list made on the spot…): the device's list is for coming to it from another one.
        val sameDevice = saved != null && saved.device != null && saved.device == here
        if (deviceList != null && deviceList.key != saved?.source?.key && sameDevice) {
            com.sadurni.attacca.ExitLog.note(this, "device's list (${deviceList.name}) not taken up at start: the saved queue was playing on this device")
        }
        if (deviceList != null && deviceList.key != saved?.source?.key && !sameDevice) {
            app.setCurrentList(deviceList.name, deviceList)
            scope.launch {
                val loaded = loadWithResumePoint(deviceList)
                // A controller may have started something else meanwhile.
                if (player.mediaItemCount > 0 || app.currentListSource.value?.key != deviceList.key) return@launch
                if (loaded == null) {
                    // The device's list is gone or empty: keep the saved queue.
                    saved?.let(::restoreSaved)
                    return@launch
                }
                player.setMediaItems(loaded.mediaItems, loaded.startIndex, loaded.startPositionMs)
                player.prepare()
                com.sadurni.attacca.ExitLog.note(this@PlaybackService, "device's list taken up at start (${deviceList.name}): track ${loaded.startIndex + 1} of ${loaded.mediaItems.size} at ${loaded.startPositionMs / 1000} s")
            }
            return
        }
        restoreSaved(saved ?: return)
    }

    private fun restoreSaved(saved: SavedQueue) {
        app.setCurrentList(saved.listName, saved.source)
        scope.launch {
            val items = withContext(Dispatchers.IO) { analysis.withCachedTrims(saved.toMediaItems()) }
            // A controller may have started something else meanwhile.
            if (player.mediaItemCount > 0) {
                com.sadurni.attacca.ExitLog.note(this@PlaybackService, "saved queue not taken up: something else was already playing (track ${player.currentMediaItemIndex + 1} of ${player.mediaItemCount} at ${player.currentPosition / 1000} s)")
                return@launch
            }
            // Shuffle and repeat come from the list's own settings (PlaybackExtras).
            player.setMediaItems(items, saved.index.coerceIn(0, saved.locations.lastIndex), saved.positionMs)
            player.prepare()
            // Where the list was taken up again, for a report of "it started from the first song".
            com.sadurni.attacca.ExitLog.note(this@PlaybackService, "queue restored: track ${saved.index + 1} of ${saved.locations.size} at ${saved.positionMs / 1000} s")
        }
    }

    private fun saveQueue() {
        // Between a list change and its items reaching the player, the player's items do not
        // belong to the current list.
        if (awaitingItems) return
        runCatching {
            app.queueStore.save(player, app.currentListName.value, app.currentListSource.value, app.outputMonitor.current.value?.key)
            saveResumePoint()
            rememberListForDevice()
        }
    }

    /** Where the playing list was left: track and position, or its start once finished. */
    private fun saveResumePoint() {
        val source = itemsSource ?: return
        val item = player.currentMediaItem ?: return
        val point = if (player.playbackState == Player.STATE_ENDED) {
            ResumePoint(player.getMediaItemAt(0).mediaId, 0, 0L)
        } else {
            ResumePoint(item.mediaId, player.currentMediaItemIndex, player.currentPosition)
        }
        app.resumeStore.put(source, point)
    }

    /**
     * Called synchronously before the current list changes, before the new items are sent to
     * the player: the outgoing list is saved at its exact track and position.
     */
    private fun onListChanging(next: ListSource?) {
        if (!awaitingItems && player.mediaItemCount > 0) {
            runCatching { saveResumePoint() }
        }
        awaitingItems = true
        pendingSource = next
        handler.removeCallbacks(stopAwaitingItems)
        handler.postDelayed(stopAwaitingItems, AWAIT_ITEMS_MS)
    }

    /** Safety net if the new items never come: saving resumes, without a list to resume. */
    private val stopAwaitingItems = Runnable {
        if (awaitingItems) {
            awaitingItems = false
            itemsSource = null
        }
    }

    /**
     * The list to continue on a device follows the last list played on it (when the device's
     * rule allows it), the phone speaker included. A device that just became current waits a
     * moment, so its own list can be loaded first on connection.
     */
    private fun rememberListForDevice() {
        if (!player.isPlaying || switchingList) return
        val source = itemsSource ?: return
        val device = app.outputMonitor.current.value ?: return
        if (SystemClock.elapsedRealtime() - deviceSince < DEVICE_SETTLE_MS) return
        val profiles = app.settings.profiles
        val rule = profiles.state.value.rule(device.key) ?: return
        if (!rule.followLastList || rule.resumeList?.key == source.key) return
        if (source is ListSource.Playlist && !java.io.File(source.path).isFile) return
        profiles.setResumeList(device.key, source, rule.autoPlay)
    }

    /** A device with a "continue this list" rule was connected while the app is running. */
    private fun onDeviceConnected(device: OutputDevice) {
        val rule = app.settings.profiles.state.value.rule(device.key) ?: return
        val list = rule.resumeList ?: return
        switchingList = true
        scope.launch {
            try {
                continueList(list, rule.autoPlay)
            } finally {
                switchingList = false
            }
        }
    }

    private suspend fun continueList(source: ListSource, play: Boolean) {
        if (app.currentListSource.value?.key != source.key) {
            saveQueue()
            val loaded = loadWithResumePoint(source) ?: return
            app.setCurrentList(source.name, source)
            player.setMediaItems(loaded.mediaItems, loaded.startIndex, loaded.startPositionMs)
            player.prepare()
            com.sadurni.attacca.ExitLog.note(this@PlaybackService, "device connected, its list taken up (${source.name}): track ${loaded.startIndex + 1} of ${loaded.mediaItems.size} at ${loaded.startPositionMs / 1000} s")
        }
        if (play) player.play()
    }

    /**
     * A saved list whose file is gone (deleted before deleting dropped what referred to it, or
     * from another app): every reference to it is dropped, the saved queue keeps its tracks as an
     * unsaved list. Only with the list's folder there, so a memory card not mounted yet is not
     * taken for a deletion. True when it was dropped.
     */
    private fun forgetIfDeleted(source: ListSource): Boolean {
        val file = (source as? ListSource.Playlist)?.let { java.io.File(it.path) } ?: return false
        if (file.exists() || file.parentFile?.isDirectory != true) return false
        app.forgetList(source)
        return true
    }

    private suspend fun loadWithResumePoint(source: ListSource): MediaItemsWithStartPosition? {
        val items = withContext(Dispatchers.IO) { analysis.withCachedTrims(ListLoader.load(source)) }
        if (items.isEmpty()) {
            forgetIfDeleted(source)
            return null
        }
        val point = app.resumeStore.get(source)
        val index = app.resumeStore.startIndex(point, items.map { it.mediaId })
        val position = if (point != null && items[index].mediaId == point.mediaId) point.positionMs else 0L
        return MediaItemsWithStartPosition(items, index, position)
    }

    private lateinit var closeButton: CommandButton

    /** Whether the playing track is in the favorites (for the favorite button). */
    private var favorite = false

    /**
     * The phone's media controls show only two extra buttons: favorite (with the setting on) and
     * close, which must stay in sight to close the app from there; the group buttons are for the car.
     */
    private fun phoneButtons(): List<CommandButton> =
        if (app.settings.playback.value.carButtons) listOf(favoriteButton(), closeButton) else listOf(closeButton)

    private fun favoriteButton(): CommandButton =
        CommandButton.Builder(if (favorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setDisplayName(getString(R.string.action_favorite))
            .setSessionCommand(FAVORITE_COMMAND)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()

    /**
     * The extra buttons of the session for the car and other controllers: previous/next group and
     * favorite when the setting is on, and always the close button.
     */
    private fun mediaButtons(): List<CommandButton> {
        if (!app.settings.playback.value.carButtons) return listOf(closeButton)
        val previousGroup = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(R.drawable.ic_group_previous)
            .setDisplayName(getString(R.string.action_previous_group))
            .setSessionCommand(PREVIOUS_GROUP_COMMAND)
            .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()
        val nextGroup = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(R.drawable.ic_group_next)
            .setDisplayName(getString(R.string.action_next_group))
            .setSessionCommand(NEXT_GROUP_COMMAND)
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()
        return listOf(previousGroup, nextGroup, favoriteButton(), closeButton)
    }

    /** The setting the buttons were last made with. */
    private var shownCarButtons: Boolean? = null

    private fun updateMediaButtons() {
        shownCarButtons = app.settings.playback.value.carButtons
        val s = session ?: return
        s.setMediaButtonPreferences(mediaButtons())
        s.mediaNotificationControllerInfo?.let { s.setMediaButtonPreferences(it, phoneButtons()) }
    }

    /** Reads whether the playing track is a favorite, then shows it on the button. */
    private fun refreshFavorite() {
        val mediaId = player.currentMediaItem?.mediaId
        scope.launch {
            val isFavorite = mediaId != null &&
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    // Lists keep full paths (/sdcard read as /storage/emulated/0).
                    com.sadurni.attacca.library.UserLists.contains(com.sadurni.attacca.library.UserLists.favorites, mediaId) ||
                        com.sadurni.attacca.library.UserLists.contains(com.sadurni.attacca.library.UserLists.favorites, runCatching { java.io.File(mediaId).canonicalPath }.getOrDefault(mediaId))
                }
            if (isFavorite != favorite || mediaId == player.currentMediaItem?.mediaId) {
                favorite = isFavorite
                updateMediaButtons()
            }
            // The widget's heart too.
            if (mediaId == player.currentMediaItem?.mediaId) NowPlayingWidget.setFavorite(this@PlaybackService, isFavorite)
            refreshTvExtras()
        }
    }

    /** Controllers of Attacca TV (the companion app that shows what plays on a TV) connected now. */
    @Volatile private var tvControllers = 0

    /**
     * For Attacca TV, while it is connected: the playing track's tone (energy, positivity, tempo),
     * mood and favourite go in the session's extras ([TV_ENERGY] …), which it reads. Nothing is
     * worked out when it is not there.
     */
    private fun refreshTvExtras() {
        if (tvControllers <= 0) return
        val mediaId = player.currentMediaItem?.mediaId ?: return
        val isFavorite = favorite
        scope.launch {
            val tone = kotlinx.coroutines.withContext(com.sadurni.attacca.Background.dispatcher) {
                runCatching {
                    val known = app.chainLists.libraryId(mediaId)
                    val g = app.chainLists.collection()?.generator ?: return@runCatching null
                    val i = g.indexOf(known).takeIf { it >= 0 } ?: return@runCatching null
                    val mood = getString(com.sadurni.attacca.ui.chain.moodRes(g.moodOf(i)))
                    floatArrayOf(g.classification.energy[i], g.classification.positivity[i], g.candidates[i].features.tempoBpm) to mood
                }.getOrNull()
            }
            if (player.currentMediaItem?.mediaId != mediaId) return@launch
            session?.setSessionExtras(
                Bundle().apply {
                    putString(TV_ID, mediaId)
                    putFloat(TV_ENERGY, tone?.first?.get(0) ?: -1f)
                    putFloat(TV_POSITIVITY, tone?.first?.get(1) ?: -1f)
                    putFloat(TV_BPM, tone?.first?.get(2) ?: 0f)
                    putString(TV_MOOD, tone?.second.orEmpty())
                    putBoolean(TV_FAVORITE, isFavorite)
                },
            )
        }
    }

    // ---------- Attacca O'rama for the TV (see TvOrama) ----------

    private val tvOrama by lazy { TvOrama(this) }
    private var tvDrawer: java.util.concurrent.ExecutorService? = null
    private var tvOramaFor: MediaSession.ControllerInfo? = null
    private var tvOramaUntil = 0L
    private var tvOramaWidth = 640f
    private var tvOramaHeight = 480f
    private var tvOramaTicking = false
    private var tvDrawing = false

    /**
     * Attacca TV asks for O'rama for its TV, [args] its size; it asks again while the TV shows it, and
     * the frames stop a moment after it stops asking.
     */
    private fun tvOramaWanted(controller: MediaSession.ControllerInfo, args: Bundle) {
        tvOramaFor = controller
        tvOramaWidth = args.getInt(TV_WIDTH, 640).coerceIn(160, 1920).toFloat()
        tvOramaHeight = args.getInt(TV_HEIGHT, 480).coerceIn(120, 1080).toFloat()
        tvOramaUntil = android.os.SystemClock.uptimeMillis() + TV_WANT_MS
        if (!tvOramaTicking) {
            tvOramaTicking = true
            handler.post(tvOramaTick)
        }
    }

    /** About 25 times a second while asked: what plays read here, the frame drawn on its own thread, handed to Attacca TV. */
    private val tvOramaTick = object : Runnable {
        override fun run() {
            val to = tvOramaFor
            if (to == null || android.os.SystemClock.uptimeMillis() > tvOramaUntil || tvControllers <= 0) {
                tvOramaTicking = false
                tvOramaFor = null
                return
            }
            handler.postDelayed(this, TV_FRAME_MS)
            if (tvDrawing) return
            val moment = tvMoment() ?: return
            val w = tvOramaWidth
            val h = tvOramaHeight
            val drawer = tvDrawer()
            tvDrawing = true
            drawer.execute {
                val packets = runCatching { tvOrama.frame(moment, w, h) }.getOrNull()
                handler.post {
                    tvDrawing = false
                    if (packets == null || tvOramaFor !== to) return@post
                    val frame = Bundle().apply {
                        putInt(TV_PARTS, packets.size)
                        packets.forEachIndexed { i, p -> putByteArray("$TV_PART$i", p) }
                    }
                    session?.sendCustomCommand(to, TV_FRAME_COMMAND, frame)
                }
            }
        }
    }

    /** The songs coming in the list (id, title), for Attacca'em'up's ways on (on the player's thread). */
    private fun tvUpcoming(): List<Pair<String, String>> {
        val at = player.currentMediaItemIndex
        return (1..com.sadurni.attacca.tv.TvGame.AHEAD).mapNotNull { k ->
            (at + k).takeIf { it < player.mediaItemCount }?.let { player.getMediaItemAt(it) }
        }.map { it.mediaId to MediaItems.displayTitle(it).toString() }
    }

    /**
     * Attacca'em'up by bases ([ACTION_TV_GAME]): "go" the song [TV_GAME_NUMBER] ahead next and on
     * to it now, blending (a way on chosen; the songs it passes stay after it); "hold" back to that
     * moment of the song (ms from its start) behind a short dip (its base not cleared yet).
     */
    private fun tvGameCommand(args: Bundle) {
        val n = args.getLong(TV_GAME_NUMBER, -1L)
        if (n < 0) return
        when (args.getString(TV_GAME_DO)) {
            "go" -> {
                val at = player.currentMediaItemIndex
                val from = at + n.toInt()
                if (n < 1 || from >= player.mediaItemCount) return
                if (n > 1) player.moveMediaItem(from, at + 1)
                fading.seekToNextMediaItem()
            }
            // (The game counts from the song's start as played, as the player's position does.)
            "hold" -> fading.fadedSeek(n)
        }
    }

    /** What plays now, for the TV (read on the player's thread). */
    private fun tvMoment(): TvOrama.Moment? {
        val item = player.currentMediaItem ?: return null
        val m = item.mediaMetadata
        val nextIndex = player.nextMediaItemIndex
        val next = if (nextIndex != androidx.media3.common.C.INDEX_UNSET && nextIndex < player.mediaItemCount) player.getMediaItemAt(nextIndex) else null
        val clipStart = MediaItems.clipStartMs(item) ?: 0L
        return TvOrama.Moment(
            id = item.mediaId,
            // (A track opened from a file has its tags in the player's metadata, read after it starts.)
            title = (m.title ?: m.displayTitle ?: player.mediaMetadata.title ?: MediaItems.displayTitle(item)).toString(),
            artist = (m.artist ?: player.mediaMetadata.artist)?.toString(),
            album = m.albumTitle?.toString(),
            positionMs = clipStart + player.currentPosition,
            playing = player.isPlaying,
            clipStartMs = clipStart,
            clipEndMs = MediaItems.clipEndMs(item),
            nextId = next?.mediaId,
            nextTitle = next?.let { MediaItems.displayTitle(it) },
            nextPlace = next?.let { "${nextIndex + 1}/${player.mediaItemCount}" },
            durationMs = player.duration.takeIf { it != androidx.media3.common.C.TIME_UNSET && it > 0 } ?: 0L,
            list = tvListNumber(),
        )
    }

    private var tvListFor: Any? = null
    private var tvList = 0L

    /** A number of the list playing: its size and some of its songs (worked out again only when the list changes). */
    private fun tvListNumber(): Long {
        val timeline = player.currentTimeline
        if (timeline !== tvListFor) {
            tvListFor = timeline
            val n = player.mediaItemCount
            val k = minOf(n, 64)
            tvList = n * 31L + (0 until k).sumOf { (player.getMediaItemAt(it * n / k).mediaId.hashCode().toLong() and 0xFFFFFFFFL) * (it + 1) }
        }
        return tvList
    }

    /** The thread the TV's pictures are worked out on (O'rama's and the World's). */
    private fun tvDrawer(): java.util.concurrent.ExecutorService =
        tvDrawer ?: java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "Attacca TV").apply { isDaemon = true } }.also { tvDrawer = it }

    // ---------- Attacca World for the TV (see TvWorldSource) ----------

    private val tvWorld by lazy { TvWorldSource(this) }
    private var tvWorldFor: MediaSession.ControllerInfo? = null
    private var tvWorldUntil = 0L
    private var tvWorldWidth = 640
    private var tvWorldHeight = 480
    private var tvWorldConnection = -1
    private var tvWorldVersion = 1
    private var tvWorldFresh = false
    private var tvWorldTicking = false
    private var tvWorldDrawing = false
    /** What the TV shows over the connection: the World, Art-tacca's picture (at what size). */
    private var tvShowsWorld = true
    private var tvShowsGame = false
    private var tvArtWidth = 0
    private var tvArtHeight = 0
    private var tvArt: com.sadurni.attacca.ui.art.TvArtPainter? = null

    /**
     * Attacca TV has a TV showing the World connected ([args]: its size, the connection's number, new
     * when the TV starts afresh, and what it reads); it says so again every second while it is.
     */
    private fun tvWorldWanted(controller: MediaSession.ControllerInfo, args: Bundle) {
        tvWorldFor = controller
        tvWorldWidth = args.getInt(TV_WIDTH, 640).coerceIn(160, 1920)
        tvWorldHeight = args.getInt(TV_HEIGHT, 480).coerceIn(120, 1080)
        val connection = args.getInt(TV_CONNECTION, 0)
        if (connection != tvWorldConnection) {
            tvWorldConnection = connection
            tvWorldVersion = args.getInt(TV_VERSION, 1)
            tvWorldFresh = true
            tvArt?.reset()
        }
        val what = args.getString(TV_WHAT) ?: "W"
        tvShowsWorld = 'W' in what
        tvShowsGame = 'G' in what
        tvWorld.hunting = 'H' in what && 'W' in what
        tvWorld.swelling = 'S' in what
        tvArtWidth = if ('A' in what) args.getInt(TV_ART_WIDTH, 0) else 0
        tvArtHeight = if ('A' in what) args.getInt(TV_ART_HEIGHT, 0) else 0
        if (tvArtWidth > 0 && tvArtHeight > 0 && tvWorldVersion >= 2) {
            (tvArt ?: com.sadurni.attacca.ui.art.TvArtPainter(this).also { tvArt = it }).want(tvArtWidth, tvArtHeight)
        } else {
            tvArt?.pause()
        }
        tvWorldUntil = android.os.SystemClock.uptimeMillis() + TV_WORLD_KEEP_MS
        if (!tvWorldTicking) {
            tvWorldTicking = true
            handler.post(tvWorldTick)
        }
    }

    private val tvWorldTick = object : Runnable {
        override fun run() {
            val to = tvWorldFor
            if (to == null || android.os.SystemClock.uptimeMillis() > tvWorldUntil || tvControllers <= 0) {
                tvWorldTicking = false
                tvWorldFor = null
                tvArt?.pause()
                return
            }
            handler.postDelayed(this, tvWorld.frameMs)
            if (tvWorldDrawing) return
            val moment = tvMoment() ?: return
            val w = tvWorldWidth
            val h = tvWorldHeight
            val fresh = tvWorldFresh
            val version = tvWorldVersion
            val showWorld = tvShowsWorld
            val showGame = tvShowsGame
            val upcoming = if (showGame || tvWorld.hunting) tvUpcoming() else emptyList()
            val art = tvArt
            tvWorldFresh = false
            tvWorldDrawing = true
            tvDrawer().execute {
                val messages = runCatching {
                    if (fresh) tvWorld.restart(version)
                    // Art-tacca's squares painted meanwhile go with what waits.
                    if (art != null) {
                        while (true) tvWorld.enqueue(art.out.poll() ?: break)
                        art.backlog = tvWorld.waiting
                    }
                    // Attacca'em'up: the plan of what plays, once a song.
                    if (showGame && version >= 2) tvWorld.game(moment, upcoming)
                    if (showWorld) tvWorld.frame(moment, w, h, upcoming) else tvWorld.pump()
                }.getOrNull()
                handler.post {
                    tvWorldDrawing = false
                    if (messages == null || tvWorldFor !== to) return@post
                    // In bundles of a few hundred KB at most (each crosses to the other app at once).
                    var i = 0
                    while (i < messages.size) {
                        var size = 0
                        val parts = ArrayList<ByteArray>()
                        while (i < messages.size && (parts.isEmpty() || size + messages[i].size < TV_BUNDLE_BYTES)) {
                            parts += messages[i]
                            size += messages[i].size
                            i++
                        }
                        val bundle = Bundle().apply {
                            putInt(TV_PARTS, parts.size)
                            parts.forEachIndexed { k, p -> putByteArray("$TV_PART$k", p) }
                        }
                        session?.sendCustomCommand(to, TV_WORLD_DATA_COMMAND, bundle)
                    }
                }
            }
        }
    }

    private fun toggleFavorite() {
        val item = player.currentMediaItem ?: return
        val wasFavorite = favorite
        favorite = !wasFavorite
        updateMediaButtons()
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (wasFavorite) {
                com.sadurni.attacca.library.UserLists.remove(com.sadurni.attacca.library.UserLists.favorites, item.mediaId)
                com.sadurni.attacca.library.UserLists.remove(com.sadurni.attacca.library.UserLists.favorites, runCatching { java.io.File(item.mediaId).canonicalPath }.getOrDefault(item.mediaId))
            } else {
                com.sadurni.attacca.library.UserLists.append(com.sadurni.attacca.library.UserLists.favorites, listOf(item))
            }
            app.favoritesChanged.tryEmit(Unit)
        }
    }

    /**
     * Previous/next group from the car: the groups (the list's grouping, else the folder) are read
     * off the main thread, then the player moves.
     */
    private fun skipGroup(forward: Boolean) {
        val ids = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
        if (ids.isEmpty()) return
        val field = extras.listSettings.value.groupBy
        scope.launch {
            val groups = kotlinx.coroutines.withContext(com.sadurni.attacca.Background.dispatcher) {
                if (field != null) {
                    com.sadurni.attacca.library.TrackSort.warm(ids)
                    ids.map { com.sadurni.attacca.library.TrackSort.groupKey(it, field) }
                } else {
                    ids.map(com.sadurni.attacca.library.AlbumShuffle::albumKey)
                }
            }
            if (player.mediaItemCount != groups.size) return@launch
            val target = if (forward) {
                GroupSkip.next(player) { groups[it] }
            } else {
                GroupSkip.previous(player, { groups[it] }, GROUP_RESTART_MS)
            }
            target?.let { fading.seekTo(it, 0) }
        }
    }

    /**
     * The notification's close button: saves the queue, stops playback, closes the app's screens
     * and ends the process, so nothing of Attacca stays running.
     */
    private fun closeCompletely() {
        handler.removeCallbacks(periodicSave)
        // Closed: a drive under way ends (its list kept).
        app.road.stop()
        saveQueue()
        // Without the media button receiver the system offers no resume card either; it comes
        // back when the app is opened or plays again.
        setResumptionEnabled(this, false)
        closedByUser = true
        player.pause()
        listeningTracker.stop()
        app.requestClose()
        closing = true
        // With the session gone, Media3 has nothing to show and cannot bring the service back
        // to the foreground while it stops.
        analysis.stop()
        tails.stop()
        extras.stop()
        session?.run {
            player.release()
            release()
        }
        session = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        // The process ends in onDestroy: killed while the service still runs, the system would
        // treat it as a crash and restart the service, notification included.
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A restart by the system after the user closed the app: stay closed.
        if (intent == null && closedByUser) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /** On the road from the car: a drive with the weather last chosen, and its first tracks. */
    private suspend fun roadFromCar(): MediaItemsWithStartPosition {
        // A new drive: the one under way (another road list) ends first.
        if (app.road.active) app.road.stop()
        app.road.start(app.road.lastWeather)
        val tone = app.road.nextTone()
        val ids = kotlinx.coroutines.suspendCancellableCoroutine<List<String>?> { done ->
            app.chainLists.make(
                com.sadurni.attacca.chain.ChainLists.Kind.ROAD, emptyList(), 0, 2,
                extra = com.sadurni.attacca.chain.ChainLists.MakeExtra(energies = listOf(tone.energy, tone.energy), positivities = listOf(tone.positivity, tone.positivity), fidelity = 0.7f),
            ) { done.resumeWith(Result.success(it)) }
        }
        if (ids.isNullOrEmpty()) {
            app.road.stop(keep = false)
            throw UnsupportedOperationException("Nothing to play on the road")
        }
        val items = withContext(Dispatchers.IO) { analysis.withCachedTrims(MediaItems.withTags(MediaItems.fromFiles(ids.map { java.io.File(it) }))) }
        // Kept as a list of the user's with its choices, as from the app (played again, it goes on).
        val name = app.road.listName()
        val file = withContext(Dispatchers.IO) {
            runCatching { com.sadurni.attacca.library.UserLists.freeFileFor(name).also { com.sadurni.attacca.library.UserLists.save(it, items) } }.getOrNull()
        }
        if (file != null) {
            app.road.madeList(file)
            app.setCurrentList(file.nameWithoutExtension, com.sadurni.attacca.library.ListSource.Playlist(file.absolutePath))
        } else app.setCurrentList(name, null)
        return MediaItemsWithStartPosition(items, 0, 0L)
    }

    private inner class SessionCallback : MediaLibrarySession.Callback {

        private val car by lazy { CarLibrary(app) }

        // A car (Android Auto) or another media browser: the lists and the music folder.
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(car.root(), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            fun paged(all: List<MediaItem>): LibraryResult<ImmutableList<MediaItem>> {
                val from = (page.toLong() * pageSize).coerceAtMost(all.size.toLong()).toInt()
                val to = (from.toLong() + pageSize).coerceAtMost(all.size.toLong()).toInt()
                return LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params)
            }
            // The current list is read from the player, on this thread; the rest reads files.
            if (parentId == CarLibrary.ROOT || parentId == "queue") {
                return Futures.immediateFuture(paged(car.children(parentId, player)))
            }
            return scope.future(Dispatchers.IO) { paged(car.children(parentId, null)) }
        }

        /** A list, folder or track chosen in the car: its whole list, from it. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val id = mediaItems.singleOrNull()?.mediaId
            if (id == null || !CarLibrary.isOurs(id)) {
                return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
            }
            val queue = id.startsWith("Q|")
            if (id == CarLibrary.ROAD) return scope.future { roadFromCar() }
            return scope.future {
                val choice = if (queue) {
                    car.choose(id, player)
                } else {
                    withContext(Dispatchers.IO) { car.choose(id, null) }
                } ?: throw UnsupportedOperationException("Nothing to play for $id")
                val items = withContext(Dispatchers.IO) { analysis.withCachedTrims(choice.items) }
                // A list change, as from the app: the outgoing list keeps its place.
                if (!queue) app.setCurrentList(choice.name, choice.source)
                val point = choice.source?.takeIf { !id.startsWith("T|") && !queue }?.let { app.resumeStore.get(it) }
                val position = if (point != null && items.getOrNull(choice.startIndex)?.mediaId == point.mediaId) point.positionMs else 0L
                MediaItemsWithStartPosition(items, choice.startIndex, position)
            }
        }

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            // Attacca TV: what it shows needs the tone of each track (see refreshTvExtras); Attacca'em'up
            // on the phone asks for the levels as Attacca TV does.
            val tv = controller.packageName == TV_PACKAGE || controller.packageName == EMUP_PACKAGE
            if (tv) {
                tvControllers++
                handler.post { refreshFavorite() }
            }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                        .add(CLOSE_COMMAND)
                        .add(PREVIOUS_GROUP_COMMAND)
                        .add(NEXT_GROUP_COMMAND)
                        .add(FAVORITE_COMMAND)
                        .apply { if (tv) { add(TV_ORAMA_COMMAND); add(TV_WORLD_COMMAND); add(TV_GAME_COMMAND); add(TV_HUNT_COMMAND) } }
                        .build(),
                )
                .apply { if (session.isMediaNotificationController(controller)) setMediaButtonPreferences(phoneButtons()) }
                .build()
        }

        override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
            if (controller.packageName == TV_PACKAGE || controller.packageName == EMUP_PACKAGE) tvControllers = (tvControllers - 1).coerceAtLeast(0)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_CLOSE -> closeCompletely()
                ACTION_PREVIOUS_GROUP -> skipGroup(forward = false)
                ACTION_NEXT_GROUP -> skipGroup(forward = true)
                ACTION_FAVORITE -> toggleFavorite()
                ACTION_TV_ORAMA -> if (controller.packageName == TV_PACKAGE) tvOramaWanted(controller, args)
                ACTION_TV_WORLD -> if (controller.packageName == TV_PACKAGE || controller.packageName == EMUP_PACKAGE) tvWorldWanted(controller, args)
                ACTION_TV_GAME -> if (controller.packageName == TV_PACKAGE || controller.packageName == EMUP_PACKAGE) tvGameCommand(args)
                // Attacca'em'up in the World: a shot, a reload… (see TvHunt).
                ACTION_TV_HUNT -> if (controller.packageName == TV_PACKAGE || controller.packageName == EMUP_PACKAGE) args.getString(TV_HUNT_LINE)?.let { tvWorld.command(it.take(80)) }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** Items from controllers lose their URI; rebuild them from the media ID (the path). */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            scope.future(Dispatchers.IO) {
                val rebuilt = mediaItems.map { item ->
                    if (item.localConfiguration != null) {
                        item
                    } else {
                        MediaItems.fromLocation(
                            item.mediaId,
                            item.mediaMetadata.extras?.getString(MediaItems.EXTRA_PLAYLIST_TITLE),
                            MediaItems.explicitClipStartMs(item),
                            MediaItems.explicitClipEndMs(item),
                        )
                    }
                }
                analysis.withCachedTrims(rebuilt).toMutableList()
            }

        /**
         * "Play" from a headset or car with the app closed: the list assigned to the connected
         * device if it has one, otherwise the saved queue.
         */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaItemsWithStartPosition> {
            app.outputMonitor.refresh()
            val device = app.outputMonitor.current.value
            val deviceList = app.settings.profiles.state.value.rule(device?.key)?.resumeList
            val savedNow = app.queueStore.load()
            val savedSource = savedNow?.source
            // (What was playing on this same device when the app was left goes on, as at start.)
            val sameDevice = savedNow?.device != null && savedNow.device == device?.key
            return scope.future {
                // The device's list, unless it is gone or empty: then the saved queue. When the
                // device's list is the saved queue's own, the saved queue (its exact track and place).
                deviceList?.takeIf { it.key != savedSource?.key && !sameDevice }?.let { list ->
                    loadWithResumePoint(list)?.let { loaded ->
                        app.setCurrentList(list.name, list)
                        com.sadurni.attacca.ExitLog.note(this@PlaybackService, "resumed from outside (${controller.packageName}), device's list (${list.name}): track ${loaded.startIndex + 1} of ${loaded.mediaItems.size} at ${loaded.startPositionMs / 1000} s")
                        return@future loaded
                    }
                }
                val saved = app.queueStore.load() ?: throw UnsupportedOperationException("Nothing to resume")
                app.setCurrentList(saved.listName, saved.source)
                val items = withContext(Dispatchers.IO) { analysis.withCachedTrims(saved.toMediaItems()) }
                if (items.isEmpty()) throw UnsupportedOperationException("Nothing to resume")
                com.sadurni.attacca.ExitLog.note(this@PlaybackService, "resumed from outside (${controller.packageName}): track ${saved.index + 1} of ${items.size} at ${saved.positionMs / 1000} s")
                MediaItemsWithStartPosition(items, saved.index.coerceIn(0, items.lastIndex), saved.positionMs)
            }
        }
    }

    internal companion object {
        const val SAVE_INTERVAL_MS = 10_000L
        const val WIDGET_ART_PX = 400

        /** How often the large widget's landscape is drawn again while playing. */
        const val WIDGET_SCENE_MS = 20_000L
        const val END_OF_LIST_MARGIN_MS = 3_000L

        /** Errors of the file itself (reading, its container, its decoder), skipped over. */
        val SKIPPABLE_ERRORS = 2000..4999
        const val TAG = "Playback"
        const val CLOSE_DELAY_MS = 400L
        const val CLOSE_WAIT_MS = 30_000L

        /** Longer than routing takes to settle after a device connects. */
        const val DEVICE_SETTLE_MS = 5_000L
        const val AWAIT_ITEMS_MS = 20_000L

        const val ACTION_CLOSE = "com.sadurni.attacca.CLOSE"
        val CLOSE_COMMAND = SessionCommand(ACTION_CLOSE, Bundle.EMPTY)
        const val ACTION_PREVIOUS_GROUP = "com.sadurni.attacca.PREVIOUS_GROUP"
        val PREVIOUS_GROUP_COMMAND = SessionCommand(ACTION_PREVIOUS_GROUP, Bundle.EMPTY)
        const val ACTION_NEXT_GROUP = "com.sadurni.attacca.NEXT_GROUP"
        val NEXT_GROUP_COMMAND = SessionCommand(ACTION_NEXT_GROUP, Bundle.EMPTY)
        const val ACTION_FAVORITE = "com.sadurni.attacca.FAVORITE"

        /** Attacca TV, the companion app, and the session extras it reads (see refreshTvExtras). */
        const val TV_PACKAGE = "com.sadurni.attacca.tv"
        /** Attacca'em'up for the phone, which asks for each song's level as Attacca TV does (TV_WHAT "G"). */
        const val EMUP_PACKAGE = "com.sadurni.attacca.emup"
        const val TV_ID = "attacca.tv.id"
        const val TV_ENERGY = "attacca.tv.energy"
        const val TV_POSITIVITY = "attacca.tv.positivity"
        const val TV_BPM = "attacca.tv.bpm"
        const val TV_MOOD = "attacca.tv.mood"
        const val TV_FAVORITE = "attacca.tv.favorite"
        val FAVORITE_COMMAND = SessionCommand(ACTION_FAVORITE, Bundle.EMPTY)

        /**
         * Attacca TV asks for O'rama ([TV_WIDTH] × [TV_HEIGHT]); each frame goes back to it as
         * [ACTION_TV_FRAME] with [TV_PARTS] byte arrays [TV_PART]0… (TvDraw's datagrams).
         */
        const val ACTION_TV_ORAMA = "com.sadurni.attacca.TV_ORAMA"
        val TV_ORAMA_COMMAND = SessionCommand(ACTION_TV_ORAMA, Bundle.EMPTY)
        const val ACTION_TV_FRAME = "com.sadurni.attacca.TV_FRAME"
        val TV_FRAME_COMMAND = SessionCommand(ACTION_TV_FRAME, Bundle.EMPTY)
        const val TV_WIDTH = "width"
        const val TV_HEIGHT = "height"
        const val TV_PARTS = "parts"
        const val TV_PART = "part"
        private const val TV_WANT_MS = 2_000L

        /**
         * Attacca TV has a TV showing the World ([TV_WIDTH] × [TV_HEIGHT], [TV_CONNECTION]); what it
         * needs goes back as [ACTION_TV_WORLD_DATA] with [TV_PARTS] messages [TV_PART]0… (TvWorld's).
         */
        const val ACTION_TV_WORLD = "com.sadurni.attacca.TV_WORLD"
        val TV_WORLD_COMMAND = SessionCommand(ACTION_TV_WORLD, Bundle.EMPTY)
        const val ACTION_TV_WORLD_DATA = "com.sadurni.attacca.TV_WORLD_DATA"
        val TV_WORLD_DATA_COMMAND = SessionCommand(ACTION_TV_WORLD_DATA, Bundle.EMPTY)
        const val TV_CONNECTION = "connection"

        /** Attacca'em'up by bases: [TV_GAME_DO] "go" or "hold", with [TV_GAME_NUMBER] (see tvGameCommand). */
        const val ACTION_TV_GAME = "com.sadurni.attacca.TV_GAME"
        val TV_GAME_COMMAND = SessionCommand(ACTION_TV_GAME, Bundle.EMPTY)
        /** Attacca'em'up in the World: a line of the game from the TV ([TV_HUNT_LINE], "shot 0 0.5 0.5 1234"…, see TvHunt). */
        const val ACTION_TV_HUNT = "com.sadurni.attacca.TV_HUNT"
        val TV_HUNT_COMMAND = SessionCommand(ACTION_TV_HUNT, Bundle.EMPTY)
        const val TV_HUNT_LINE = "line"
        const val TV_GAME_DO = "do"
        const val TV_GAME_NUMBER = "number"
        const val TV_VERSION = "version"
        /** What the TV shows over the World's connection ("W", "A", "WA") and Art-tacca's picture size. */
        const val TV_WHAT = "what"
        const val TV_ART_WIDTH = "art_width"
        const val TV_ART_HEIGHT = "art_height"
        private const val TV_WORLD_KEEP_MS = 3_000L
        private const val TV_BUNDLE_BYTES = 400 * 1024
        private const val TV_FRAME_MS = 40L

        /** As the app's button: within this of a group's start, "previous" goes to the group before. */
        const val GROUP_RESTART_MS = 3_000L
    }
}

/**
 * Playback resumption (headset buttons, the system's resume card) depends on the media button
 * receiver being enabled when the session is created: the system checks it as soon as playback
 * starts, so it follows the "resume when closed" setting from app start.
 */
fun setResumptionEnabled(context: Context, enabled: Boolean) {
    val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    val component = ComponentName(context, androidx.media3.session.MediaButtonReceiver::class.java)
    if (context.packageManager.getComponentEnabledSetting(component) == state) return
    context.packageManager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
}

