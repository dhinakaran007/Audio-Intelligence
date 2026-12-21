package com.audi.ui.main

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import com.audi.R
import com.audi.audio.PlaybackAction
import com.audi.data.DefaultAudioMonitorRepository
import com.audi.model.AudioIntelligenceSnapshot
import com.audi.model.AudioQuality
import com.audi.model.AudioQualityTier
import com.audi.model.AudioSourceType
import com.audi.model.AudioTrackInfo
import com.audi.model.OutputDeviceInfo
import com.audi.model.OutputDeviceType
import com.audi.model.RecommendationState
import com.audi.model.TrackPlaybackState
import com.audi.model.TrackRecommendation
import com.audi.ui.theme.ComAudiTheme

enum class AudITab(val label: String, val iconRes: Int) {
  MONITOR("Monitor", R.drawable.ic_tab_monitor),
  DISCOVER("Discover", R.drawable.ic_tab_discover),
}

@Composable
fun MainScreen(
  onItemClick: (NavKey) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val viewModel: MainScreenViewModel = viewModel {
    MainScreenViewModel(DefaultAudioMonitorRepository(context))
  }
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) {
    viewModel.refresh()
  }

  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val recommendationState by viewModel.recommendationState.collectAsStateWithLifecycle()
  val requestStatus by viewModel.requestStatus.collectAsStateWithLifecycle()

  when (val state = uiState) {
    MainScreenUiState.Loading -> {
      Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        CircularProgressIndicator()
      }
    }
    is MainScreenUiState.Success -> {
      MainScreen(
        snapshot = state.snapshot,
        recommendationState = recommendationState,
        requestStatus = requestStatus,
        onGrantNotificationAccess = {
          context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        },
        onGrantBluetoothPermission = {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
          }
        },
        onGrantUsbPermission = viewModel::requestUsbPermission,
        onRefresh = viewModel::refresh,
        onPlaybackAction = viewModel::onPlaybackAction,
        onRequestPlaySong = viewModel::requestPlaySong,
        onPlayRecommendation = viewModel::playRecommendation,
        onDismissRecommendation = viewModel::dismissRecommendation,
        onToggleAutoDj = viewModel::setAutoDjEnabled,
        onRefreshDiscovery = viewModel::refreshDiscovery,
        onClearHistory = viewModel::clearTasteHistory,
        modifier = modifier,
      )
    }
    is MainScreenUiState.Error -> {
      Box(
        modifier = modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "Unable to capture audio details: ${state.throwable.message}",
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.error,
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainScreen(
  snapshot: AudioIntelligenceSnapshot,
  recommendationState: RecommendationState = RecommendationState(),
  requestStatus: String? = null,
  onGrantNotificationAccess: () -> Unit = {},
  onGrantBluetoothPermission: () -> Unit = {},
  onGrantUsbPermission: () -> Unit = {},
  onRefresh: () -> Unit = {},
  onPlaybackAction: (PlaybackAction) -> Unit = {},
  onRequestPlaySong: (query: String, useIntent: Boolean) -> Unit = { _, _ -> },
  onPlayRecommendation: (TrackRecommendation) -> Unit = {},
  onDismissRecommendation: (TrackRecommendation) -> Unit = {},
  onToggleAutoDj: (Boolean) -> Unit = {},
  onRefreshDiscovery: () -> Unit = {},
  onClearHistory: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  var selectedTab by rememberSaveable { mutableStateOf(AudITab.MONITOR) }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val isWideLayout = maxWidth >= 600.dp

    Row(modifier = Modifier.fillMaxSize()) {
      if (isWideLayout) {
        NavigationRail(
          modifier = Modifier.fillMaxHeight(),
          containerColor = MaterialTheme.colorScheme.surface,
        ) {
          Spacer(modifier = Modifier.height(12.dp))
          AudITab.entries.forEach { tab ->
            NavigationRailItem(
              selected = selectedTab == tab,
              onClick = { selectedTab = tab },
              icon = {
                Icon(
                  painter = painterResource(tab.iconRes),
                  contentDescription = tab.label,
                )
              },
              label = { Text(tab.label) },
            )
          }
        }
      }

      Scaffold(
        modifier = Modifier.weight(1f).fillMaxHeight(),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
          TopAppBar(
            title = {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Text(
                  text = stringResource(R.string.app_name),
                  style = MaterialTheme.typography.titleLarge,
                  fontWeight = FontWeight.SemiBold,
                )
                StatusChip(
                  label = if (snapshot.isPlaybackActive) "Live" else "Idle",
                  isHighlighted = snapshot.isPlaybackActive,
                )
              }
            },
            actions = {
              TextButton(
                onClick = {
                  if (selectedTab == AudITab.MONITOR) onRefresh() else onRefreshDiscovery()
                },
              ) {
                Text("Refresh")
              }
            },
            colors = TopAppBarDefaults.topAppBarColors(
              containerColor = MaterialTheme.colorScheme.surface,
              titleContentColor = MaterialTheme.colorScheme.onSurface,
            ),
          )
        },
        bottomBar = {
          if (!isWideLayout) {
            NavigationBar {
              AudITab.entries.forEach { tab ->
                NavigationBarItem(
                  selected = selectedTab == tab,
                  onClick = { selectedTab = tab },
                  icon = {
                    Icon(
                      painter = painterResource(tab.iconRes),
                      contentDescription = tab.label,
                    )
                  },
                  label = { Text(tab.label) },
                )
              }
            }
          }
        },
      ) { innerPadding ->
        Box(
          modifier = Modifier
            .padding(innerPadding)
            .fillMaxSize(),
          contentAlignment = Alignment.TopCenter,
        ) {
          val needsNotification = !snapshot.hasNotificationListenerAccess
          val needsBluetooth = !snapshot.hasBluetoothConnectPermission &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
          val needsUsb = snapshot.needsUsbPermission

          Column(
            modifier = Modifier
              .widthIn(max = 1040.dp)
              .fillMaxWidth()
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            if (needsNotification || needsBluetooth || needsUsb) {
              PermissionsBanner(
                needsNotification = needsNotification,
                needsBluetooth = needsBluetooth,
                needsUsb = needsUsb,
                onGrantNotificationAccess = onGrantNotificationAccess,
                onGrantBluetoothPermission = onGrantBluetoothPermission,
                onGrantUsbPermission = onGrantUsbPermission,
              )
            }

            when (selectedTab) {
              AudITab.MONITOR -> MonitorContent(
                snapshot = snapshot,
                topSuggestion = recommendationState.topSuggestion,
                isWideLayout = isWideLayout,
                onPlaybackAction = onPlaybackAction,
                onOpenDiscover = { selectedTab = AudITab.DISCOVER },
                onGrantUsbPermission = onGrantUsbPermission,
              )
              AudITab.DISCOVER -> DiscoverContent(
                state = recommendationState,
                requestStatus = requestStatus,
                isWideLayout = isWideLayout,
                onPlayRecommendation = onPlayRecommendation,
                onDismissRecommendation = onDismissRecommendation,
                onToggleAutoDj = onToggleAutoDj,
                onRefreshDiscovery = onRefreshDiscovery,
                onClearHistory = onClearHistory,
                onRequestPlaySong = onRequestPlaySong,
              )
            }

            Spacer(modifier = Modifier.height(8.dp))
          }
        }
      }
    }
  }
}

