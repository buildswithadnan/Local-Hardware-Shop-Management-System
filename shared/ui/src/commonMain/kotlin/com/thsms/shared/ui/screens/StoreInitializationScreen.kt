package com.thsms.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.ThsmsAppState
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.domain.model.StoreInvite
import com.thsms.shared.ui.components.RoleBadge
import com.thsms.shared.ui.components.StatusBanner

@Composable
fun StoreInitializationScreen(
  state: ThsmsAppState,
  setupState: SessionState.StoreSetupRequired,
  onInitializeStore: (name: String, code: String, currency: String, timezone: String) -> Unit,
  onAcceptInvite: (StoreInvite) -> Unit,
  onSendEmailVerification: () -> Unit,
  onRefreshStatus: () -> Unit,
  onLogout: () -> Unit,
  onDismissBanner: () -> Unit,
) {
  var storeName by remember { mutableStateOf("") }
  var storeCode by remember { mutableStateOf("") }
  var currency by remember { mutableStateOf("USD") }
  var timezone by remember { mutableStateOf("UTC") }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .windowInsetsPadding(WindowInsets.safeDrawing)
      .verticalScroll(rememberScrollState())
      .padding(20.dp),
    contentAlignment = Alignment.TopCenter,
  ) {
    Column(
      modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Set Up Your Store",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = "Signed in as ${setupState.session.user.email}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        OutlinedButton(
          onClick = onLogout,
          enabled = !state.isBusy,
          modifier = Modifier.height(48.dp).testTag("setup_logout_button"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.Logout,
            contentDescription = "Sign out",
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text("Sign Out")
        }
      }

      StatusBanner(
        error = state.bannerError,
        info = state.bannerInfo,
        onDismiss = onDismissBanner,
      )

      if (!setupState.session.user.emailVerified) {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)),
          modifier = Modifier.fillMaxWidth().testTag("verify_email_card"),
        ) {
          Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Filled.MarkEmailUnread,
                contentDescription = "Email verification required",
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
              )
              Spacer(Modifier.width(8.dp))
              Text(
                text = "Verify Your Email Address",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
              )
            }
            Text(
              text = "Verify ${setupState.session.user.email} to view and accept store invitations sent to your email.",
              style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              OutlinedButton(
                onClick = onSendEmailVerification,
                enabled = !state.isBusy,
                modifier = Modifier.height(48.dp).testTag("setup_resend_verification_button"),
              ) {
                Text("Resend Email")
              }
              Button(
                onClick = onRefreshStatus,
                enabled = !state.isBusy,
                modifier = Modifier.height(48.dp).testTag("setup_refresh_verification_button"),
              ) {
                Text("Refresh Status")
              }
            }
          }
        }
      }

      Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = "Team Member ID",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = setupState.session.user.uid,
            style = MaterialTheme.typography.bodySmall,
          )
          Text(
            text = "Share this ID with a store owner if they are adding you directly.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (setupState.pendingInvites.isNotEmpty()) {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Filled.MailOutline,
                contentDescription = "Pending invitations",
                tint = MaterialTheme.colorScheme.secondary,
              )
              Spacer(Modifier.width(8.dp))
              Text(
                text = "Pending Store Invitations",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
              )
            }
            setupState.pendingInvites.forEach { invite ->
              Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.padding(12.dp).fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = "${invite.storeName} (${invite.storeCode})",
                      style = MaterialTheme.typography.titleSmall,
                      fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    RoleBadge(role = invite.role)
                  }
                  Button(
                    onClick = { onAcceptInvite(invite) },
                    enabled = !state.isBusy,
                    modifier = Modifier.height(48.dp).testTag("accept_invite_${invite.id}"),
                  ) {
                    Text("Accept")
                  }
                }
              }
            }
          }
        }
      }

      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(20.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Filled.AddBusiness,
              contentDescription = "Create a new store",
              tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(10.dp))
            Column {
              Text(
                text = "Create a New Store",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "Set up your store workspace and start inviting your team.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          OutlinedTextField(
            value = storeName,
            onValueChange = { storeName = it },
            label = { Text("Store Name") },
            placeholder = { Text("e.g., Flagship Downtown") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("init_store_name_input"),
          )
          OutlinedTextField(
            value = storeCode,
            onValueChange = { storeCode = it.uppercase() },
            label = { Text("Store Code (3–16 characters)") },
            placeholder = { Text("e.g., MAIN_01") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("init_store_code_input"),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
              value = currency,
              onValueChange = { currency = it.uppercase().take(3) },
              label = { Text("Currency") },
              singleLine = true,
              modifier = Modifier.weight(1f).testTag("init_store_currency_input"),
            )
            OutlinedTextField(
              value = timezone,
              onValueChange = { timezone = it },
              label = { Text("Timezone") },
              singleLine = true,
              modifier = Modifier.weight(1.5f).testTag("init_store_timezone_input"),
            )
          }

          Button(
            onClick = { onInitializeStore(storeName, storeCode, currency, timezone) },
            enabled = !state.isBusy,
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("initialize_store_button"),
          ) {
            if (state.isBusy) {
              CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
              )
              Spacer(Modifier.width(8.dp))
            }
            Text("Create Store")
          }
        }
      }
    }
  }
}
