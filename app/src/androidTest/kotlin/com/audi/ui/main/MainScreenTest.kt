package com.audi.ui.main

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.audi.model.AudioIntelligenceSnapshot
import com.audi.model.AudioSourceType
import com.audi.model.AudioTrackInfo
import com.audi.model.OutputDeviceInfo
import com.audi.model.OutputDeviceType
import com.audi.model.TrackPlaybackState
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** UI tests for [com.audi.ui.main.MainScreen]. */
class MainScreenTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Before
  fun setup() {
    composeTestRule.setContent { MainScreen(snapshot = FAKE_SNAPSHOT) }
  }

  @Test
  fun activeTrackAndDevice_areDisplayed() {
    composeTestRule.onNodeWithText("Sample Track").assertExists()
    composeTestRule.onNodeWithText("Pixel Buds").assertExists()
  }
}

private val FAKE_SNAPSHOT = AudioIntelligenceSnapshot(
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
    name = "Pixel Buds",
    type = OutputDeviceType.BLUETOOTH,
    isActive = true,
    streamingBitrateKbps = 256,
  ),
  isPlaybackActive = true,
  hasNotificationListenerAccess = true,
  hasBluetoothConnectPermission = true,
)
