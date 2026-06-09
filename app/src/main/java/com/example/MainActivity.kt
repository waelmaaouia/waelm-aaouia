package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.model.Presets
import com.example.model.Song
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.MusicPlayerUiState
import com.example.viewmodel.MusicPlayerViewModel
import com.example.viewmodel.PlayerCommand
import com.example.viewmodel.SearchState
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val viewModel: MusicPlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize()
                ) { innerPadding ->
                    MusicPlayerScreen(
                        viewModel = viewModel,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }
        }
    }
}

@Composable
fun MusicPlayerScreen(
    viewModel: MusicPlayerViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current

    // Tab control ("Player", "Online", "Library")
    var selectedTab by remember { mutableStateOf("Player") }

    // Local shuffle and repeat flags for visual state
    var isShuffleEnabled by remember { mutableStateOf(false) }
    var isRepeatEnabled by remember { mutableStateOf(false) }

    // --- Dual Audio Player Setup (Local Device Storage) ---
    val localPlayer = remember { android.media.MediaPlayer() }
    DisposableEffect(Unit) {
        onDispose {
            try {
                localPlayer.release()
            } catch (e: Exception) {
                // ignore
            }
        }
    }

    val isLocal = state.currentSong.id.startsWith("local_") || state.currentSong.youtubeVideoId.startsWith("content://")

    // File picker launcher using OS Document Picker bypassed of restrictions
    val pickAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
        onResult = { uris ->
            uris.forEach { uri ->
                val song = resolveLocalUri(context, uri)
                if (song != null) {
                    viewModel.addSongToPlaylist(song)
                }
            }
        }
    )

    // Load and play active local track or manage transitions
    LaunchedEffect(state.currentSong) {
        if (isLocal) {
            try {
                localPlayer.reset()
                localPlayer.setDataSource(context, android.net.Uri.parse(state.currentSong.youtubeVideoId))
                // Run prepare on background thread to avoid UI lag/freeze
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    localPlayer.prepare()
                }
                viewModel.onDurationReceived(localPlayer.duration / 1000f)
                viewModel.onPlaybackTimeUpdated(0f)
                
                localPlayer.setOnCompletionListener {
                    viewModel.nextSong()
                }
                
                if (state.isPlaying) {
                    localPlayer.start()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        } else {
            if (localPlayer.isPlaying) {
                try {
                    localPlayer.stop()
                } catch (e: Exception) {
                    // ignore
                }
            }
        }
    }

    // Sync local player Play/Pause state changes
    LaunchedEffect(state.isPlaying) {
        if (isLocal) {
            try {
                if (state.isPlaying) {
                    if (!localPlayer.isPlaying) {
                        localPlayer.start()
                    }
                } else {
                    if (localPlayer.isPlaying) {
                        localPlayer.pause()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // Periodic time progress collector for local player
    LaunchedEffect(state.isPlaying, state.currentSong) {
        if (isLocal && state.isPlaying) {
            while (true) {
                try {
                    val pos = localPlayer.currentPosition / 1000f
                    viewModel.onPlaybackTimeUpdated(pos)
                } catch (e: Exception) {
                    // ignore
                }
                kotlinx.coroutines.delay(500)
            }
        }
    }

    // Seek listener interface for local player
    LaunchedEffect(isLocal, localPlayer) {
        viewModel.playerCommands.collect { command ->
            if (isLocal) {
                when (command) {
                    is PlayerCommand.SeekTo -> {
                        try {
                            localPlayer.seekTo((command.seconds * 1000).toInt())
                            viewModel.onPlaybackTimeUpdated(command.seconds)
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                    else -> {}
                }
            }
        }
    }

    // --- Infinite rotation animation for background backlighting ---
    val infiniteTransition = rememberInfiniteTransition(label = "sleek_ambient_transition")
    val ambientAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(25000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ambient_angle_anim"
    )

    // Sleek Theme Colors
    val backgroundColor = Color(0xFF1A1C1E)      // Charcoal Dark
    val textPrimary = Color(0xFFE2E2E6)          // Modern white/light gray
    val textSecondary = Color(0xFFC2C6CF)        // Soft body slate
    val accentColor = Color(0xFFD0BCFF)          // Pastel Purple/Lavender
    val darkAccent = Color(0xFF381E72)           // Deep Dark Maroon/Purple
    val midAccent = Color(0xFF4F378B)            // Accent mid tone
    val darkCard = Color(0xFF1E1E1E)             // Solid card back

    var showVisualizerInWide by remember { mutableStateOf(true) }

    BoxWithConstraints(
        modifier = modifier
            .background(backgroundColor)
            .fillMaxSize()
    ) {
        val width = maxWidth
        val height = maxHeight
        val isWideScreen = width >= 600.dp || (width > height && height < 580.dp)

        // Hidden / minimized YouTube instance to manage audio stream
        Box(
            modifier = if (state.isVideoMode && selectedTab == "Player") {
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp)
                    .aspectRatio(16 / 9f)
                    .clip(RoundedCornerShape(24.dp))
                    .border(
                        width = 1.5.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(accentColor, darkAccent)
                        ),
                        shape = RoundedCornerShape(24.dp)
                    )
                    .align(Alignment.Center)
            } else {
                Modifier
                    .size(1.dp)
                    .align(Alignment.BottomEnd)
            }
        ) {
            YouTubePlayerContainer(state = state, viewModel = viewModel, isLocal = isLocal)
        }

        if (isWideScreen) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                // Left Pane: Music Visualizer Cover & Basic track info / seek bar
                Column(
                    modifier = Modifier
                        .weight(1.1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isLocal) "NOW PLAYING LOCAL SONG • الذاكرة الداخلية" else "NOW PLAYING FROM YOUTUBE",
                        style = TextStyle(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        ),
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )

                    // The Visualizer / Cover
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .aspectRatio(1f)
                                .padding(vertical = 4.dp)
                                .widthIn(max = 240.dp)
                                .heightIn(max = 240.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            // Backlight
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .rotate(3f)
                                    .background(
                                        brush = Brush.linearGradient(
                                            colors = listOf(accentColor, darkAccent, midAccent)
                                        ),
                                        shape = RoundedCornerShape(32.dp)
                                    )
                            )

                            // Container
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(32.dp))
                                    .background(Color(0xFF1E1E1E))
                                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(32.dp))
                                    .clickable { showVisualizerInWide = !showVisualizerInWide }
                            ) {
                                if (showVisualizerInWide) {
                                    NeonVisualizerCanvas(
                                        isPlaying = state.isPlaying,
                                        currentTime = state.currentTime,
                                        accentColor = accentColor,
                                        midAccent = midAccent,
                                        darkAccent = darkAccent,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    val isSongLocal = state.currentSong.id.startsWith("local_") || state.currentSong.youtubeVideoId.startsWith("content://")
                                    if (isSongLocal) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(
                                                    Brush.linearGradient(
                                                        colors = listOf(accentColor.copy(alpha = 0.5f), darkAccent, Color.Black)
                                                    )
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.MusicNote,
                                                contentDescription = "Local Song Vector Artwork",
                                                tint = accentColor,
                                                modifier = Modifier.size(64.dp)
                                            )
                                        }
                                    } else {
                                        AsyncImage(
                                            model = state.currentSong.thumbnail,
                                            contentDescription = "Song Image Cover",
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .blur(if (state.isPlaying) 0.dp else 4.dp),
                                            contentScale = ContentScale.Crop
                                        )
                                    }

                                    // Elegant black mask
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.verticalGradient(
                                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
                                                )
                                            )
                                    )
                                }

                                // Floating Visualizer Toggle Indicator/Badge inside the cover
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(12.dp)
                                        .size(28.dp)
                                        .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                                        .border(0.5.dp, Color.White.copy(alpha = 0.15f), CircleShape)
                                        .clickable { showVisualizerInWide = !showVisualizerInWide },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (showVisualizerInWide) Icons.Rounded.Image else Icons.Rounded.BarChart,
                                        contentDescription = "Switch artwork / visualizer view",
                                        tint = accentColor,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }

                                if (state.isPlaybackLoading) {
                                    PlaybackLoadingOverlay(
                                        accentColor = accentColor,
                                        darkAccent = darkAccent,
                                        textPrimary = textPrimary
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    // Title & Artist Typography
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = state.currentSong.title,
                            style = TextStyle(
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = state.currentSong.artist,
                            style = TextStyle(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    // Active sound seek bar
                    val currentDuration = if (state.duration > 0f) state.duration else 1f
                    val progress = (state.currentTime / currentDuration).coerceIn(0f, 1f)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Slider(
                            value = progress,
                            onValueChange = { scale ->
                                viewModel.seekTo(scale * state.duration)
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = accentColor,
                                activeTrackColor = accentColor,
                                inactiveTrackColor = Color(0xFF44474E),
                                activeTickColor = Color.Transparent,
                                inactiveTickColor = Color.Transparent
                            ),
                            modifier = Modifier.height(24.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = formatTime(state.currentTime),
                                color = textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = formatTime(state.duration),
                                color = textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Right Pane: Active tab navigation & content & controls
                Column(
                    modifier = Modifier
                        .weight(1.4f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // Nav Tabs
                    SleekBottomNavigation(
                        selectedTab = selectedTab,
                        onTabSelected = { selectedTab = it },
                        accentColor = accentColor,
                        textSecondary = textSecondary,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    // Tab contents
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        when (selectedTab) {
                            "Player" -> {
                                // Instead of a redundant player screen, we show the current Playlist queue
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Text(
                                        text = "قائمة الانتظار الحالية • Active Queue",
                                        color = textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(bottom = 6.dp)
                                    )
                                    if (state.playlist.isEmpty()) {
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "القائمة فارغة. ابحث عن الأغاني أو استوردها!",
                                                color = textSecondary,
                                                fontSize = 12.sp
                                            )
                                        }
                                    } else {
                                        LazyColumn(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            items(state.playlist) { song ->
                                                val isCurrent = state.currentSong.youtubeVideoId == song.youtubeVideoId
                                                SleekSongItem(
                                                    song = song,
                                                    isCurrent = isCurrent,
                                                    accentColor = accentColor,
                                                    onClick = { viewModel.loadSong(song) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            "Online" -> {
                                SleekOnlineView(
                                    state = state,
                                    viewModel = viewModel,
                                    accentColor = accentColor,
                                    textPrimary = textPrimary,
                                    textSecondary = textSecondary
                                )
                            }
                            "Library" -> {
                                SleekLibraryView(
                                    state = state,
                                    viewModel = viewModel,
                                    accentColor = accentColor,
                                    textPrimary = textPrimary,
                                    textSecondary = textSecondary,
                                    onAddLocalSongsClick = { pickAudioLauncher.launch("audio/*") }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    // Playback actions
                    SleekPlaybackControls(
                        state = state,
                        viewModel = viewModel,
                        isShuffleEnabled = isShuffleEnabled,
                        isRepeatEnabled = isRepeatEnabled,
                        onShuffleToggle = { isShuffleEnabled = !isShuffleEnabled },
                        onRepeatToggle = { isRepeatEnabled = !isRepeatEnabled },
                        accentColor = accentColor,
                        darkAccent = darkAccent,
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            // Standard Structural Column for portrait phone sizes (unchanged, just nested inside our else block)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 1. Sleek Header
                SleekHeader(
                    title = if (isLocal) "NOW PLAYING LOCAL SONG • الذاكرة الداخلية" else "NOW PLAYING FROM YOUTUBE",
                    subtitle = state.currentSong.title,
                    onLeftClick = { viewModel.toggleVideoMode() },
                    isVideoIcon = state.isVideoMode,
                    onRightClick = { viewModel.toggleMute() },
                    isMuted = state.isMuted
                )

                // 2. Main Tab View Area
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (selectedTab) {
                        "Player" -> {
                            SleekPlayerView(
                                state = state,
                                viewModel = viewModel,
                                accentColor = accentColor,
                                darkAccent = darkAccent,
                                midAccent = midAccent,
                                textPrimary = textPrimary,
                                textSecondary = textSecondary,
                                isTransitionAngle = ambientAngle
                            )
                        }
                        "Online" -> {
                            SleekOnlineView(
                                state = state,
                                viewModel = viewModel,
                                accentColor = accentColor,
                                textPrimary = textPrimary,
                                textSecondary = textSecondary
                            )
                        }
                        "Library" -> {
                            SleekLibraryView(
                                state = state,
                                viewModel = viewModel,
                                accentColor = accentColor,
                                textPrimary = textPrimary,
                                textSecondary = textSecondary,
                                onAddLocalSongsClick = { pickAudioLauncher.launch("audio/*") }
                            )
                        }
                    }
                }

                // 3. Persistent Footer Controls and Navigation
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                ) {
                    // Persistent Playback Seeker for non-Player screens (so users can track progress while browsing)
                    if (selectedTab != "Player") {
                        val songDuration = if (state.duration > 0f) state.duration else 1f
                        val progress = (state.currentTime / songDuration).coerceIn(0f, 1f)
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${state.currentSong.title} • ${formatTime(state.currentTime)}",
                                    color = textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = formatTime(state.duration),
                                    color = textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Slider(
                                value = progress,
                                onValueChange = { scale ->
                                    viewModel.seekTo(scale * state.duration)
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = accentColor,
                                    activeTrackColor = accentColor,
                                    inactiveTrackColor = Color(0xFF44474E),
                                    activeTickColor = Color.Transparent,
                                    inactiveTickColor = Color.Transparent
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }
                    }

                    SleekPlaybackControls(
                        state = state,
                        viewModel = viewModel,
                        isShuffleEnabled = isShuffleEnabled,
                        isRepeatEnabled = isRepeatEnabled,
                        onShuffleToggle = { isShuffleEnabled = !isShuffleEnabled },
                        onRepeatToggle = { isRepeatEnabled = !isRepeatEnabled },
                        accentColor = accentColor,
                        darkAccent = darkAccent,
                        textPrimary = textPrimary,
                        textSecondary = textSecondary
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    SleekBottomNavigation(
                        selectedTab = selectedTab,
                        onTabSelected = { selectedTab = it },
                        accentColor = accentColor,
                        textSecondary = textSecondary
                    )
                }
            }
        }
    }
}

@Composable
fun SleekHeader(
    title: String,
    subtitle: String,
    onLeftClick: () -> Unit,
    isVideoIcon: Boolean,
    onRightClick: () -> Unit,
    isMuted: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Expand/Video toggle circular button
        IconButton(
            onClick = onLeftClick,
            modifier = Modifier
                .size(40.dp)
                .background(Color(0xFF282A2F), CircleShape)
                .testTag("hdr_left_btn")
        ) {
            Icon(
                imageVector = if (isVideoIcon) Icons.Rounded.Audiotrack else Icons.Rounded.Videocam,
                contentDescription = "Toggle screen mode",
                tint = Color(0xFFD0BCFF),
                modifier = Modifier.size(20.dp)
            )
        }

        // Center labels
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
        ) {
            Text(
                text = title,
                style = TextStyle(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.SansSerif,
                    letterSpacing = 1.5.sp
                ),
                color = Color(0xFFC2C6CF),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = TextStyle(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = Color(0xFFD0BCFF),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }

        // Mute shortcut circular button
        IconButton(
            onClick = onRightClick,
            modifier = Modifier
                .size(40.dp)
                .background(Color(0xFF282A2F), CircleShape)
                .testTag("hdr_right_btn")
        ) {
            Icon(
                imageVector = if (isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                contentDescription = "Mute status",
                tint = if (isMuted) Color.Red else Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun SleekPlayerView(
    state: MusicPlayerUiState,
    viewModel: MusicPlayerViewModel,
    accentColor: Color,
    darkAccent: Color,
    midAccent: Color,
    textPrimary: Color,
    textSecondary: Color,
    isTransitionAngle: Float
) {
    var showVisualizer by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // Cover artwork area or embedded video container
        Box(
            modifier = Modifier
                .weight(1.3f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            if (state.isVideoMode) {
                // Video embed centered properly
                Spacer(modifier = Modifier.height(16.dp))
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .aspectRatio(1f)
                        .padding(8.dp)
                        .widthIn(max = 280.dp)
                        .heightIn(max = 280.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Modern 3-degree rotated backlight shadow matching Sleek Interface spec
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .rotate(3f)
                            .background(
                                brush = Brush.linearGradient(
                                    colors = listOf(accentColor, darkAccent, midAccent)
                                ),
                                shape = RoundedCornerShape(48.dp)
                            )
                    )

                    // Foreground Album container
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(48.dp))
                            .background(Color(0xFF1E1E1E))
                            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(48.dp))
                            .clickable { showVisualizer = !showVisualizer }
                    ) {
                        if (showVisualizer) {
                            NeonVisualizerCanvas(
                                isPlaying = state.isPlaying,
                                currentTime = state.currentTime,
                                accentColor = accentColor,
                                midAccent = midAccent,
                                darkAccent = darkAccent,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            val isSongLocal = state.currentSong.id.startsWith("local_") || state.currentSong.youtubeVideoId.startsWith("content://")
                            if (isSongLocal) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.linearGradient(
                                                colors = listOf(accentColor.copy(alpha = 0.5f), darkAccent, Color.Black)
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MusicNote,
                                        contentDescription = "Local Song Vector Artwork",
                                        tint = accentColor,
                                        modifier = Modifier.size(96.dp)
                                    )
                                }
                            } else {
                                AsyncImage(
                                    model = state.currentSong.thumbnail,
                                    contentDescription = "Song Image Cover",
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .blur(if (state.isPlaying) 0.dp else 4.dp),
                                    contentScale = ContentScale.Crop
                                )
                            }

                            // Elegant black mask
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
                                        )
                                    )
                            )

                            // Pulse active soundwave lines at bottom left
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(24.dp)
                                    .height(44.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.Bottom
                            ) {
                                val delays = listOf(0, 200, 400, 150, 300)
                                for (i in 0 until 5) {
                                    val trans = rememberInfiniteTransition(label = "sleek_pulse_${i}")
                                    val hFraction by trans.animateFloat(
                                        initialValue = 0.2f,
                                        targetValue = 1.0f,
                                        animationSpec = infiniteRepeatable(
                                            animation = tween(450 + delays[i], easing = FastOutSlowInEasing),
                                            repeatMode = RepeatMode.Reverse
                                        ),
                                        label = "pulse_height"
                                    )
                                    val heightVal = if (state.isPlaying) hFraction else 0.15f
                                    Box(
                                        modifier = Modifier
                                            .width(4.dp)
                                            .fillMaxHeight(heightVal)
                                            .background(accentColor, RoundedCornerShape(2.dp))
                                    )
                                }
                            }
                        }

                        // Floating Visualizer Toggle Indicator/Badge inside the cover
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(16.dp)
                                .size(32.dp)
                                .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                                .border(0.5.dp, Color.White.copy(alpha = 0.15f), CircleShape)
                                .clickable { showVisualizer = !showVisualizer },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (showVisualizer) Icons.Rounded.Image else Icons.Rounded.BarChart,
                                contentDescription = "Switch artwork / visualizer view",
                                tint = accentColor,
                                modifier = Modifier.size(16.dp)
                              )
                        }

                        if (state.isPlaybackLoading) {
                            PlaybackLoadingOverlay(
                                accentColor = accentColor,
                                darkAccent = darkAccent,
                                textPrimary = textPrimary
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Typography Section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.5f),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = state.currentSong.title,
                style = TextStyle(
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                ),
                color = textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${state.currentSong.artist} • Online YouTube Stream",
                style = TextStyle(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Dedicated Slider for Player Screen
        val currentDuration = if (state.duration > 0f) state.duration else 1f
        val progress = (state.currentTime / currentDuration).coerceIn(0f, 1f)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.4f),
            verticalArrangement = Arrangement.Center
        ) {
            Slider(
                value = progress,
                onValueChange = { scale ->
                    viewModel.seekTo(scale * state.duration)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("playback_progress_slider"),
                colors = SliderDefaults.colors(
                    thumbColor = accentColor,
                    activeTrackColor = accentColor,
                    inactiveTrackColor = Color(0xFF44474E),
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent
                )
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatTime(state.currentTime),
                    color = textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = formatTime(state.duration),
                    color = textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun SleekOnlineView(
    state: MusicPlayerUiState,
    viewModel: MusicPlayerViewModel,
    accentColor: Color,
    textPrimary: Color,
    textSecondary: Color
) {
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp)
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        // Glowing border Search Input Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(25.dp))
                .background(Color(0xFF282A2F))
                .border(
                    width = 1.2.dp,
                    color = accentColor.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(25.dp)
                )
                .padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = "Search YouTube",
                tint = accentColor,
                modifier = Modifier.size(24.dp)
            )

            Spacer(modifier = Modifier.width(8.dp))

            TextField(
                value = state.searchQuery,
                onValueChange = { viewModel.updateSearchQuery(it) },
                placeholder = {
                    Text(
                        text = "ابحث عن أي أغنية في يوتيوب...",
                        color = textSecondary.copy(alpha = 0.6f),
                        fontSize = 14.sp
                    )
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = textPrimary,
                    unfocusedTextColor = textPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("search_text_input"),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    viewModel.performSearch()
                    keyboardController?.hide()
                })
            )

            if (state.searchQuery.isNotEmpty()) {
                IconButton(
                    onClick = { viewModel.clearSearch() },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Clear search query",
                        tint = textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Button(
                onClick = {
                    viewModel.performSearch()
                    keyboardController?.hide()
                },
                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                contentPadding = PaddingValues(horizontal = 16.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text(
                    text = "بحث",
                    color = Color(0xFF381E72),
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Toggle state view
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (val searchState = state.searchState) {
                is SearchState.Idle -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Explore,
                            contentDescription = "Search state logo",
                            tint = accentColor.copy(alpha = 0.25f),
                            modifier = Modifier.size(80.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "ابحث عن مفضلاتك الموسيقية",
                            color = textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "ادخل اسم الأغنية أو التراك وسيقوم المحرك بجلبه لك فوراً من خوادم YouTube وبدء تشغيله",
                            color = textSecondary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 32.dp)
                        )
                    }
                }
                is SearchState.Loading -> {
                    SleekSearchSkeletonList(accentColor = accentColor)
                }
                is SearchState.Error -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = searchState.message,
                            color = Color.Red,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                is SearchState.Success -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(searchState.results) { song ->
                            SleekSearchResultRow(
                                song = song,
                                accentColor = accentColor,
                                onClick = {
                                    viewModel.addSongToPlaylist(song)
                                    viewModel.clearSearch()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SleekSearchResultRow(
    song: Song,
    accentColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF282A2F))
            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = song.thumbnail,
            contentDescription = "Search Result Image",
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = song.artist,
                color = Color(0xFFC2C6CF),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Button(
            onClick = onClick,
            colors = ButtonDefaults.buttonColors(containerColor = accentColor),
            shape = RoundedCornerShape(16.dp),
            contentPadding = PaddingValues(horizontal = 14.dp),
            modifier = Modifier.height(32.dp)
        ) {
            Text("تشغيل", color = Color(0xFF381E72), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun SleekLibraryView(
    state: MusicPlayerUiState,
    viewModel: MusicPlayerViewModel,
    accentColor: Color,
    textPrimary: Color,
    textSecondary: Color,
    onAddLocalSongsClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "مكتبتك الموسيقية",
                    color = textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "شغل مفضلاتك أو أضف ملفات صوتية من جهازك",
                    color = textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Normal
                )
            }
            
            Button(
                onClick = onAddLocalSongsClick,
                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = "Import from internal storage",
                    tint = Color(0xFF381E72),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "إستيراد",
                    color = Color(0xFF381E72),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.playlist) { song ->
                val isCurrent = state.currentSong.youtubeVideoId == song.youtubeVideoId
                SleekSongItem(
                    song = song,
                    isCurrent = isCurrent,
                    accentColor = accentColor,
                    onClick = { viewModel.loadSong(song) }
                )
            }
        }
    }
}

@Composable
fun SleekSongItem(
    song: Song,
    isCurrent: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (isCurrent) accentColor.copy(alpha = 0.15f) else Color(0xFF282A2F))
            .border(
                width = 1.dp,
                color = if (isCurrent) accentColor.copy(alpha = 0.5f) else Color.Transparent,
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val isSongLocal = song.id.startsWith("local_") || song.youtubeVideoId.startsWith("content://")
        if (isSongLocal) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(accentColor, Color(0xFF381E72))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = "Local Audio File",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        } else {
            AsyncImage(
                model = song.thumbnail,
                contentDescription = "Library Row Cover",
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp)),
                contentScale = ContentScale.Crop
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = if (isCurrent) accentColor else Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = song.artist,
                color = if (isCurrent) accentColor.copy(alpha = 0.7f) else Color(0xFFC2C6CF),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (isCurrent) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Selected Track Playing Indicator",
                tint = accentColor,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
fun SleekPlaybackControls(
    state: MusicPlayerUiState,
    viewModel: MusicPlayerViewModel,
    isShuffleEnabled: Boolean,
    isRepeatEnabled: Boolean,
    onShuffleToggle: () -> Unit,
    onRepeatToggle: () -> Unit,
    accentColor: Color,
    darkAccent: Color,
    textPrimary: Color,
    textSecondary: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Shuffle Button
        IconButton(
            onClick = onShuffleToggle,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Shuffle,
                contentDescription = "Shuffle setting",
                tint = if (isShuffleEnabled) accentColor else textSecondary,
                modifier = Modifier.size(24.dp)
            )
        }

        // Previous Button
        IconButton(
            onClick = { viewModel.previousSong() },
            modifier = Modifier
                .size(48.dp)
                .testTag("prev_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.SkipPrevious,
                contentDescription = "Skip to previous track",
                tint = textPrimary,
                modifier = Modifier.size(34.dp)
            )
        }

        // Sleek Squircle Play/Pause button (RoundedCornerShape 28.dp, background accentColor, size 80.dp)
        IconButton(
            onClick = { viewModel.togglePlayPause() },
            modifier = Modifier
                .size(80.dp)
                .background(accentColor, RoundedCornerShape(28.dp))
                .testTag("play_pause_button")
        ) {
            Icon(
                imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = "Play status command",
                tint = darkAccent,
                modifier = Modifier.size(42.dp)
            )
        }

        // Next Button
        IconButton(
            onClick = { viewModel.nextSong() },
            modifier = Modifier
                .size(48.dp)
                .testTag("next_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.SkipNext,
                contentDescription = "Skip to next track",
                tint = textPrimary,
                modifier = Modifier.size(34.dp)
            )
        }

        // Repeat Button
        IconButton(
            onClick = onRepeatToggle,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Repeat,
                contentDescription = "Repeat setting",
                tint = if (isRepeatEnabled) accentColor else textSecondary,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
fun SleekBottomNavigation(
    selectedTab: String,
    onTabSelected: (String) -> Unit,
    accentColor: Color,
    textSecondary: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding() // Clean handle for Android device gesture system pad
            .padding(top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val navItems = listOf(
            Triple("Player", Icons.Rounded.MusicNote, "Player"),
            Triple("Online", Icons.Rounded.Explore, "Online"),
            Triple("Library", Icons.Rounded.LibraryMusic, "Library")
        )

        navItems.forEach { (tabName, iconVec, labelTitle) ->
            val isSelected = selectedTab == tabName
            val colorTint = if (isSelected) accentColor else textSecondary

            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onTabSelected(tabName) }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = iconVec,
                    contentDescription = labelTitle,
                    tint = colorTint,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = labelTitle,
                    color = colorTint,
                    fontSize = 11.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun YouTubePlayerContainer(
    state: MusicPlayerUiState,
    viewModel: MusicPlayerViewModel,
    isLocal: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var playerRef by remember { mutableStateOf<YouTubePlayer?>(null) }

    // Declarative YouTube Song Sync: whenever currentSong.youtubeVideoId changes, load it!
    LaunchedEffect(state.currentSong.youtubeVideoId, playerRef) {
        val player = playerRef
        val videoId = state.currentSong.youtubeVideoId
        if (player != null && videoId.isNotEmpty() && !isLocal) {
            try {
                player.loadVideo(videoId, 0f)
                if (state.isPlaying) {
                    player.play()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // Declarative Play/Pause Sync for YouTube player
    LaunchedEffect(state.isPlaying, playerRef, isLocal) {
        val player = playerRef
        if (player != null) {
            try {
                if (isLocal) {
                    player.pause() // Keep YouTube player paused while playing local file
                } else {
                    if (state.isPlaying) {
                        player.play()
                    } else {
                        player.pause()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // Declarative Mute/Volume Sync for YouTube player
    LaunchedEffect(state.isMuted, playerRef) {
        val player = playerRef
        if (player != null && !isLocal) {
            try {
                player.setVolume(if (state.isMuted) 0 else 100)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // Synchronize SeekTo commands for YouTube player
    LaunchedEffect(playerRef) {
        playerRef?.let { player ->
            viewModel.playerCommands.collect { command ->
                if (!isLocal) {
                    when (command) {
                        is PlayerCommand.SeekTo -> {
                            try {
                                player.seekTo(command.seconds)
                            } catch (e: Exception) {
                                e.printStackTrace()
                            }
                        }
                        else -> {}
                    }
                }
            }
        }
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            YouTubePlayerView(ctx).apply {
                // Attach player view as companion observer to Activity lifecycle
                lifecycleOwner.lifecycle.addObserver(this)

                addYouTubePlayerListener(object : AbstractYouTubePlayerListener() {
                    override fun onReady(youTubePlayer: YouTubePlayer) {
                        playerRef = youTubePlayer
                        // Load active target track on initialize
                        if (!isLocal) {
                            youTubePlayer.cueVideo(state.currentSong.youtubeVideoId, 0f)
                            youTubePlayer.setVolume(if (state.isMuted) 0 else 100)

                            if (state.isPlaying) {
                                youTubePlayer.play()
                            }
                        }
                    }

                    override fun onStateChange(
                        youTubePlayer: YouTubePlayer,
                        state: PlayerConstants.PlayerState
                    ) {
                        if (!isLocal) {
                            val playStatus = state == PlayerConstants.PlayerState.PLAYING
                            viewModel.onPlayerStateChanged(playStatus)

                            when (state) {
                                PlayerConstants.PlayerState.BUFFERING -> {
                                    viewModel.setPlaybackLoading(true)
                                }
                                PlayerConstants.PlayerState.PLAYING, PlayerConstants.PlayerState.PAUSED -> {
                                    viewModel.setPlaybackLoading(false)
                                }
                                PlayerConstants.PlayerState.ENDED -> {
                                    viewModel.nextSong()
                                }
                                else -> {}
                            }
                        }
                    }

                    override fun onCurrentSecond(youTubePlayer: YouTubePlayer, second: Float) {
                        if (!isLocal) {
                            viewModel.onPlaybackTimeUpdated(second)
                        }
                    }

                    override fun onVideoDuration(youTubePlayer: YouTubePlayer, duration: Float) {
                        if (!isLocal) {
                            viewModel.onDurationReceived(duration)
                        }
                    }
                })
            }
        },
        update = { view ->
            // Update bindings safely if required
        }
    )
}

fun resolveLocalUri(context: android.content.Context, uri: android.net.Uri): Song? {
    var title = "أغنية محلية"
    val artist = "ذاكرة الجهاز"
    try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (nameIndex != -1 && cursor.moveToFirst()) {
                val rawName = cursor.getString(nameIndex) ?: ""
                // Strip file extension to make it look professional
                title = if (rawName.lastIndexOf('.') > 0) {
                    rawName.substring(0, rawName.lastIndexOf('.'))
                } else {
                    rawName
                }
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
    return Song(
        id = "local_${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}",
        title = title,
        artist = artist,
        youtubeVideoId = uri.toString(), // Store URI as the identifier for local storage!
        num = "L"
    )
}

fun formatTime(seconds: Float): String {
    val min = (seconds / 60).toInt()
    val sec = (seconds % 60).toInt()
    return String.format(Locale.getDefault(), "%02d:%02d", min, sec)
}

@Composable
fun NeonVisualizerCanvas(
    isPlaying: Boolean,
    currentTime: Float,
    accentColor: Color,
    midAccent: Color,
    darkAccent: Color,
    modifier: Modifier = Modifier
) {
    // We support 3 beautiful modes! Click on Visualizer container to toggle!
    var selectedMode by remember { mutableStateOf(0) } // 0 = Line Waves, 1 = Core Pulse Particles, 2 = Hardware Bars

    val infiniteTransition = rememberInfiniteTransition(label = "visualizer_waves")
    
    // Wave phase animation
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 2f * kotlin.math.PI.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(if (isPlaying) 2000 else 8000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    // Pulse scale animation for beat effect
    val beatScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isPlaying) 500 else 2000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "beat_scale"
    )

    // A list of random offset multipliers for the hardware bars
    val barAmplitudes = remember { List(20) { (0.4f + Math.random() * 0.6f).toFloat() } }
    
    Box(
        modifier = modifier
            .background(Color(0xFF121214))
            .clickable {
                // Toggle mode on click!
                selectedMode = (selectedMode + 1) % 3
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height
            
            when (selectedMode) {
                0 -> {
                    // --- MODE 0: Multi-layered glowing sine waves ---
                    val rowCount = 3
                    val waveSpacing = height / (rowCount + 1)
                    
                    for (row in 0 until rowCount) {
                        val rowY = waveSpacing * (row + 1)
                        val wavePath = androidx.compose.ui.graphics.Path()
                        wavePath.moveTo(0f, rowY)
                        
                        val waveColor = when (row % 3) {
                            0 -> accentColor
                            1 -> midAccent
                            else -> darkAccent
                        }
                        
                        for (x in 0..width.toInt() step 5) {
                            val xPos = x.toFloat()
                            val relativeX = xPos / width
                            // Base wave with primary frequency + sine noise
                            val frequency = 2f * kotlin.math.PI.toFloat() * 1.5f
                            val phaseShift = wavePhase * (if (row % 2 == 0) 1 else -1) + (row * 1.2f)
                            val playFactor = if (isPlaying) 1.0f else 0.15f
                            val amplitude = 30.dp.toPx() * playFactor * kotlin.math.sin(relativeX * kotlin.math.PI.toFloat())
                            
                            val yOffset = amplitude * kotlin.math.sin(relativeX * frequency + phaseShift)
                            
                            wavePath.lineTo(xPos, rowY + yOffset)
                        }
                        
                        drawPath(
                            path = wavePath,
                            color = waveColor,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 3.dp.toPx(),
                                cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                        )
                        
                        // Reflection wave (shadow glow underneath)
                        drawPath(
                            path = wavePath,
                            color = waveColor.copy(alpha = 0.25f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 8.dp.toPx(),
                                cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                        )
                    }
                }
                1 -> {
                    // --- MODE 1: Core Pulse & Floating Orbital Particles ---
                    val centerX = width / 2f
                    val centerY = height / 2f
                    
                    val centerRadius = 55.dp.toPx() * (if (isPlaying) beatScale else 0.98f)
                    
                    // Draw glowing radial backdrop
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accentColor.copy(alpha = 0.3f), Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(centerX, centerY),
                            radius = centerRadius * 2f
                        ),
                        radius = centerRadius * 2f,
                        center = androidx.compose.ui.geometry.Offset(centerX, centerY)
                    )
                    
                    // Draw outer orbit halo rings
                    drawCircle(
                        color = accentColor.copy(alpha = 0.4f),
                        radius = centerRadius * 1.3f,
                        center = androidx.compose.ui.geometry.Offset(centerX, centerY),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 1.5.dp.toPx(),
                            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                                intervals = floatArrayOf(20f, 15f),
                                phase = wavePhase * 15f
                            )
                        )
                    )
                    
                    drawCircle(
                        color = midAccent.copy(alpha = 0.5f),
                        radius = centerRadius * 1.6f,
                        center = androidx.compose.ui.geometry.Offset(centerX, centerY),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 1.dp.toPx(),
                            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                                intervals = floatArrayOf(10f, 10f),
                                phase = -wavePhase * 12f
                            )
                        )
                    )
                    
                    // Draw center pulse core
                    drawCircle(
                        brush = Brush.linearGradient(
                            colors = listOf(accentColor, darkAccent)
                        ),
                        radius = centerRadius * 0.85f,
                        center = androidx.compose.ui.geometry.Offset(centerX, centerY)
                    )
                    
                    // Errupting particle points
                    val particleCount = 24
                    val angleStep = (360f / particleCount)
                    
                    for (i in 0 until particleCount) {
                        val angleDeg = (i * angleStep) + (wavePhase * 8f)
                        val angleRad = Math.toRadians(angleDeg.toDouble())
                        
                        // Particle distance oscillates
                        val distProgress = (bytePulse(i, isPlaying, wavePhase) * 40.dp.toPx())
                        val totalDistance = centerRadius + distProgress
                        
                        val pX = centerX + (totalDistance * Math.cos(angleRad)).toFloat()
                        val pY = centerY + (totalDistance * Math.sin(angleRad)).toFloat()
                        
                        // Vary dot size dynamically
                        val dotSize = (3.dp.toPx() + (i % 3) * 1.5.dp.toPx()) * (if (isPlaying) 1.2f else 0.8f)
                        
                        drawCircle(
                            color = if (i % 2 == 0) accentColor else midAccent,
                            radius = dotSize,
                            center = androidx.compose.ui.geometry.Offset(pX, pY)
                        )
                        
                        // Light line connecting core to particle
                        drawLine(
                            color = accentColor.copy(alpha = 0.15f),
                            start = androidx.compose.ui.geometry.Offset(centerX, centerY),
                            end = androidx.compose.ui.geometry.Offset(pX, pY),
                            strokeWidth = 1.dp.toPx()
                        )
                    }
                }
                2 -> {
                    // --- MODE 2: Professional Glowing Hardware Spectrum Bars (20 channels) ---
                    val count = 20
                    val barSpacing = 4.dp.toPx()
                    val totalSpacing = barSpacing * (count - 1)
                    val availableWidth = width * 0.85f
                    val totalBarWidth = availableWidth - totalSpacing
                    val barWidth = totalBarWidth / count
                    
                    val startX = (width - availableWidth) / 2f
                    val maxHeight = height * 0.65f
                    
                    for (i in 0 until count) {
                        // Amplitude calculated dynamically by combining time phase, row frequency index and playback state
                        val stateFactor = if (isPlaying) 1.0f else 0.08f
                        val noise = kotlin.math.sin((wavePhase * 2f) + (i * 0.6f)) * 0.35f + 0.65f
                        val peakVal = barAmplitudes[i] * noise * stateFactor
                        val currentBarHeight = (maxHeight * peakVal).coerceIn(4.dp.toPx(), maxHeight)
                        
                        val xOffset = startX + i * (barWidth + barSpacing)
                        val yOffset = (height + maxHeight) / 2f - currentBarHeight
                        
                        // Neon styled rounded vertical bar with gradient
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(accentColor, midAccent, Color.Transparent)
                            ),
                            topLeft = androidx.compose.ui.geometry.Offset(xOffset, yOffset),
                            size = androidx.compose.ui.geometry.Size(barWidth, currentBarHeight),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                        
                        // Soft outer overlay drawing the glowing dots
                        drawCircle(
                            color = accentColor,
                            radius = barWidth / 2f,
                            center = androidx.compose.ui.geometry.Offset(xOffset + barWidth / 2f, yOffset)
                        )
                    }
                }
            }
        }
        
        // Transparent overlay with the Mode subtitle name that floats nicely
        val modeName = when (selectedMode) {
            0 -> "الأمواج النيونية المتدفقة • Wave Stream"
            1 -> "القلب البصري المتذبذب • Nebula Core"
            else -> "محلل الترددات الطيفي • Spectrum Bars"
        }
        
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                .border(0.5.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = modeName,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
        }
    }
}

// Inline helper for Nebula core math
fun bytePulse(index: Int, isPlaying: Boolean, phase: Float): Float {
    if (!isPlaying) return 0.2f
    val offset = index * 0.25f
    return (kotlin.math.sin(phase * 1.5f + offset) * 0.4f + 0.6f)
}

@Composable
fun ShimmerSkeletonItem(accentColor: Color) {
    val infiniteTransition = rememberInfiniteTransition(label = "skeleton_shimmer")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 0.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shimmer_alpha"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF282A2F))
            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(16.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Thumbnail mock
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accentColor.copy(alpha = alpha))
        )

        Spacer(modifier = Modifier.width(12.dp))

        // Text mock
        Column(modifier = Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.6f)
                    .height(16.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White.copy(alpha = alpha * 0.4f))
            )

            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth(0.4f)
                    .height(12.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White.copy(alpha = alpha * 0.2f))
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Action button mock
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(32.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(accentColor.copy(alpha = alpha * 0.5f))
        )
    }
}

@Composable
fun SleekSearchSkeletonList(accentColor: Color) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(6) {
            ShimmerSkeletonItem(accentColor = accentColor)
        }
    }
}

@Composable
fun PlaybackLoadingOverlay(
    accentColor: Color,
    darkAccent: Color,
    textPrimary: Color,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "playback_loading")
    val rotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing)
        ),
        label = "rotation"
    )
    val scale by infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.70f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
                contentAlignment = Alignment.Center
            ) {
                // Outer glowing circle
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .border(
                            width = 2.dp,
                            brush = Brush.sweepGradient(
                                colors = listOf(accentColor, darkAccent, accentColor)
                            ),
                            shape = CircleShape
                        )
                        .graphicsLayer {
                            rotationZ = rotation
                        }
                )
                
                // Inner spinning icon
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = "Loading track",
                    tint = accentColor,
                    modifier = Modifier
                        .size(32.dp)
                        .graphicsLayer {
                            rotationZ = -rotation * 0.5f
                        }
                )
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            
            Text(
                text = "جاري تهيئة الصوت والبث الفني...",
                color = textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            
            Text(
                text = "يرجى الانتظار لتحميل البث من سحابة YouTube",
                color = textPrimary.copy(alpha = 0.6f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp),
                textAlign = TextAlign.Center
            )
        }
    }
}

