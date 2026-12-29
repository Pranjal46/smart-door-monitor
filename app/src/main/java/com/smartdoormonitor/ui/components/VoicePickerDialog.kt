package com.smartdoormonitor.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartdoormonitor.services.TtsVoiceOption
import com.smartdoormonitor.ui.theme.MonitorColors

private enum class VoiceFilter(val label: String) {
    ALL("All"),
    INDIAN("India (en-IN / hi-IN)"),
    OFFLINE("Offline Only")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoicePickerDialog(
    voices: List<TtsVoiceOption>,
    selectedVoiceName: String,
    onSelectVoice: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filter by remember {
        mutableStateOf(
            if (voices.any { it.isIndianLocale }) VoiceFilter.INDIAN else VoiceFilter.ALL
        )
    }

    val filtered = remember(voices, query, filter) {
        val q = query.trim().lowercase()
        voices.filter { voice ->
            val matchesFilter = when (filter) {
                VoiceFilter.ALL -> true
                VoiceFilter.INDIAN -> voice.isIndianLocale
                VoiceFilter.OFFLINE -> !voice.isNetwork
            }
            val matchesQuery = q.isEmpty() ||
                voice.displayLabel.lowercase().contains(q) ||
                voice.name.lowercase().contains(q) ||
                voice.localeTag.lowercase().contains(q) ||
                (voice.genderLabel?.lowercase()?.contains(q) == true)
            matchesFilter && matchesQuery
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MonitorColors.SurfaceCard,
        title = {
            Text(
                text = "Select TTS Voice",
                color = MonitorColors.TextPrimary,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search locale, male/female, or name…") },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null)
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    VoiceFilter.entries.forEach { entry ->
                        FilterChip(
                            selected = filter == entry,
                            onClick = { filter = entry },
                            label = { Text(entry.label, fontSize = 12.sp) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // System Default option always pinned at the top
                    item(key = "__system_default__") {
                        VoiceOptionRow(
                            title = "System Default",
                            subtitle = "Uses Android's preferred Text-to-Speech voice",
                            selected = selectedVoiceName.isBlank(),
                            onClick = {
                                onSelectVoice("")
                                onDismiss()
                            }
                        )
                    }

                    if (filtered.isEmpty()) {
                        item(key = "__empty__") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (voices.isEmpty()) {
                                        "TTS engine still initializing or no voices reported."
                                    } else {
                                        "No voices match the current filter."
                                    },
                                    color = MonitorColors.TextSecondary,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    } else {
                        items(filtered, key = { it.name }) { voice ->
                            val badges = buildList {
                                add(voice.localeTag)
                                voice.genderLabel?.let { add(it) }
                                add(if (voice.isNetwork) "Network" else "Offline")
                            }.joinToString(" · ")
                            VoiceOptionRow(
                                title = voice.languageLabel + (voice.genderLabel?.let { " — $it" } ?: ""),
                                subtitle = "$badges\n${voice.name}",
                                selected = voice.name == selectedVoiceName,
                                onClick = {
                                    onSelectVoice(voice.name)
                                    onDismiss()
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun VoiceOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) {
            MonitorColors.AccentBlue.copy(alpha = 0.16f)
        } else {
            MonitorColors.SurfaceElevated.copy(alpha = 0.50f)
        },
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MonitorColors.TextPrimary,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = MonitorColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Selected",
                    tint = MonitorColors.AccentBlue,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