@Composable
private fun MonitorContent(
  snapshot: AudioIntelligenceSnapshot,
  topSuggestion: TrackRecommendation?,
  isWideLayout: Boolean,
  onPlaybackAction: (PlaybackAction) -> Unit,
  onOpenDiscover: () -> Unit,
  onGrantUsbPermission: () -> Unit,
) {
  if (isWideLayout) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(16.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        ActiveTrackCard(
          track = snapshot.activeTrack,
          topSuggestion = topSuggestion,
          onPlaybackAction = onPlaybackAction,
          onOpenDiscover = onOpenDiscover,
        )
        AudioQualityCard(
          quality = snapshot.audioQuality,
          isPlaybackActive = snapshot.isPlaybackActive,
        )
      }
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        ActiveOutputDeviceCard(
          device = snapshot.activeOutputDevice,
          onGrantUsbPermission = onGrantUsbPermission,
        )
        ConnectedDevicesCard(devices = snapshot.availableOutputDevices)
      }
    }
  } else {
    ActiveTrackCard(
      track = snapshot.activeTrack,
      topSuggestion = topSuggestion,
      onPlaybackAction = onPlaybackAction,
      onOpenDiscover = onOpenDiscover,
    )
    AudioQualityCard(
      quality = snapshot.audioQuality,
      isPlaybackActive = snapshot.isPlaybackActive,
    )
    ActiveOutputDeviceCard(
      device = snapshot.activeOutputDevice,
      onGrantUsbPermission = onGrantUsbPermission,
    )
    ConnectedDevicesCard(devices = snapshot.availableOutputDevices)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionsBanner(
  needsNotification: Boolean,
  needsBluetooth: Boolean,
  needsUsb: Boolean,
  onGrantNotificationAccess: () -> Unit,
  onGrantBluetoothPermission: () -> Unit,
  onGrantUsbPermission: () -> Unit,
) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.secondaryContainer,
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = "Permissions needed",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
      )
      Text(
        text = "Grant access to read active track metadata, Bluetooth codec details, and live USB DAC rates.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (needsNotification) {
          Button(onClick = onGrantNotificationAccess) {
            Text("Enable Track Access")
          }
        }
        if (needsBluetooth) {
          Button(onClick = onGrantBluetoothPermission) {
            Text("Allow Bluetooth")
          }
        }
        if (needsUsb) {
          Button(onClick = onGrantUsbPermission) {
            Text("Inspect USB DAC")
          }
        }
      }
    }
  }
}

