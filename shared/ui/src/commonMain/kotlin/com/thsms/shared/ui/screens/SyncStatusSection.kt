package com.thsms.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.business.ThsmsSyncState
import com.thsms.shared.business.epochMillisToBusinessDate
import com.thsms.shared.domain.model.SyncOperationStatus

@Composable
fun SyncStatusSection(
  syncState: ThsmsSyncState,
  canResolveConflicts: Boolean,
  onSyncNow: () -> Unit,
  onRetryOperation: (operationId: String) -> Unit,
  onAdjustAndRetryOperation: (operationId: String) -> Unit,
  onDiscardOperation: (operationId: String) -> Unit,
  modifier: Modifier = Modifier,
) {
  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("sync_status_summary_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("Offline Queue & Synchronization", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
              Text(
                text = syncState.checkpoint?.lastSyncMessage?.ifBlank { "Ready to synchronize across devices." }
                  ?: "Local SQLDelight cache active for offline continuity.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Surface(
              color = if (syncState.isOnline) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer,
              shape = MaterialTheme.shapes.small,
              modifier = Modifier.testTag("sync_connectivity_badge"),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  imageVector = if (syncState.isOnline) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                  contentDescription = if (syncState.isOnline) "Online" else "Offline",
                  modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                  text = if (syncState.isOnline) "Online" else "Offline",
                  style = MaterialTheme.typography.labelMedium,
                  fontWeight = FontWeight.SemiBold,
                )
              }
            }
          }

          HorizontalDivider()
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Queued Operations: ${syncState.pendingCount}", style = MaterialTheme.typography.labelLarge)
            Text(
              text = "Conflicts: ${syncState.conflictCount}",
              style = MaterialTheme.typography.labelLarge,
              color = if (syncState.conflictCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
              fontWeight = if (syncState.conflictCount > 0) FontWeight.Bold else FontWeight.Normal,
            )
          }
          val cp = syncState.checkpoint
          if (cp != null) {
            Text(
              text = "Device ${cp.deviceId.take(12)} • Last Pull ${if (cp.lastPullAtEpochMs > 0L) epochMillisToBusinessDate(cp.lastPullAtEpochMs) else "Pending"} • Last Push ${if (cp.lastPushAtEpochMs > 0L) epochMillisToBusinessDate(cp.lastPushAtEpochMs) else "None"}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          Button(
            onClick = onSyncNow,
            enabled = !syncState.isSyncing,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("reports_sync_now_button"),
          ) {
            if (syncState.isSyncing) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
              Spacer(Modifier.width(8.dp))
              Text("Synchronizing...")
            } else {
              Icon(Icons.Filled.Sync, contentDescription = "Sync now", modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("Sync Now")
            }
          }
        }
      }
    }

    if (syncState.pendingOperations.isEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("sync_queue_empty_card"),
        ) {
          Text(
            text = "No pending transactions or conflicts in the local queue.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp),
          )
        }
      }
    } else {
      items(syncState.pendingOperations, key = { it.id }) { op ->
        val isConflict = op.status == SyncOperationStatus.CONFLICT
        Card(
          colors = CardDefaults.cardColors(
            containerColor = if (isConflict) {
              MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
            } else {
              MaterialTheme.colorScheme.surface
            },
          ),
          modifier = Modifier.fillMaxWidth().testTag("sync_op_card_${op.id}"),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Column(modifier = Modifier.weight(1f)) {
                Text(op.summaryTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(op.summarySubtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              Surface(
                color = if (isConflict) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.extraSmall,
              ) {
                Text(
                  text = op.status.label,
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
              }
            }

            Text(
              text = "Type: ${op.operationType.label} • Key: ${op.idempotencyKey.takeLast(8)} • Attempts: ${op.attemptCount}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val conflict = op.conflictDetails
            if (isConflict && conflict != null) {
              Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().testTag("sync_conflict_details_${op.id}"),
              ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, contentDescription = "Conflict", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(conflict.conflictType.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                  }
                  Text(conflict.serverMessage, style = MaterialTheme.typography.bodySmall)
                  conflict.affectedLines.forEach { line ->
                    val reqStr = QuantityFixedPoint.formatScaled(line.requestedScaled, line.unitOfMeasure, true)
                    val availStr = QuantityFixedPoint.formatScaled(line.availableOnServerScaled, line.unitOfMeasure, true)
                    Text(
                      text = "• ${line.productName}: requested $reqStr, available on server $availStr",
                      style = MaterialTheme.typography.labelMedium,
                      fontWeight = FontWeight.Medium,
                    )
                  }
                }
              }
            } else if (op.lastError.isNotBlank()) {
              Text(
                text = "Last message: ${op.lastError}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
              )
            }

            if (canResolveConflicts) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                if (isConflict && conflict?.canAutoAdjustToAvailable == true) {
                  Button(
                    onClick = { onAdjustAndRetryOperation(op.id) },
                    enabled = !syncState.isSyncing,
                    modifier = Modifier.weight(1f).height(48.dp).testTag("sync_adjust_retry_${op.id}"),
                  ) {
                    Text("Adjust Qty & Retry")
                  }
                }
                OutlinedButton(
                  onClick = { onRetryOperation(op.id) },
                  enabled = !syncState.isSyncing,
                  modifier = Modifier.height(48.dp).testTag("sync_retry_${op.id}"),
                ) {
                  Text("Retry")
                }
                TextButton(
                  onClick = { onDiscardOperation(op.id) },
                  enabled = !syncState.isSyncing,
                  modifier = Modifier.height(48.dp).testTag("sync_discard_${op.id}"),
                ) {
                  Text("Discard", color = MaterialTheme.colorScheme.error)
                }
              }
            }
          }
        }
      }
    }
  }
}
