package com.thsms.shared.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.ThsmsAppState
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.domain.gateway.AuthCredentialInput
import com.thsms.shared.ui.components.EnvironmentSelectorRow
import com.thsms.shared.ui.components.StatusBanner

@Composable
fun LoginScreen(
  state: ThsmsAppState,
  onSelectEnvironment: (EnvironmentMode) -> Unit,
  onSignIn: (AuthCredentialInput) -> Unit,
  onEmailPasswordSignIn: (email: String, password: String) -> Unit,
  onEmailPasswordSignUp: (email: String, password: String, confirmPassword: String, displayName: String) -> Unit,
  onSendPasswordReset: (email: String) -> Unit,
  onDismissBanner: () -> Unit,
) {
  var isSignUpMode by remember { mutableStateOf(false) }
  var displayName by remember { mutableStateOf("") }
  var email by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }
  var confirmPassword by remember { mutableStateOf("") }
  var showPassword by remember { mutableStateOf(false) }
  var showEnvironmentOptions by remember { mutableStateOf(false) }
  var showTokenRecovery by remember { mutableStateOf(false) }
  var idTokenInput by remember { mutableStateOf("") }
  var refreshTokenInput by remember { mutableStateOf("") }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.verticalGradient(
          colors = listOf(
            MaterialTheme.colorScheme.background,
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
          )
        )
      )
      .windowInsetsPadding(WindowInsets.safeDrawing)
      .verticalScroll(rememberScrollState())
      .padding(20.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      StatusBanner(
        error = state.bannerError,
        info = state.bannerInfo,
        onDismiss = onDismissBanner,
      )

      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(24.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
              color = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
              shape = MaterialTheme.shapes.medium,
            ) {
              Icon(
                imageVector = Icons.Filled.Storefront,
                contentDescription = "THSMS emblem",
                modifier = Modifier.padding(12.dp).size(28.dp),
              )
            }
            Spacer(Modifier.width(14.dp))
            Column {
              Text(
                text = "THSMS",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "Store Operations & Team Management",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          Spacer(Modifier.height(20.dp))

          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
              selected = !isSignUpMode,
              onClick = { isSignUpMode = false },
              shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
              modifier = Modifier.testTag("auth_mode_sign_in"),
            ) {
              Text("Sign In")
            }
            SegmentedButton(
              selected = isSignUpMode,
              onClick = { isSignUpMode = true },
              shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
              modifier = Modifier.testTag("auth_mode_create_account"),
            ) {
              Text("Create Account")
            }
          }

          Spacer(Modifier.height(16.dp))

          AnimatedVisibility(visible = isSignUpMode) {
            Column {
              OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("Full Name") },
                placeholder = { Text("e.g., Alex Morgan") },
                leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().testTag("auth_display_name_input"),
              )
              Spacer(Modifier.height(12.dp))
            }
          }

          OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email Address") },
            placeholder = { Text("name@company.com") },
            leadingIcon = { Icon(Icons.Filled.Email, contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
              keyboardType = KeyboardType.Email,
              imeAction = ImeAction.Next,
            ),
            modifier = Modifier.fillMaxWidth().testTag("auth_email_input"),
          )

          Spacer(Modifier.height(12.dp))

          OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
            trailingIcon = {
              IconButton(
                onClick = { showPassword = !showPassword },
                modifier = Modifier.size(48.dp),
              ) {
                Icon(
                  imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                  contentDescription = if (showPassword) "Hide password" else "Show password",
                )
              }
            },
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
              keyboardType = KeyboardType.Password,
              imeAction = if (isSignUpMode) ImeAction.Next else ImeAction.Done,
            ),
            modifier = Modifier.fillMaxWidth().testTag("auth_password_input"),
          )

          AnimatedVisibility(visible = isSignUpMode) {
            Column {
              Spacer(Modifier.height(12.dp))
              OutlinedTextField(
                value = confirmPassword,
                onValueChange = { confirmPassword = it },
                label = { Text("Confirm Password") },
                leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                  keyboardType = KeyboardType.Password,
                  imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth().testTag("auth_confirm_password_input"),
              )
            }
          }

          if (!isSignUpMode) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.End,
            ) {
              TextButton(
                onClick = { onSendPasswordReset(email) },
                enabled = !state.isBusy,
                modifier = Modifier.testTag("forgot_password_button"),
              ) {
                Text("Forgot password?")
              }
            }
          } else {
            Spacer(Modifier.height(16.dp))
          }

          Button(
            onClick = {
              if (isSignUpMode) {
                onEmailPasswordSignUp(email, password, confirmPassword, displayName)
              } else {
                onEmailPasswordSignIn(email, password)
              }
            },
            enabled = !state.isBusy,
            modifier = Modifier
              .fillMaxWidth()
              .height(52.dp)
              .testTag("email_password_submit_button"),
          ) {
            if (state.isBusy) {
              CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
              )
              Spacer(Modifier.width(10.dp))
              Text(if (isSignUpMode) "Creating account..." else "Signing in...")
            } else {
              Icon(
                imageVector = Icons.AutoMirrored.Filled.Login,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
              )
              Spacer(Modifier.width(10.dp))
              Text(if (isSignUpMode) "Create Account" else "Sign In")
            }
          }

          Spacer(Modifier.height(16.dp))

          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
          ) {
            HorizontalDivider(modifier = Modifier.weight(1f))
            Text(
              text = "OR",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 12.dp),
            )
            HorizontalDivider(modifier = Modifier.weight(1f))
          }

          Spacer(Modifier.height(16.dp))

          OutlinedButton(
            onClick = { onSignIn(AuthCredentialInput.PlatformInteractiveGoogleSignIn) },
            enabled = !state.isBusy,
            modifier = Modifier
              .fillMaxWidth()
              .height(52.dp)
              .testTag("google_sign_in_button"),
          ) {
            Text("Continue with Google")
          }

          Spacer(Modifier.height(12.dp))

          TextButton(
            onClick = { showEnvironmentOptions = !showEnvironmentOptions },
            modifier = Modifier
              .align(Alignment.CenterHorizontally)
              .testTag("toggle_environment_options"),
          ) {
            Text("Workspace: ${state.environment.label}")
            Spacer(Modifier.width(4.dp))
            Icon(
              imageVector = if (showEnvironmentOptions) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
              contentDescription = "Toggle workspace environment options",
              modifier = Modifier.size(18.dp),
            )
          }

          AnimatedVisibility(visible = showEnvironmentOptions) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              EnvironmentSelectorRow(
                selected = state.environment,
                onSelect = onSelectEnvironment,
              )
            }
          }

          if (state.supportsBrowserOAuth) {
            TextButton(
              onClick = { showTokenRecovery = !showTokenRecovery },
              modifier = Modifier.align(Alignment.CenterHorizontally).testTag("toggle_rest_token_signin"),
            ) {
              Icon(
                imageVector = Icons.Filled.Key,
                contentDescription = "Additional sign-in options",
                modifier = Modifier.size(16.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text(if (showTokenRecovery) "Hide Token Sign-In" else "Sign in with Credential Token")
            }

            AnimatedVisibility(visible = showTokenRecovery) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                HorizontalDivider()
                OutlinedTextField(
                  value = idTokenInput,
                  onValueChange = { idTokenInput = it },
                  label = { Text("Google ID Token") },
                  placeholder = { Text("Paste Google credential token") },
                  singleLine = true,
                  modifier = Modifier.fillMaxWidth().testTag("rest_google_id_token_input"),
                )
                OutlinedButton(
                  onClick = { onSignIn(AuthCredentialInput.GoogleIdToken(idTokenInput)) },
                  enabled = !state.isBusy && idTokenInput.isNotBlank(),
                  modifier = Modifier.fillMaxWidth().height(48.dp).testTag("rest_id_token_submit_button"),
                ) {
                  Text("Continue with Google Token")
                }

                OutlinedTextField(
                  value = refreshTokenInput,
                  onValueChange = { refreshTokenInput = it },
                  label = { Text("Session Refresh Token (Optional)") },
                  placeholder = { Text("Paste existing refresh token") },
                  singleLine = true,
                  modifier = Modifier.fillMaxWidth().testTag("rest_refresh_token_input"),
                )
                OutlinedButton(
                  onClick = { onSignIn(AuthCredentialInput.RefreshToken(refreshTokenInput)) },
                  enabled = !state.isBusy && refreshTokenInput.isNotBlank(),
                  modifier = Modifier.fillMaxWidth().height(48.dp).testTag("rest_refresh_token_submit_button"),
                ) {
                  Text("Restore Session")
                }
              }
            }
          }
        }
      }
    }
  }
}
