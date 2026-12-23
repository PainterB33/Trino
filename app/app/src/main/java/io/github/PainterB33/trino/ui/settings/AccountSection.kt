package io.github.PainterB33.trino.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.data.account.AccountState
import io.github.PainterB33.trino.data.account.AccountUser
import io.github.PainterB33.trino.data.account.AuthError
import io.github.PainterB33.trino.ui.account.AccountController
import io.github.PainterB33.trino.ui.components.TrinoButton
import io.github.PainterB33.trino.ui.components.TrinoButtonVariant
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/**
 * Optional cloud account section of the settings tab: email/password
 * sign-in and sign-up, Google via Credential Manager, and sign-out.
 * Everything stays usable without an account.
 */
@Composable
fun AccountSection(
    controller: AccountController,
    modifier: Modifier = Modifier,
) {
    val ui by controller.ui.collectAsState()
    SettingsSection(titleRes = R.string.settings_account, modifier = modifier) {
        when (val account = ui.account) {
            AccountState.NotConfigured ->
                AccountBody(textRes = R.string.account_unavailable)

            AccountState.SignedOut ->
                SignedOutAccountForm(ui = ui, controller = controller)

            is AccountState.SignedIn ->
                SignedInAccountRow(user = account.user, busy = ui.busy, onSignOut = controller::signOut)
        }
    }
}

@Composable
private fun SignedOutAccountForm(
    ui: AccountController.UiState,
    controller: AccountController,
) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    val canSubmit = email.isNotBlank() && password.isNotBlank() && !ui.busy

    AccountBody(textRes = R.string.account_body)

    Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
        AccountTextField(
            value = email,
            onValueChange = { email = it },
            labelRes = R.string.account_email_hint,
            keyboardType = KeyboardType.Email,
        )
        AccountTextField(
            value = password,
            onValueChange = { password = it },
            labelRes = R.string.account_password_hint,
            keyboardType = KeyboardType.Password,
            password = true,
        )
        ui.error?.let { error ->
            Text(
                text = stringResource(error.messageRes()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        TrinoButton(
            text = stringResource(R.string.account_sign_in),
            onClick = { controller.signInWithEmail(email, password) },
            enabled = canSubmit,
            modifier = Modifier.fillMaxWidth(),
        )
        TrinoButton(
            text = stringResource(R.string.account_sign_up),
            onClick = { controller.signUpWithEmail(email, password) },
            variant = TrinoButtonVariant.SECONDARY,
            enabled = canSubmit,
            modifier = Modifier.fillMaxWidth(),
        )
        GoogleSignInButton(ui = ui, controller = controller)
    }
}

@Composable
private fun GoogleSignInButton(
    ui: AccountController.UiState,
    controller: AccountController,
) {
    val context = LocalContext.current
    TrinoButton(
        text = stringResource(R.string.account_google),
        onClick = {
            context.findActivity()?.let(controller::signInWithGoogle)
        },
        variant = TrinoButtonVariant.SECONDARY,
        enabled = !ui.busy,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SignedInAccountRow(
    user: AccountUser,
    busy: Boolean,
    onSignOut: () -> Unit,
) {
    val label = user.email ?: user.displayName
    val textRes =
        if (label != null) R.string.account_signed_in_as else R.string.account_signed_in
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text =
                if (label != null) {
                    stringResource(textRes, label)
                } else {
                    stringResource(textRes)
                },
            style = MaterialTheme.typography.bodyMedium,
            color = trinoColors.ink,
            modifier = Modifier.weight(1f).padding(end = TrinoSpacing.md),
        )
        TrinoButton(
            text = stringResource(R.string.account_sign_out),
            onClick = onSignOut,
            variant = TrinoButtonVariant.GHOST,
            enabled = !busy,
        )
    }
}

@Composable
private fun AccountTextField(
    value: String,
    onValueChange: (String) -> Unit,
    labelRes: Int,
    keyboardType: KeyboardType,
    password: Boolean = false,
) {
    val colors = trinoColors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(labelRes)) },
        singleLine = true,
        visualTransformation =
            if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.leaf,
                unfocusedBorderColor = colors.nightLine,
                focusedLabelColor = colors.leaf,
                unfocusedLabelColor = colors.mist,
                cursorColor = colors.leaf,
                focusedTextColor = colors.ink,
                unfocusedTextColor = colors.ink,
            ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun AccountBody(textRes: Int) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.bodyMedium,
        color = trinoColors.ink,
    )
}

private fun AuthError.messageRes(): Int =
    when (this) {
        AuthError.INVALID_EMAIL -> R.string.account_error_invalid_email
        AuthError.INVALID_CREDENTIALS -> R.string.account_error_invalid_credentials
        AuthError.EMAIL_IN_USE -> R.string.account_error_email_in_use
        AuthError.WEAK_PASSWORD -> R.string.account_error_weak_password
        AuthError.ACCOUNT_EXISTS_DIFFERENT_METHOD -> R.string.account_error_different_method
        AuthError.NETWORK -> R.string.account_error_network
        AuthError.TOO_MANY_REQUESTS -> R.string.account_error_too_many
        AuthError.CANCELLED -> R.string.account_error_cancelled
        AuthError.NO_CREDENTIAL -> R.string.account_error_no_credential
        AuthError.UNAVAILABLE -> R.string.account_error_unavailable
        AuthError.UNKNOWN -> R.string.account_error_unknown
    }
