package com.ppdev.rovaplayerv2

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.designsystem.R as DesignResources
import com.ppdev.rovaplayerv2.domain.*
import com.ppdev.rovaplayerv2.library.*
import com.ppdev.rovaplayerv2.player.*
import com.ppdev.rovaplayerv2.playback.RustAudioEngine
import com.ppdev.rovaplayerv2.studio.*
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

@Composable
private fun rememberRouteStack(root: String): MutableState<List<String>> =
    rememberSaveable { mutableStateOf(listOf(root)) }

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun RovaApp(model: RovaViewModel, settings: Settings, rail: Boolean, expanded: Boolean) {
    val context = LocalContext.current
    val library by model.collection.collectAsStateWithLifecycle()
    val playlists by model.playlists.collectAsStateWithLifecycle()
    val history by model.history.collectAsStateWithLifecycle()
    val playback by model.player.state.collectAsStateWithLifecycle()
    val outputs by model.outputs.collectAsStateWithLifecycle()
    val positionMs = model.player.positionMs

    val home = rememberRouteStack("Home")
    val libraryStack = rememberRouteStack("Library")
    val search = rememberRouteStack("Search")
    val studio = rememberRouteStack("Studio")
    var activeTabName by rememberSaveable { mutableStateOf(Tab.Home.name) }
    var overlays by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var moreTrack by remember { mutableStateOf<Track?>(null) }
    var playlistTracks by remember { mutableStateOf<List<Track>?>(null) }
    var newPlaylistTracks by remember { mutableStateOf<List<Track>?>(null) }
    var createPlaylistForTracks by rememberSaveable { mutableStateOf(false) }
    val snackbars = remember { SnackbarHostState() }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(model::addFolder)
    }
    var pendingPlaybackAction by remember { mutableStateOf<PlayerAction?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pendingPlaybackAction?.let(model.player::dispatch)
        pendingPlaybackAction = null
        if (!granted) model.message("Playback still works, but Android may hide the playback notification. You can enable it in Settings.")
    }
    LaunchedEffect(model) { model.messages.collect { snackbars.showSnackbar(it) } }

    val selectedTab = Tab.entries.firstOrNull { it.name == activeTabName } ?: Tab.Home
    fun dispatchAction(action: PlayerAction) {
        val startsPlayback = action is PlayerAction.Play ||
            action is PlayerAction.Toggle && !playback.playing ||
            action is PlayerAction.Enqueue && playback.track == null
        val preferences = context.getSharedPreferences("rova", Context.MODE_PRIVATE)
        val hasPermission = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 33 && startsPlayback && !hasPermission &&
            !preferences.getBoolean("notificationPermissionAsked", false)) {
            preferences.edit().putBoolean("notificationPermissionAsked", true).apply()
            pendingPlaybackAction = action
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else model.player.dispatch(action)
    }
    fun stack(tab: Tab): List<String> = when (tab) {
        Tab.Home -> home.value
        Tab.Library -> libraryStack.value
        Tab.Search -> search.value
        Tab.Studio -> studio.value
    }
    fun setStack(tab: Tab, value: List<String>) {
        when (tab) {
            Tab.Home -> home.value = value.ifEmpty { listOf("Home") }
            Tab.Library -> libraryStack.value = value.ifEmpty { listOf("Library") }
            Tab.Search -> search.value = value.ifEmpty { listOf("Search") }
            Tab.Studio -> studio.value = value.ifEmpty { listOf("Studio") }
        }
    }
    fun goBack() {
        when {
            overlays.isNotEmpty() -> overlays = overlays.dropLast(1)
            stack(selectedTab).size > 1 -> setStack(selectedTab, stack(selectedTab).dropLast(1))
            selectedTab != Tab.Home -> activeTabName = Tab.Home.name
        }
    }
    fun openPage(route: String, owner: Tab, overlay: Boolean) {
        if (overlay) overlays = overlays + route else setStack(owner, stack(owner) + route)
    }
    fun navigateToSection(section: Section, owner: Tab, overlay: Boolean) {
        val route = when (section) {
            Section.Playlists -> "Playlists"
            Section.Artists -> "Artists"
            Section.Albums -> "Albums"
            Section.Genres -> "Genres"
            Section.Songs -> "Songs"
            Section.Folders -> "Folders"
        }
        if (!overlay && owner == Tab.Home) {
            activeTabName = Tab.Library.name
            setStack(Tab.Library, listOf("Library", route))
        } else openPage(route, owner, overlay)
    }
    fun browseActions(owner: Tab, overlay: Boolean) = BrowseActions(
        back = ::goBack,
        section = { navigateToSection(it, owner, overlay) },
        album = { openPage("Album|$it", owner, overlay) },
        artist = { openPage("Artist|$it", owner, overlay) },
        playlist = { openPage("Playlist|$it", owner, overlay) },
        genre = { openPage("Genre|$it", owner, overlay) },
        folder = { openPage("Folder|${it.uri}", owner, overlay) },
        play = ::dispatchAction,
        more = { moreTrack = it },
        addToPlaylist = { if (it.isNotEmpty()) playlistTracks = it.distinctBy(Track::id) },
        chooseFolder = { folderPicker.launch(null) },
    )

    val browseState = BrowseState(
        library.music, playlists, library.folders, library.scanCount,
        playback.track?.id, settings.showFormats,
    )
    val favoriteIds = playlists.firstOrNull { it.id == FAVORITES }?.trackIds.orEmpty()
    val liked = playback.track?.id?.let(favoriteIds::contains) == true
    val currentOverlay = overlays.lastOrNull()
    val canBack = overlays.isNotEmpty() || stack(selectedTab).size > 1 || selectedTab != Tab.Home
    BackHandler(enabled = canBack, onBack = ::goBack)

    Box(Modifier.fillMaxSize().background(colors.surface)) {
        if (currentOverlay != null) {
            AnimatedContent(
                targetState = currentOverlay,
                transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
                label = "Overlay route",
            ) { route ->
                PageHost(
                    route = route,
                    browse = browseState,
                    playlists = playlists,
                    history = history,
                    playback = playback,
                    positionMs = positionMs,
                    settings = settings,
                    outputs = outputs,
                    liked = liked,
                    actions = browseActions(selectedTab, overlay = true),
                    expanded = expanded,
                    inOverlay = true,
                    openRoute = { openPage(it, selectedTab, overlay = true) },
                    back = ::goBack,
                    dispatch = ::dispatchAction, like = model::like,
                    changeSettings = model::changeSettings,
                    savePlaylist = model::savePlaylist,
                    deletePlaylist = model::deletePlaylist,
                    rescan = { model.rescan() },
                    forgetFolder = model::forgetFolder,
                    loadLyrics = model::lyrics,
                    copy = { text ->
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Rova track report", text))
                        model.message("Track report copied")
                    },
                    onSettings = { overlays = overlays + "Settings" },
                    onNotifications = {
                        context.startActivity(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
                    },
                )
            }
        } else if (rail) {
            Row(Modifier.fillMaxSize()) {
                TabBar(selectedTab, { tab ->
                    if (tab == selectedTab) setStack(tab, listOf(tab.root))
                    activeTabName = tab.name
                }, rail = true)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (expanded && selectedTab == Tab.Library && libraryStack.value.size > 1) {
                            Row(Modifier.fillMaxSize()) {
                                Box(Modifier.widthIn(min = 292.dp, max = 360.dp).fillMaxHeight()) {
                                    PageHost(
                                        route = "Library", browse = browseState, playlists = playlists, history = history,
                                        playback = playback, positionMs = positionMs, settings = settings, outputs = outputs,
                                        liked = liked, actions = browseActions(Tab.Library, overlay = false), expanded = true,
                                        inOverlay = false, openRoute = { openPage(it, Tab.Library, false) }, back = ::goBack,
                                        dispatch = ::dispatchAction, like = model::like, changeSettings = model::changeSettings,
                                        savePlaylist = model::savePlaylist, deletePlaylist = model::deletePlaylist,
                                        rescan = { model.rescan() }, forgetFolder = model::forgetFolder, loadLyrics = model::lyrics,
                                        copy = { model.message("Track report copied") }, onSettings = { overlays = overlays + "Settings" }, onNotifications = {
                                            context.startActivity(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                                                .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
                                        },
                                        masterPane = true,
                                    )
                                }
                                HorizontalDivider(Modifier.fillMaxHeight().width(1.dp))
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    PageHost(
                                        route = libraryStack.value.last(), browse = browseState, playlists = playlists, history = history,
                                        playback = playback, positionMs = positionMs, settings = settings, outputs = outputs,
                                        liked = liked, actions = browseActions(Tab.Library, overlay = false), expanded = true,
                                        inOverlay = false, openRoute = { openPage(it, Tab.Library, false) }, back = ::goBack,
                                        dispatch = ::dispatchAction, like = model::like, changeSettings = model::changeSettings,
                                        savePlaylist = model::savePlaylist, deletePlaylist = model::deletePlaylist,
                                        rescan = { model.rescan() }, forgetFolder = model::forgetFolder, loadLyrics = model::lyrics,
                                        copy = { text ->
                                            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Rova track report", text))
                                            model.message("Track report copied")
                                        }, onSettings = { overlays = overlays + "Settings" }, onNotifications = {
                                            context.startActivity(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                                                .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
                                        },
                                    )
                                }
                            }
                        } else {
                            PageHost(
                                route = stack(selectedTab).last(), browse = browseState, playlists = playlists, history = history,
                                playback = playback, positionMs = positionMs, settings = settings, outputs = outputs,
                                liked = liked, actions = browseActions(selectedTab, overlay = false), expanded = expanded,
                                inOverlay = false,
                                openRoute = { openPage(it, selectedTab, overlay = false) }, back = ::goBack,
                                dispatch = ::dispatchAction, like = model::like, changeSettings = model::changeSettings,
                                savePlaylist = model::savePlaylist, deletePlaylist = model::deletePlaylist,
                                rescan = { model.rescan() }, forgetFolder = model::forgetFolder, loadLyrics = model::lyrics,
                                copy = { text ->
                                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Rova track report", text))
                                    model.message("Track report copied")
                                }, onSettings = { overlays = overlays + "Settings" }, onNotifications = {
                                            context.startActivity(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                                                .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
                                        },
                            )
                        }
                    }
                    if (playback.track != null) MiniPlayer(playback, positionMs, ::dispatchAction,
                        expand = { overlays = listOf("Player") })
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    PageHost(
                        route = stack(selectedTab).last(), browse = browseState, playlists = playlists, history = history,
                        playback = playback, positionMs = positionMs, settings = settings, outputs = outputs,
                        liked = liked, actions = browseActions(selectedTab, overlay = false), expanded = false,
                        inOverlay = false, openRoute = { openPage(it, selectedTab, overlay = false) }, back = ::goBack,
                        dispatch = ::dispatchAction, like = model::like, changeSettings = model::changeSettings,
                        savePlaylist = model::savePlaylist, deletePlaylist = model::deletePlaylist,
                        rescan = { model.rescan() }, forgetFolder = model::forgetFolder, loadLyrics = model::lyrics,
                        copy = { text ->
                            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Rova track report", text))
                            model.message("Track report copied")
                        }, onSettings = { overlays = overlays + "Settings" }, onNotifications = {
                                            context.startActivity(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                                                .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
                                        },
                    )
                }
                if (playback.track != null) MiniPlayer(playback, positionMs, ::dispatchAction,
                    expand = { overlays = listOf("Player") })
                TabBar(selectedTab, { tab ->
                    if (tab == selectedTab) setStack(tab, listOf(tab.root))
                    activeTabName = tab.name
                }, rail = false)
            }
        }
        SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp)
            .padding(bottom = if (currentOverlay != null) 8.dp else if (rail) 8.dp else if (playback.track != null) 148.dp else 84.dp))
    }

    if (moreTrack != null) {
        val track = moreTrack!!
        ModalBottomSheet(onDismissRequest = { moreTrack = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(bottom = 24.dp)) {
                Text(track.title, style = type.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = type.bodyMedium, color = colors.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                MenuRow("Play next", "After the current track", RovaIcons.Next) {
                    moreTrack = null; dispatchAction(PlayerAction.Enqueue(track, next = true))
                }
                MenuRow("Add to queue", "Play after upcoming songs", RovaIcons.Queue) {
                    moreTrack = null; dispatchAction(PlayerAction.Enqueue(track, next = false))
                }
                MenuRow("Add to playlist", icon = RovaIcons.Playlist) {
                    moreTrack = null; playlistTracks = listOf(track)
                }
                MenuRow("Track information", icon = RovaIcons.Info) {
                    moreTrack = null
                    val route = "Info|${track.id}"
                    if (currentOverlay != null) overlays = overlays + route
                    else setStack(selectedTab, stack(selectedTab) + route)
                }
            }
        }
    }
    playlistTracks?.let { tracks ->
        PlaylistPicker(
            tracks = tracks, playlists = playlists,
            close = { playlistTracks = null },
            add = { playlist -> model.savePlaylist(playlist.add(tracks.map(Track::id))); playlistTracks = null },
            create = { newPlaylistTracks = tracks; playlistTracks = null; createPlaylistForTracks = true },
        )
    }
    if (createPlaylistForTracks) {
        val tracks = newPlaylistTracks.orEmpty()
        PlaylistNameDialog(null, { createPlaylistForTracks = false; newPlaylistTracks = null }) { name ->
            model.savePlaylist(Playlist(UUID.randomUUID().toString(), name, tracks.map(Track::id), System.currentTimeMillis()))
            createPlaylistForTracks = false
            newPlaylistTracks = null
        }
    }
}

