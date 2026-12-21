package com.audi.ui.main

import com.audi.audio.PlaybackAction
import com.audi.audio.SongRequestResult
import com.audi.data.AudioMonitorRepository
import com.audi.model.AudioIntelligenceSnapshot
import com.audi.model.AudioSourceType
import com.audi.model.AudioTrackInfo
import com.audi.model.OutputDeviceInfo
import com.audi.model.OutputDeviceType
import com.audi.model.RecommendationState
import com.audi.model.TrackPlaybackState
import com.audi.model.TrackRecommendation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainScreenViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun uiState_initiallyLoading_thenEmitsSnapshot() = runTest {
    val repository = FakeAudioMonitorRepository()
    val viewModel = MainScreenViewModel(repository)

    assertTrue(repository.started)
    assertEquals(MainScreenUiState.Loading, viewModel.uiState.value)

    val emitted = viewModel.uiState.first { it is MainScreenUiState.Success } as MainScreenUiState.Success
    assertEquals("Sample Track", emitted.snapshot.activeTrack?.title)
    assertEquals(OutputDeviceType.BLUETOOTH, emitted.snapshot.activeOutputDevice?.type)
  }

  @Test
  fun refresh_delegatesToRepository() = runTest {
    val repository = FakeAudioMonitorRepository()
    val viewModel = MainScreenViewModel(repository)

    viewModel.refresh()

    assertEquals(1, repository.refreshCount)
  }

  @Test
  fun playbackAction_and_requestPlaySong_delegateToRepository() = runTest {
    val repository = FakeAudioMonitorRepository()
    val viewModel = MainScreenViewModel(repository)

    viewModel.onPlaybackAction(PlaybackAction.NEXT)
    viewModel.requestPlaySong("Why This Kolaveri Di", useIntent = false)

    assertEquals(PlaybackAction.NEXT, repository.lastPlaybackAction)
    assertEquals("Dispatched Why This Kolaveri Di", viewModel.requestStatus.value)
  }
}

private class FakeAudioMonitorRepository : AudioMonitorRepository {
  var started = false
  var refreshCount = 0
  var lastPlaybackAction: PlaybackAction? = null

  private val state = MutableStateFlow(
    AudioIntelligenceSnapshot(
      activeTrack = AudioTrackInfo(
        title = "Sample Track",
        artist = "Sample Artist",
        album = "Sample Album",
        sourcePackage = "com.spotify.music",
        sourceAppName = "Spotify",
        sourceType = AudioSourceType.STREAMING,
        playbackState = TrackPlaybackState.PLAYING,
      ),
      activeOutputDevice = OutputDeviceInfo(
        id = 1,
        name = "Buds",
        type = OutputDeviceType.BLUETOOTH,
        isActive = true,
        streamingBitrateKbps = 256,
        bluetoothCodec = "AAC",
      ),
      isPlaybackActive = true,
      hasNotificationListenerAccess = true,
      hasBluetoothConnectPermission = true,
    ),
  )

  private val recState = MutableStateFlow(RecommendationState())

  override val snapshot: Flow<AudioIntelligenceSnapshot> = state
  override val recommendationState: Flow<RecommendationState> = recState

  override fun start() {
    started = true
  }

  override fun stop() {
    started = false
  }

  override fun refresh() {
    refreshCount++
  }

  override fun requestUsbPermission() {}

  override fun performPlaybackAction(action: PlaybackAction): Boolean {
    lastPlaybackAction = action
    return true
  }

  override fun requestPlaySong(query: String, useIntent: Boolean): SongRequestResult =
    SongRequestResult(dispatched = true, message = "Dispatched $query")

  override fun playRecommendation(recommendation: TrackRecommendation) {}

  override fun dismissRecommendation(recommendation: TrackRecommendation) {}

  override fun setAutoDjEnabled(enabled: Boolean) {}

  override fun refreshDiscovery() {}

  override fun clearTasteHistory() {}
}
