package com.cadence.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cadence.music.data.local.PlaylistEntity
import com.cadence.music.data.model.PlaylistWallTheme
import com.cadence.music.ui.theme.LocalCadenceColors

/**
 * Floating bottom bulk action bar shown during Playlist Organize Mode.
 * Uses a non-semantic tap blocker so touches never leak to track rows behind it.
 */
@Composable
fun BulkOrganizeActionBar(
    selectedCount: Int,
    showRemoveAction: Boolean,
    onAddToPlaylistClick: () -> Unit,
    onRemoveClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extras = LocalCadenceColors.current
    val enabled = selectedCount > 0

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = extras.elevatedSurface.copy(alpha = 0.96f),
        tonalElevation = 8.dp,
        shadowElevation = 10.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(0.75.dp, extras.hairline, RoundedCornerShape(18.dp))
            .pointerInput(Unit) {
                detectTapGestures {}
            }
            .testTag("bulk_organize_action_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onAddToPlaylistClick,
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = extras.accent,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = extras.accent.copy(alpha = 0.30f),
                    disabledContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.55f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("bulk_add_to_playlist_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (selectedCount > 0) "Add ($selectedCount)" else "Add to Playlist",
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (showRemoveAction) {
                Surface(
                    onClick = onRemoveClick,
                    enabled = enabled,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = if (enabled) 1f else 0.5f),
                    modifier = Modifier
                        .weight(0.72f)
                        .height(48.dp)
                        .alpha(if (enabled) 1f else 0.55f)
                        .testTag("bulk_remove_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = if (enabled) extras.accentText else extras.secondaryText,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Remove",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (enabled) extras.accentText else extras.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Multi-select target playlist picker modal for copying or moving selected tracks in bulk.
 * Displays the current local playlist disabled with a "Current" badge.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BulkAddToPlaylistSheet(
    selectedCount: Int,
    playlists: List<PlaylistEntity>,
    playlistTrackCounts: Map<Long, Int>,
    playlistPreviews: Map<Long, List<String>>,
    currentLocalPlaylistId: Long?,
    isSourceLocal: Boolean,
    onDismiss: () -> Unit,
    onConfirmAddOrMove: (targetPlaylistIds: Set<Long>, moveFromCurrent: Boolean) -> Unit,
    onCreateAndAddOrMove: (name: String, moveFromCurrent: Boolean) -> Unit
) {
    val extras = LocalCadenceColors.current
    var checkedIds by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    var moveFromCurrent by rememberSaveable { mutableStateOf(false) }
    var showCreateField by rememberSaveable { mutableStateOf(false) }
    var newPlaylistName by rememberSaveable { mutableStateOf("") }
    val songLabel = if (selectedCount == 1) "1 song" else "$selectedCount songs"
    val validTargets = remember(playlists, currentLocalPlaylistId, isSourceLocal) {
        playlists.filter { !(isSourceLocal && currentLocalPlaylistId != null && it.id == currentLocalPlaylistId) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = extras.elevatedSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Add $songLabel to playlist",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )

            // Inline "+ New Playlist" entry
            if (!showCreateField) {
                Surface(
                    onClick = { showCreateField = true },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("bulk_new_playlist_row")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(extras.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = extras.accentText,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "New Playlist",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = extras.accentText
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newPlaylistName,
                        onValueChange = { newPlaylistName = it },
                        label = { Text("New playlist name") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bulk_new_playlist_name_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                showCreateField = false
                                newPlaylistName = ""
                            }
                        ) {
                            Text("Cancel")
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Button(
                            onClick = {
                                val trimmed = newPlaylistName.trim()
                                if (trimmed.isNotBlank()) {
                                    onCreateAndAddOrMove(trimmed, isSourceLocal && moveFromCurrent)
                                }
                            },
                            enabled = newPlaylistName.trim().isNotBlank(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = extras.accent,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("bulk_create_playlist_confirm")
                        ) {
                            Text(if (isSourceLocal && moveFromCurrent) "Create & Move" else "Create & Add")
                        }
                    }
                }
            }

            if (playlists.isEmpty()) {
                Text(
                    text = "No playlists yet. Tap New Playlist above to create one.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = extras.secondaryText,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(playlists, key = { it.id }) { playlist ->
                        val isCurrentSource = isSourceLocal && currentLocalPlaylistId != null && playlist.id == currentLocalPlaylistId
                        val isChecked = playlist.id in checkedIds && !isCurrentSource
                        val trackCount = playlistTrackCounts[playlist.id] ?: 0
                        val coverUrl = playlist.coverUrl.ifBlank {
                            playlistPreviews[playlist.id]?.firstOrNull().orEmpty()
                        }
                        val theme = remember(playlist.coverTheme) { PlaylistWallTheme.fromKey(playlist.coverTheme) }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(
                                alpha = if (isCurrentSource) 0.45f else 1f
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (isCurrentSource) 0.65f else 1f)
                                .clip(RoundedCornerShape(12.dp))
                                .then(
                                    if (!isCurrentSource) {
                                        Modifier.clickable {
                                            checkedIds = if (isChecked) checkedIds - playlist.id else checkedIds + playlist.id
                                        }
                                    } else {
                                        Modifier
                                    }
                                )
                                .testTag("bulk_target_playlist_${playlist.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SinglePlaylistCover(
                                    coverUrl = coverUrl,
                                    firstTrackArtworkUrl = playlistPreviews[playlist.id]?.firstOrNull().orEmpty(),
                                    coverTheme = theme,
                                    contentDescription = playlist.name,
                                    modifier = Modifier.size(44.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    iconSize = 20.dp
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        if (playlist.isPinned) {
                                            Icon(
                                                imageVector = Icons.Rounded.PushPin,
                                                contentDescription = "Pinned",
                                                tint = extras.accent,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                        Text(
                                            text = playlist.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = if (trackCount == 1) "1 song" else "$trackCount songs",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extras.secondaryText,
                                        maxLines = 1
                                    )
                                }
                                if (isCurrentSource) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                                    ) {
                                        Text(
                                            text = "Current",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = extras.secondaryText,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .then(
                                                if (isChecked) {
                                                    Modifier.background(extras.accent)
                                                } else {
                                                    Modifier.border(1.5.dp, extras.secondaryText.copy(alpha = 0.7f), CircleShape)
                                                }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isChecked) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Selected",
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isSourceLocal && (validTargets.isNotEmpty() || showCreateField)) {
                HorizontalDivider(thickness = 0.5.dp, color = extras.hairline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .toggleable(
                            value = moveFromCurrent,
                            role = Role.Checkbox,
                            onValueChange = { moveFromCurrent = it }
                        )
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = moveFromCurrent,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(
                            checkedColor = extras.accent,
                            checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                            uncheckedColor = extras.secondaryText
                        ),
                        modifier = Modifier.testTag("bulk_move_toggle_checkbox")
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Move (remove from current playlist)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (!showCreateField && validTargets.isNotEmpty()) {
                Button(
                    onClick = {
                        onConfirmAddOrMove(checkedIds, isSourceLocal && moveFromCurrent)
                    },
                    enabled = checkedIds.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = extras.accent,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        disabledContainerColor = extras.accent.copy(alpha = 0.30f),
                        disabledContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("bulk_confirm_add_button")
                ) {
                    Text(
                        text = if (isSourceLocal && moveFromCurrent) "Move" else "Add",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