@Composable
private fun ActiveTrackCard(
  track: AudioTrackInfo?,
  topSuggestion: TrackRecommendation?,
  onPlaybackAction: (PlaybackAction) -> Unit,
  onOpenDiscover: () -> Unit,
) {
  SectionCard(
    title = "Now Playing",
    badge = track?.playbackState?.label,
    badgeHighlighted = track?.playbackState == TrackPlaybackState.PLAYING,
  ) {
    if (track == null) {
      Text(
        text = "No active media session detected",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      Text(
        text = track.title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = listOfNotNull(track.artist, track.album).joinToString(" • "),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
      DetailRow("Source App", track.sourceAppName)
      DetailRow("Source Type", track.sourceType.label)
      DetailRow(
        "App Bitrate",
        track.trackBitrateKbps?.let { "$it kbps" } ?: "Estimated from stream/device",
      )
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = { onPlaybackAction(PlaybackAction.PREVIOUS) },
          modifier = Modifier.weight(1f),
        ) {
          Text("Prev", maxLines = 1)
        }
        FilledTonalButton(
          onClick = { onPlaybackAction(PlaybackAction.PLAY_PAUSE) },
          modifier = Modifier.weight(1f),
        ) {
          Text(
            text = if (track.playbackState == TrackPlaybackState.PLAYING) "Pause" else "Play",
            maxLines = 1,
          )
        }
        OutlinedButton(
          onClick = { onPlaybackAction(PlaybackAction.NEXT) },
          modifier = Modifier.weight(1f),
        ) {
          Text("Next", maxLines = 1)
        }
      }
      if (topSuggestion != null) {
        TextButton(
          onClick = onOpenDiscover,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = "Up Next: ${topSuggestion.title} • ${topSuggestion.artist} →",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
private fun AudioQualityCard(
  quality: AudioQuality,
  isPlaybackActive: Boolean,
) {
  SectionCard(
    title = "Audio Quality (Reaching Ears)",
    badge = quality.tier.label,
    badgeHighlighted = quality.tier == AudioQualityTier.HI_RES_LOSSLESS ||
      quality.tier == AudioQualityTier.CD_LOSSLESS,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Bottom,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
        Text(
          text = quality.bitrateKbps?.let { "$it kbps" } ?: "—",
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = quality.bottleneckLabel
            ?: if (isPlaybackActive) "Effective bitrate reaching ears" else "Output baseline",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      quality.encodingLabel?.let {
        StatusChip(label = it, isHighlighted = false)
      }
    }
    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
    quality.sourceBitrateKbps?.let { DetailRow("Source Stream", "$it kbps") }
    quality.outputBitrateKbps?.let { bitrate ->
      val sourceSuffix = quality.outputSourceLabel?.let { " ($it)" }.orEmpty()
      DetailRow("Output Device Link", "$bitrate kbps$sourceSuffix")
    }
    DetailRow("Sample Rate", quality.sampleRateHz?.let { "$it Hz" } ?: "—")
    DetailRow("Bit Depth", quality.bitDepth?.let { "$it-bit" } ?: "—")
    DetailRow("Channels", quality.channelCount?.let { if (it == 2) "Stereo (2)" else "$it" } ?: "—")
  }
}

@Composable
private fun ActiveOutputDeviceCard(
  device: OutputDeviceInfo?,
  onGrantUsbPermission: () -> Unit = {},
) {
  SectionCard(
    title = "Output Device",
    badge = device?.type?.label,
    badgeHighlighted = device != null,
  ) {
    if (device == null) {
      Text(
        text = "No output device detected",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      Text(
        text = device.name,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
      DetailRow("Device Type", device.type.label)
      device.usbProtocolLabel?.let { DetailRow("USB Protocol", it) }
      device.isUsbStreamingActive?.let { active ->
        DetailRow("USB Stream State", if (active) "Streaming" else "Idle")
      }
      DetailRow("Output Quality", device.qualityTier.label)
      DetailRow(
        "Streaming Bitrate",
        device.streamingBitrateKbps?.let { bitrate ->
          val suffix = device.bitrateSourceLabel?.let { " ($it)" }
            ?: if (device.isEstimatedBitrate) " (est.)" else ""
          "$bitrate kbps$suffix"
        } ?: "Unavailable",
      )
      device.bluetoothCodec?.let { DetailRow("Bluetooth Codec", it) }
      device.activeSampleRateHz?.let { rate ->
        val depth = device.bitDepth?.let { " • $it-bit" }.orEmpty()
        DetailRow("Active Output Format", "$rate Hz$depth")
      }
      if (device.type == OutputDeviceType.USB_AUDIO &&
        device.maxSampleRateHz != null &&
        device.maxSampleRateHz != device.activeSampleRateHz
      ) {
        val maxDepth = device.supportedBitDepths.maxOrNull()?.let { " • $it-bit" }.orEmpty()
        DetailRow("Max DAC Format", "${device.maxSampleRateHz} Hz$maxDepth")
      }
      DetailRow(
        "Supported Rates",
        device.sampleRatesHz.takeIf { it.isNotEmpty() }?.joinToString { "${it / 1000.0} kHz" }
          ?: "System default",
      )
      if (device.supportedBitDepths.isNotEmpty()) {
        DetailRow(
          "Supported Bit Depths",
          device.supportedBitDepths.joinToString { "$it-bit" },
        )
      }
      DetailRow(
        "Encodings",
        device.encodings.takeIf { it.isNotEmpty() }?.joinToString() ?: "System default",
      )
      if (device.needsUsbPermission) {
        TextButton(
          onClick = onGrantUsbPermission,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("Grant USB access for exact live rate & DAC specs")
        }
      }
    }
  }
}

@Composable
private fun ConnectedDevicesCard(devices: List<OutputDeviceInfo>) {
  SectionCard(title = "Connected Outputs (${devices.size})") {
    if (devices.isEmpty()) {
      Text(
        text = "No output devices detected",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      devices.forEachIndexed { index, device ->
        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = device.name,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = if (device.isActive) FontWeight.SemiBold else FontWeight.Normal,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = buildString {
                append(device.type.label)
                device.bluetoothCodec?.let { append(" • $it") }
                device.streamingBitrateKbps?.let { append(" • $it kbps") }
                append(" • ${device.qualityTier.label}")
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
          if (device.isActive) {
            StatusChip(label = "Active", isHighlighted = true)
          }
        }
        if (index < devices.lastIndex) {
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
      }
    }
  }
}

@Composable
internal fun SectionCard(
  title: String,
  badge: String? = null,
  badgeHighlighted: Boolean = false,
  content: @Composable () -> Unit,
) {
  OutlinedCard(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
          fontWeight = FontWeight.SemiBold,
        )
        badge?.let {
          StatusChip(label = it, isHighlighted = badgeHighlighted)
        }
      }
      content()
    }
  }
}

@Composable
internal fun StatusChip(
  label: String,
  isHighlighted: Boolean,
) {
  Surface(
    shape = RoundedCornerShape(999.dp),
    color = if (isHighlighted) {
      MaterialTheme.colorScheme.primaryContainer
    } else {
      MaterialTheme.colorScheme.surfaceVariant
    },
  ) {
    Text(
      text = label,
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
      style = MaterialTheme.typography.labelSmall,
      color = if (isHighlighted) {
        MaterialTheme.colorScheme.onPrimaryContainer
      } else {
        MaterialTheme.colorScheme.onSurfaceVariant
      },
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun DetailRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.Top,
  ) {
    Text(
      text = label,
      modifier = Modifier.padding(end = 12.dp),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = value,
      modifier = Modifier.weight(1f),
      style = MaterialTheme.typography.bodyMedium,
      textAlign = TextAlign.End,
      maxLines = 3,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
fun MainScreenPreview() {
  ComAudiTheme {
    MainScreen(
      snapshot = AudioIntelligenceSnapshot(
        activeTrack = AudioTrackInfo(
          title = "Time",
          artist = "Pink Floyd",
          album = "The Dark Side of the Moon",
          sourcePackage = "com.google.android.apps.youtube.music",
          sourceAppName = "YouTube Music",
          sourceType = AudioSourceType.STREAMING,
          playbackState = TrackPlaybackState.PLAYING,
        ),
        activeOutputDevice = OutputDeviceInfo(
          id = 1,
          name = "WH-1000XM5",
          type = OutputDeviceType.BLUETOOTH,
          isActive = true,
          streamingBitrateKbps = 990,
          bluetoothCodec = "LDAC",
        ),
        availableOutputDevices = listOf(
          OutputDeviceInfo(
            id = 1,
            name = "WH-1000XM5",
            type = OutputDeviceType.BLUETOOTH,
            isActive = true,
            streamingBitrateKbps = 990,
          ),
          OutputDeviceInfo(
            id = 2,
            name = "Built-in Speaker",
            type = OutputDeviceType.SPEAKER,
            isActive = false,
            streamingBitrateKbps = 1411,
          ),
        ),
        audioQuality = AudioQuality(
          tier = AudioQualityTier.HIGH,
          sampleRateHz = 48_000,
          bitDepth = 16,
          channelCount = 2,
          bitrateKbps = 256,
          encodingLabel = "LDAC",
        ),
        isPlaybackActive = true,
        hasNotificationListenerAccess = true,
        hasBluetoothConnectPermission = true,
      ),
    )
  }
}