private val Tab.root: String get() = when (this) {
    Tab.Home -> "Home"
    Tab.Library -> "Library"
    Tab.Search -> "Search"
    Tab.Studio -> "Studio"
}

@Composable
private fun PageHost(
    route: String,
    browse: BrowseState,
    playlists: List<Playlist>,
    history: List<String>,
    playback: Playback,
    positionMs: StateFlow<Long>,
    settings: Settings,
    outputs: List<AudioOutput>,
    liked: Boolean,
    actions: BrowseActions,
    expanded: Boolean,
    inOverlay: Boolean,
    openRoute: (String) -> Unit,
    back: () -> Unit,
    dispatch: (PlayerAction) -> Unit,
    like: (Track) -> Unit,
    changeSettings: (Settings) -> Unit,
    savePlaylist: (Playlist) -> Unit,
    deletePlaylist: (Playlist) -> Unit,
    rescan: () -> Unit,
    forgetFolder: (MusicFolder) -> Unit,
    loadLyrics: suspend (Track) -> List<LyricLine>,
    copy: (String) -> Unit,
    onSettings: () -> Unit,
    onNotifications: () -> Unit,
    masterPane: Boolean = false,
    nativeDspAvailable: Boolean = RustAudioEngine.available,
) {
    val page = route.substringBefore('|')
    val id = route.substringAfter('|', "")
    when (page) {
        "Home" -> HomeScreen(browse, actions, history, playback, positionMs,
            onExpand = { if (playback.track != null) openRoute("Player") },
            onToggle = { dispatch(PlayerAction.Toggle) }, onSettings = onSettings)
        "Library" -> LibraryScreen(browse, actions, masterPane)
        "Search" -> SearchScreen(browse, actions)
        "Playlists" -> PlaylistsScreen(browse, actions, savePlaylist)
        "Artists" -> ArtistsScreen(browse, actions)
        "Albums" -> AlbumsScreen(browse, actions, history)
        "Genres" -> GenresScreen(browse, actions)
        "Genre" -> browse.music.byGenre[id]?.let { GenreScreen(it, browse, actions) }
            ?: MissingPage("Genre is no longer in this library.", back)
        "Songs" -> SongsScreen(browse, actions)
        "Folders" -> FoldersScreen(browse, actions, rescan, forgetFolder)
        "Album" -> browse.music.byAlbum[id]?.let { AlbumScreen(it, browse, actions, settings.tintArtwork) }
            ?: MissingPage("Album is no longer in this library.", back)
        "Artist" -> browse.music.artists.firstOrNull { it.name == id }?.let { ArtistScreen(it, browse, actions) }
            ?: MissingPage("Artist is no longer in this library.", back)
        "Playlist" -> playlists.firstOrNull { it.id == id }?.let {
            PlaylistScreen(it, browse, actions, savePlaylist, deletePlaylist)
        } ?: MissingPage("Playlist is no longer available.", back)
        "Folder" -> browse.folders.firstOrNull { it.uri == id }?.let { SongsScreen(browse, actions, it) }
            ?: MissingPage("Folder access is no longer available.", back)
        "Player" -> playback.track?.let { track ->
            NowPlayingScreen(playback, positionMs, liked, settings.tintArtwork,
                outputs.firstOrNull { it.active }?.name, dispatch,
                PlayerLinks(
                    close = back,
                    album = { openRoute("Album|${track.albumId}") },
                    artist = { openRoute("Artist|${track.artist}") },
                    more = { actions.more(track) },
                    like = { like(track) },
                    info = { openRoute("Info|${track.id}") },
                    output = { openRoute("OutputPlayer") },
                    lyrics = { openRoute("Lyrics") },
                    studio = { openRoute("StudioPlayer") },
                    queue = { openRoute("Queue") },
                ), expanded = expanded)
        } ?: MissingPage("Play a song to open the player.", back)
        "Lyrics" -> playback.track?.let { track ->
            val lines by produceState<List<LyricLine>?>(null, track.id) { value = loadLyrics(track) }
            LyricsScreen(playback, positionMs, lines, settings.tintArtwork, dispatch, back) { openRoute("Queue") }
        } ?: MissingPage("Play a song to view lyrics.", back)
        "Queue" -> QueueScreen(playback, settings.tintArtwork, dispatch, back)
        "Studio", "StudioPlayer", "StudioSettings" -> StudioScreen(
            playback.track, outputs, settings, nativeDspAvailable,
            equalizer = { openRoute("Equalizer${route.removePrefix("Studio")}") },
            effects = { openRoute("Effects${route.removePrefix("Studio")}") },
            devices = { openRoute("Output${route.removePrefix("Studio")}") },
            info = { playback.track?.let { openRoute("Info|${it.id}") } },
        )
        "Equalizer", "EqualizerPlayer", "EqualizerSettings" -> EqualizerScreen(settings.dsp, { settings.copy(dsp = it).also(changeSettings) }, back)
        "Effects", "EffectsPlayer", "EffectsSettings" -> EffectsScreen(settings, nativeDspAvailable, changeSettings, back) {
            openRoute("Equalizer${route.removePrefix("Effects")}")
        }
        "Output", "OutputPlayer", "OutputSettings" -> OutputScreen(outputs, back)
        "Info" -> browse.music.byId[id]?.let { TrackInfoScreen(it, outputs, settings, nativeDspAvailable, copy, back) }
            ?: MissingPage("This track is no longer in your library.", back)
        "Settings" -> SettingsScreen(
            settings, changeSettings, browse.folders.size, browse.scanCount != null,
            folders = { openRoute("FoldersSettings") },
            rescan = { rescan() },
            effects = { openRoute("EffectsSettings") },
            studio = { openRoute("StudioSettings") },
            devices = { openRoute("OutputSettings") },
            notifications = onNotifications,
            licenses = { openRoute("Licenses") },
            back = back,
        )
        "FoldersSettings" -> FoldersScreen(browse, actions, rescan, forgetFolder)
        "Licenses" -> LicensesScreen(back, openRoute)
        "License" -> LicenseTextScreen(id, back)
        else -> MissingPage("This page is not available.", back)
    }
}

