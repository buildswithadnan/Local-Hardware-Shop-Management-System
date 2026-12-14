package com.thsms.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.MembershipStatus

@Composable
fun EnvironmentSelectorRow(
  selected: EnvironmentMode,
  onSelect: (EnvironmentMode) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    EnvironmentMode.entries.forEach { mode ->
      FilterChip(
        selected = selected == mode,
        onClick = { onSelect(mode) },
        label = { Text(mode.name) },
        modifier = Modifier.testTag("env_chip_${mode.name.lowercase()}"),
      )
    }
  }
}

@Composable
fun RoleBadge(
  role: EmployeeRole,
  modifier: Modifier = Modifier,
) {
  val container = when (role) {
    EmployeeRole.OWNER -> MaterialTheme.colorScheme.primaryContainer
    EmployeeRole.MANAGER -> MaterialTheme.colorScheme.tertiaryContainer
    else -> MaterialTheme.colorScheme.secondaryContainer
  }
  val content = when (role) {
    EmployeeRole.OWNER -> MaterialTheme.colorScheme.onPrimaryContainer
    EmployeeRole.MANAGER -> MaterialTheme.colorScheme.onTertiaryContainer
    else -> MaterialTheme.colorScheme.onSecondaryContainer
  }
  Surface(
    color = container,
    contentColor = content,
    shape = MaterialTheme.shapes.small,
    modifier = modifier,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = Icons.Filled.Shield,
        contentDescription = role.title,
        modifier = Modifier.size(14.dp),
      )
      Spacer(Modifier.width(6.dp))
      Text(
        text = role.title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

@Composable
fun StatusPill(
  status: MembershipStatus,
  modifier: Modifier = Modifier,
) {
  val (bg, fg) = when (status) {
    MembershipStatus.ACTIVE -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    MembershipStatus.INVITED -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    MembershipStatus.SUSPENDED -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
  }
  Surface(
    color = bg,
    contentColor = fg,
    shape = MaterialTheme.shapes.extraSmall,
    modifier = modifier,
  ) {
    Text(
      text = status.label,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.Medium,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}

@Composable
fun StatusBanner(
  error: String?,
  info: String?,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val message = error ?: info ?: return
  val isError = error != null
  Card(
    colors = CardDefaults.cardColors(
      containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
      contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
    ),
    modifier = modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = if (isError) Icons.Filled.ErrorOutline else Icons.Filled.CheckCircle,
        contentDescription = if (isError) "Error" else "Info",
        modifier = Modifier.size(20.dp),
      )
      Spacer(Modifier.width(12.dp))
      Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.weight(1f),
      )
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.testTag("dismiss_banner_button"),
      ) {
        Text("Dismiss")
      }
    }
  }
}
