package com.audi.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.audi.data.AudioMonitorRepository
import com.audi.model.AudioIntelligenceSnapshot
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class MainScreenViewModel(
  private val audioMonitorRepository: AudioMonitorRepository,
) : ViewModel() {

  init {
    audioMonitorRepository.start()
  }

  val uiState: StateFlow<MainScreenUiState> =
    audioMonitorRepository.snapshot
      .map<AudioIntelligenceSnapshot, MainScreenUiState>(MainScreenUiState::Success)
      .catch { emit(MainScreenUiState.Error(it)) }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MainScreenUiState.Loading,
      )

  fun refresh() {
    audioMonitorRepository.refresh()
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
