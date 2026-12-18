package com.audi.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.audi.model.PlayOutcome
import com.audi.model.RecommendationState
import com.audi.model.TrackPlayEvent
import com.audi.model.TrackRecommendation

@Composable
internal fun DiscoverContent(
  state: RecommendationState,
  requestStatus: String?,
  isWideLayout: Boolean,
  onPlayRecommendation: (TrackRecommendation) -> Unit,
  onDismissRecommendation: (TrackRecommendation) -> Unit,
  onToggleAutoDj: (Boolean) -> Unit,
  onRefreshDiscovery: () -> Unit,
  onClearHistory: () -> Unit,
  onRequestPlaySong: (query: String, useIntent: Boolean) -> Unit,
) {
  if (state.isRefreshingCandidates) {
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
  }

  val activeStatus = requestStatus ?: state.statusMessage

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
        UpNextHeroCard(
          suggestion = state.topSuggestion,
          isAutoDjEnabled = state.isAutoDjEnabled,
          statusMessage = activeStatus,
          onPlay = onPlayRecommendation,
          onDismiss = onDismissRecommendation,
          onToggleAutoDj = onToggleAutoDj,
          onRefreshDiscovery = onRefreshDiscovery,
        )
        ManualRequestCard(onRequestPlaySong = onRequestPlaySong)
      }
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        UpNextQueueCard(
          queue = state.upNextQueue,
          onPlay = onPlayRecommendation,
          onDismiss = onDismissRecommendation,
        )
        RecentSignalsCard(
          recentPlays = state.recentPlays,
          onClearHistory = onClearHistory,
        )
      }
    }
  } else {
    UpNextHeroCard(
      suggestion = state.topSuggestion,
      isAutoDjEnabled = state.isAutoDjEnabled,
      statusMessage = activeStatus,
      onPlay = onPlayRecommendation,
      onDismiss = onDismissRecommendation,
      onToggleAutoDj = onToggleAutoDj,
      onRefreshDiscovery = onRefreshDiscovery,
    )
    UpNextQueueCard(
      queue = state.upNextQueue,
      onPlay = onPlayRecommendation,
      onDismiss = onDismissRecommendation,
    )
    ManualRequestCard(onRequestPlaySong = onRequestPlaySong)
    RecentSignalsCard(
      recentPlays = state.recentPlays,
      onClearHistory = onClearHistory,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpNextHeroCard(
  suggestion: TrackRecommendation?,
  isAutoDjEnabled: Boolean,
  statusMessage: String?,
  onPlay: (TrackRecommendation) -> Unit,
  onDismiss: (TrackRecommendation) -> Unit,
  onToggleAutoDj: (Boolean) -> Unit,
  onRefreshDiscovery: () -> Unit,
) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Up Next For You",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
          fontWeight = FontWeight.SemiBold,
        )
        if (suggestion != null) {
          StatusChip(
            label = "${suggestion.matchPercent}% match",
            isHighlighted = true,
          )
        }
      }

      if (suggestion == null) {
        Text(
          text = "Play a song in Amazon Music or any media player to build your vibe profile.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilledTonalButton(onClick = onRefreshDiscovery) {
          Text("Discover Tracks")
        }
      } else {
        Text(
          text = suggestion.title,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.SemiBold,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = listOfNotNull(suggestion.artist, suggestion.album).joinToString(" • "),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        StatusChip(label = suggestion.reason, isHighlighted = false)

        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(onClick = { onPlay(suggestion) }) {
            Text("Play on Amazon Music")
          }
          OutlinedButton(onClick = { onDismiss(suggestion) }) {
            Text("Skip Suggestion")
          }
          TextButton(onClick = onRefreshDiscovery) {
            Text("Refresh Vibe")
          }
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text(
            text = "Auto-DJ (Amazon Music)",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
          )
          Text(
            text = "Automatically play the top suggestion right before the current track ends",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = isAutoDjEnabled,
          onCheckedChange = onToggleAutoDj,
        )
      }

      statusMessage?.let { msg ->
        Text(
          text = msg,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun UpNextQueueCard(
  queue: List<TrackRecommendation>,
  onPlay: (TrackRecommendation) -> Unit,
  onDismiss: (TrackRecommendation) -> Unit,
) {
  SectionCard(
    title = "Ranked Queue (${queue.size})",
    badge = if (queue.isNotEmpty()) "Diverse Mix" else null,
    badgeHighlighted = false,
  ) {
    if (queue.isEmpty()) {
      Text(
        text = "No queued suggestions yet.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      queue.forEachIndexed { index, item ->
        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = item.title,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = buildString {
                append(item.artist)
                item.album?.let { append(" • $it") }
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "${item.matchPercent}% • ${item.reason}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { onPlay(item) }) {
              Text("Play")
            }
            TextButton(onClick = { onDismiss(item) }) {
              Text("Skip")
            }
          }
        }
        if (index < queue.lastIndex) {
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualRequestCard(
  onRequestPlaySong: (query: String, useIntent: Boolean) -> Unit,
) {
  var query by rememberSaveable { mutableStateOf("") }

  SectionCard(title = "Play Specific Song in Amazon Music") {
    OutlinedTextField(
      value = query,
      onValueChange = { query = it },
      modifier = Modifier.fillMaxWidth(),
      label = { Text("Song or artist") },
      placeholder = { Text("e.g. Munbe Vaa A.R. Rahman") },
      singleLine = true,
    )
    Spacer(modifier = Modifier.height(2.dp))
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FilledTonalButton(
        onClick = { onRequestPlaySong(query, false) },
        enabled = query.isNotBlank(),
      ) {
        Text("Play via Session")
      }
      OutlinedButton(
        onClick = { onRequestPlaySong(query, true) },
        enabled = query.isNotBlank(),
      ) {
        Text("Open & Search")
      }
    }
  }
}

@Composable
private fun RecentSignalsCard(
  recentPlays: List<TrackPlayEvent>,
  onClearHistory: () -> Unit,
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
          text = "Taste Signals (${recentPlays.size})",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
          fontWeight = FontWeight.SemiBold,
        )
        if (recentPlays.isNotEmpty()) {
          TextButton(onClick = onClearHistory) {
            Text("Reset DB")
          }
        }
      }

      if (recentPlays.isEmpty()) {
        Text(
          text = "AudI learns automatically as you finish or skip songs.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        recentPlays.forEachIndexed { index, event ->
          Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text(
                text = event.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = "${event.artist} • ${(event.completionRatio * 100).toInt()}% listened",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            StatusChip(
              label = event.outcome.label,
              isHighlighted = event.outcome == PlayOutcome.COMPLETED || event.outcome == PlayOutcome.REQUESTED,
            )
          }
          if (index < recentPlays.lastIndex) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
          }
        }
      }
    }
  }
}