@Composable
private fun MissingPage(message: String, back: () -> Unit) {
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        BackBar(back)
        Hint(message, Modifier.padding(horizontal = gutter))
    }
}

@Composable
private fun PlaylistPicker(
    tracks: List<Track>, playlists: List<Playlist>, close: () -> Unit,
    add: (Playlist) -> Unit, create: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (tracks.size == 1) "Add to playlist" else "Add ${count(tracks.size, "song")} to playlist") },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).rovaClick(onClick = create),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Glyph(RovaIcons.Add, tint = colors.primary)
                        Text("New playlist", style = type.bodyLarge, color = colors.primary)
                    }
                    HorizontalDivider()
                }
                items(playlists, key = { it.id }) { playlist ->
                    val existing = tracks.count { it.id in playlist.trackIds }
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).rovaClick(onClick = { add(playlist) }),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(playlist.name, style = type.bodyLarge)
                            Text(if (existing > 0) "${count(existing, "song")} already added" else count(playlist.trackIds.size, "song"),
                                style = type.bodySmall, color = colors.onSurfaceVariant)
                        }
                        Glyph(RovaIcons.Chevron, 18.dp, colors.outline)
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } },
    )
}

@Composable
private fun LicensesScreen(back: () -> Unit, open: (String) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackBar(back)
        Column(Modifier.padding(horizontal = gutter).padding(top = 14.dp, bottom = 32.dp)) {
            ScreenTitle("Open-source licences")
            Hint("Rova Player includes these open-source components.")
            MenuRow("AndroidX and Media3", "Apache License 2.0") { open("License|apache") }
            HorizontalDivider()
            MenuRow("FFmpeg audio decoder", "FFmpeg n6.0 · LGPL 2.1 or later") { open("License|ffmpeg") }
            HorizontalDivider()
            MenuRow("Inter", "SIL Open Font License 1.1") { open("License|inter") }
            MenuRow("Inter Tight", "SIL Open Font License 1.1") { open("License|inter_tight") }
            HorizontalDivider()
            MenuRow("JetBrains Mono", "SIL Open Font License 1.1") { open("License|jetbrains_mono") }
            Hint("The matching FFmpeg LGPL source and relink bundle accompanies distributable APK builds.")
            Hint("Full license texts are included in the Rova Player source and app resources.")
        }
    }
}

@Composable
private fun LicenseTextScreen(name: String, back: () -> Unit) {
    val context = LocalContext.current
    val resource = when (name.lowercase()) {
        "apache" -> R.raw.apache_license
        "ffmpeg" -> R.raw.ffmpeg_lgpl_license
        "inter" -> DesignResources.raw.inter_license
        "inter_tight" -> DesignResources.raw.inter_tight_license
        else -> DesignResources.raw.jetbrains_mono_license
    }
    val text by produceState("", resource) {
        value = runCatching { context.resources.openRawResource(resource).bufferedReader().use { it.readText() } }
            .getOrDefault("License text is included with the app source.")
    }
    Column(Modifier.fillMaxSize()) {
        BackBar(back)
        Column(Modifier.padding(horizontal = gutter).padding(top = 12.dp)) {
            ScreenTitle(when (name.lowercase()) {
                "apache" -> "Apache 2.0"
                "ffmpeg" -> "FFmpeg · LGPL 2.1+"
                "inter_tight" -> "Inter Tight · OFL 1.1"
                "inter" -> "Inter · OFL 1.1"
                else -> "JetBrains Mono · OFL 1.1"
            })
            Text(text, Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                style = type.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}
