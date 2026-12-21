package com.audi.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.audi.audio.PlaybackAction
import com.audi.data.AudioMonitorRepository
import com.audi.model.AudioIntelligenceSnapshot
import com.audi.model.RecommendationState
import com.audi.model.TrackRecommendation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class MainScreenViewModel(
  private val audioMonitorRepository: AudioMonitorRepository,
) : ViewModel() {

  init {
    audioMonitorRepository.start()
  }

  private val _requestStatus = MutableStateFlow<String?>(null)
  val requestStatus: StateFlow<String?> = _requestStatus.asStateFlow()

  val uiState: StateFlow<MainScreenUiState> =
    audioMonitorRepository.snapshot
      .map<AudioIntelligenceSnapshot, MainScreenUiState>(MainScreenUiState::Success)
      .catch { emit(MainScreenUiState.Error(it)) }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MainScreenUiState.Loading,
      )

  val recommendationState: StateFlow<RecommendationState> =
    audioMonitorRepository.recommendationState
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RecommendationState(),
      )

  fun refresh() {
    audioMonitorRepository.refresh()
  }

  fun requestUsbPermission() {
    audioMonitorRepository.requestUsbPermission()
  }

  fun onPlaybackAction(action: PlaybackAction) {
    val handled = audioMonitorRepository.performPlaybackAction(action)
    if (!handled) {
      _requestStatus.value = "No active media session available for playback control."
    }
  }

  fun requestPlaySong(query: String, useIntent: Boolean = false) {
    val result = audioMonitorRepository.requestPlaySong(query = query, useIntent = useIntent)
    _requestStatus.value = result.message
  }

  fun playRecommendation(recommendation: TrackRecommendation) {
    audioMonitorRepository.playRecommendation(recommendation)
  }

  fun dismissRecommendation(recommendation: TrackRecommendation) {
    audioMonitorRepository.dismissRecommendation(recommendation)
  }

  fun setAutoDjEnabled(enabled: Boolean) {
    audioMonitorRepository.setAutoDjEnabled(enabled)
  }

  fun refreshDiscovery() {
    audioMonitorRepository.refreshDiscovery()
  }

  fun clearTasteHistory() {
    audioMonitorRepository.clearTasteHistory()
  }

  override fun onCleared() {
    super.onCleared()
    audioMonitorRepository.stop()
  }
}

sealed interface MainScreenUiState {
  data object Loading : MainScreenUiState

  data class Error(val throwable: Throwable) : MainScreenUiState

  data class Success(val snapshot: AudioIntelligenceSnapshot) : MainScreenUiState
}
