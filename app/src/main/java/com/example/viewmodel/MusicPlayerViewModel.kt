package com.example.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.api.GeminiClient
import com.example.model.Presets
import com.example.model.Song
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface PlayerCommand {
    object Play : PlayerCommand
    object Pause : PlayerCommand
    data class SeekTo(val seconds: Float) : PlayerCommand
    data class LoadVideo(val videoId: String) : PlayerCommand
    data class SetVolume(val isMuted: Boolean) : PlayerCommand
}

sealed interface SearchState {
    object Idle : SearchState
    object Loading : SearchState
    data class Error(val message: String) : SearchState
    data class Success(val results: List<Song>) : SearchState
}

data class MusicPlayerUiState(
    val playlist: List<Song> = Presets.songs,
    val currentIndex: Int = 0,
    val currentSong: Song = Presets.songs[0],
    val isPlaying: Boolean = false,
    val currentTime: Float = 0f,
    val duration: Float = 0f,
    val isMuted: Boolean = false,
    val searchQuery: String = "",
    val searchState: SearchState = SearchState.Idle,
    val isVideoMode: Boolean = false, // If true, show YouTube video; else, show neon design circles.
    val isPlaybackLoading: Boolean = false
)

class MusicPlayerViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(MusicPlayerUiState())
    val uiState: StateFlow<MusicPlayerUiState> = _uiState.asStateFlow()

    private val _playerCommands = MutableSharedFlow<PlayerCommand>(extraBufferCapacity = 64)
    val playerCommands: SharedFlow<PlayerCommand> = _playerCommands.asSharedFlow()

    fun play() {
        _uiState.update { it.copy(isPlaying = true) }
        viewModelScope.launch {
            _playerCommands.emit(PlayerCommand.Play)
        }
    }

    fun pause() {
        _uiState.update { it.copy(isPlaying = false) }
        viewModelScope.launch {
            _playerCommands.emit(PlayerCommand.Pause)
        }
    }

    fun togglePlayPause() {
        if (_uiState.value.isPlaying) {
            pause()
        } else {
            play()
        }
    }

    fun loadSong(song: Song) {
        val index = _uiState.value.playlist.indexOfFirst { it.id == song.id }
        _uiState.update {
            it.copy(
                currentSong = song,
                currentIndex = if (index != -1) index else it.currentIndex,
                currentTime = 0f,
                duration = 0f,
                isPlaying = true,
                isPlaybackLoading = true
            )
        }
        viewModelScope.launch {
            _playerCommands.emit(PlayerCommand.LoadVideo(song.youtubeVideoId))
        }
    }

    fun nextSong() {
        val state = _uiState.value
        val nextIndex = (state.currentIndex + 1) % state.playlist.size
        val nextSong = state.playlist[nextIndex]
        _uiState.update {
            it.copy(
                currentIndex = nextIndex,
                currentSong = nextSong,
                currentTime = 0f,
                duration = 0f,
                isPlaying = true,
                isPlaybackLoading = true
            )
        }
        viewModelScope.launch {
            _playerCommands.emit(PlayerCommand.LoadVideo(nextSong.youtubeVideoId))
        }
    }

    fun previousSong() {
        val state = _uiState.value
        val prevIndex = if (state.currentIndex - 1 < 0) state.playlist.size - 1 else state.currentIndex - 1
        val prevSong = state.playlist[prevIndex]
        _uiState.update {
            it.copy(
                currentIndex = prevIndex,
                currentSong = prevSong,
                currentTime = 0f,
                duration = 0f,
                isPlaying = true,
                isPlaybackLoading = true
            )
        }
        viewModelScope.launch {
            _playerCommands.emit(PlayerCommand.LoadVideo(prevSong.youtubeVideoId))
        }
    }

    fun seekTo(seconds: Float) {
        _uiState.update { it.copy(currentTime = seconds) }
        viewModelScope.launch {
            _playerCommands.emit(PlayerCommand.SeekTo(seconds))
        }
    }

    fun toggleMute() {
        val muteState = !_uiState.value.isMuted
        _uiState.update { it.copy(isMuted = muteState) }
        viewModelScope.launch {
            _playerCommands.emit(PlayerCommand.SetVolume(muteState))
        }
    }

    fun toggleVideoMode() {
        _uiState.update { it.copy(isVideoMode = !it.isVideoMode) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun performSearch() {
        val query = _uiState.value.searchQuery.trim()
        if (query.isEmpty()) return

        _uiState.update { it.copy(searchState = SearchState.Loading) }

        viewModelScope.launch {
            try {
                val results = GeminiClient.searchSongsOnYouTube(query)
                if (results.isEmpty()) {
                    _uiState.update { it.copy(searchState = SearchState.Error("لم يتم العثور على نتائج للبحث")) }
                } else {
                    _uiState.update { it.copy(searchState = SearchState.Success(results)) }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(searchState = SearchState.Error(e.message ?: "حدث خطأ غير معروف أثناء البحث"))
                }
            }
        }
    }

    fun clearSearch() {
        _uiState.update {
            it.copy(
                searchQuery = "",
                searchState = SearchState.Idle
            )
        }
    }

    fun addSongToPlaylist(song: Song) {
        _uiState.update { state ->
            val updatedPlaylist = state.playlist.toMutableList()
            // Avoid duplicate additions
            if (!updatedPlaylist.any { it.youtubeVideoId == song.youtubeVideoId }) {
                updatedPlaylist.add(song)
            }
            state.copy(playlist = updatedPlaylist)
        }
        // Instantly load the clicked song!
        loadSong(song)
    }

    // --- Calbacks from YouTubePlayer ---
    fun setPlaybackLoading(loading: Boolean) {
        _uiState.update { it.copy(isPlaybackLoading = loading) }
    }

    fun onPlaybackTimeUpdated(currentSecond: Float) {
        _uiState.update { 
            if (it.isPlaybackLoading && currentSecond > 0.1f) {
                it.copy(currentTime = currentSecond, isPlaybackLoading = false)
            } else {
                it.copy(currentTime = currentSecond)
            }
        }
    }

    fun onDurationReceived(durationSeconds: Float) {
        _uiState.update { it.copy(duration = durationSeconds) }
    }

    fun onPlayerStateChanged(isPlaying: Boolean) {
        _uiState.update { 
            if (isPlaying) {
                it.copy(isPlaying = isPlaying, isPlaybackLoading = false)
            } else {
                it.copy(isPlaying = isPlaying)
            }
        }
    }
}
