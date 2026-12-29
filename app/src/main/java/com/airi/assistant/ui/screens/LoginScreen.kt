package com.airi.assistant.ui.screens

import com.airi.assistant.ui.theme.*

import com.airi.assistant.ui.theme.AiriTheme
import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.analytics.AnalyticsService
import com.airi.assistant.domain.auth.AuthService
import com.airi.assistant.integrations.google.GoogleCredentialManagerClient
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/**
 * LoginScreen — ask 3: AuthService enforcement.
 *
 * All Firebase calls are now routed through [AuthService] injected via the
 * [authService] parameter. No direct [FirebaseAuth.getInstance()] calls remain
 * in this composable, eliminating vendor lock-in risk at the UI layer.
 *
 * The Google ID-token exchange and GitHub OAuth launch are still initiated from
 * the UI (they require Activity context and an Android launcher) but the actual
 * Firebase credential exchange is delegated to [AuthService.signInWithGoogleCredential]
 * and [AuthService.signInWithGitHub] respectively.
 */
@Composable
fun LoginScreen(
    authService: AuthService,
    onSignIn: (String, String, (String?) -> Unit) -> Unit,
    onCreateAccount: (String, String, (String?) -> Unit) -> Unit,
    onGoogleLoginSuccess: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<LoginFeedback?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var isSignUp by remember { mutableStateOf(false) }
    var showEmailForm by remember { mutableStateOf(false) }
    val googleCredentialClient = remember(context) { GoogleCredentialManagerClient(context) }
    val coroutineScope = rememberCoroutineScope()
    fun signInWithGitHub() {
        if (activity == null) {
            feedback = LoginFeedback.GITHUB_CONTEXT_UNAVAILABLE
            return
        }
        isLoading = true
        feedback = null
        authService.signInWithGitHub(
            activity  = activity,
            onSuccess = {
                isLoading = false
                AnalyticsService.login("github")
                onGoogleLoginSuccess()
            },
            onFailure = { message ->
                isLoading = false
                feedback = if (message == AuthService.ACCOUNT_EXISTS) LoginFeedback.ACCOUNT_EXISTS
                    else LoginFeedback.GITHUB_FAILED
            }
        )
    }
    fun validateInputs(): Boolean {
        val validation = LoginFeedbackPolicy.emailValidation(email, password, isNewAccount = isSignUp)
        feedback = validation
        return validation == null
    }
    val bgColor     = AiriTheme.background
    val buttonBg    = AiriTheme.surfaceVariant
    val accentColor = AiriTheme.primary
    val dividerLine = AiriTheme.outline

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(60.dp))
            Image(
                painter            = painterResource(id = R.drawable.ic_launcher_fg),
                contentDescription = "AIRI",
                modifier           = Modifier
                    .size(100.dp)
                    .clip(AIRIShapes.xl)
            )
            Spacer(Modifier.height(32.dp))
            Text(
                text       = stringResource(R.string.welcome_greeting),
                fontSize   = 28.sp,
                fontWeight = FontWeight.Bold,
                color      = AiriTheme.onBackground,
                textAlign  = TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))
            feedback?.let { LoginFeedbackBanner(it) }
            // Shown so the fingerprint can be copied into Firebase from the phone itself.
            if (feedback == LoginFeedback.GOOGLE_SHA_MISMATCH && activity != null) {
                val fingerprints = remember(activity) { googleCredentialClient.installedFingerprints(activity) }
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        text = fingerprints.joinToString("\n") { "SHA-1: $it" },
                        fontSize = 12.sp,
                        color = AiriTheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(if (feedback == null) 16.dp else 12.dp))
            LoginButton(
                onClick  = { signInWithGitHub() },
                enabled  = !isLoading,
                bgColor  = buttonBg,
                iconResId = R.drawable.ic_github,
                iconTint = AiriTheme.onSurface,
                text     = stringResource(R.string.continue_with_github)
            )
            Spacer(Modifier.height(12.dp))
            LoginButton(
                onClick = {
                    feedback = null
                    val loginActivity = activity ?: run {
                        feedback = LoginFeedback.GOOGLE_CREDENTIAL_MANAGER_FAILURE
                        return@LoginButton
                    }
                    isLoading = true
                    coroutineScope.launch {
                        googleCredentialClient.signIn(loginActivity).fold(
                            onSuccess = { credential ->
                                authService.signInWithGoogleCredential(credential.idToken) { error ->
                                    isLoading = false
                                    if (error == null) {
                                        AnalyticsService.login("google")
                                        onGoogleLoginSuccess()
                                    } else {
                                        feedback = LoginFeedbackPolicy.googleAuthFailure(error)
                                    }
                                }
                            },
                            onFailure = { error ->
                                isLoading = false
                                feedback = LoginFeedbackPolicy.googleCredentialFailure(error)
                            },
                        )
                    }
                },
                enabled   = !isLoading,
                bgColor   = buttonBg,
                iconResId = R.drawable.ic_google,
                text      = stringResource(R.string.continue_with_google)
            )
            Spacer(Modifier.height(24.dp))
            Row(
                modifier          = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Divider(
                    modifier = Modifier.weight(1f),
                    color    = dividerLine
                )
                Text(
                    text     = stringResource(R.string.login_or_divider),
                    color    = AiriTheme.onBackground.copy(alpha = 0.45f),
                    fontSize = 13.sp
                )
                Divider(
                    modifier = Modifier.weight(1f),
                    color    = dividerLine
                )
            }
            Spacer(Modifier.height(24.dp))
            LoginButton(
                onClick   = { showEmailForm = !showEmailForm; feedback = null },
                enabled   = !isLoading,
                bgColor   = buttonBg,
                icon      = Icons.Outlined.Email,
                text      = stringResource(R.string.continue_with_email)
            )
            if (showEmailForm) {
                Spacer(Modifier.height(24.dp))

                OutlinedTextField(
                    value         = email,
                    onValueChange = { email = it; feedback = null },
                    label         = { Text(stringResource(R.string.login_email_label)) },
                    leadingIcon   = {
                        Icon(Icons.Outlined.Email, contentDescription = null,
                            tint = AiriTheme.onSurfaceVariant)
                    },
                    modifier    = Modifier.fillMaxWidth(),
                    singleLine  = true,
                    shape       = AIRIShapes.md,
                    colors      = loginFieldColors(accentColor)
                )

                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value         = password,
                    onValueChange = { password = it; feedback = null },
                    label         = { Text(stringResource(R.string.login_password_label)) },
                    leadingIcon   = {
                        Icon(Icons.Outlined.Lock, contentDescription = null,
                            tint = AiriTheme.onSurfaceVariant)
                    },
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Outlined.Visibility
                                              else Icons.Outlined.VisibilityOff,
                                contentDescription = stringResource(
                                    if (passwordVisible) R.string.login_hide_password else R.string.login_show_password
                                ),
                                tint = AiriTheme.onSurfaceVariant
                            )
                        }
                    },
                    visualTransformation = if (passwordVisible) VisualTransformation.None
                                           else PasswordVisualTransformation(),
                    modifier   = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape      = AIRIShapes.md,
                    colors     = loginFieldColors(accentColor)
                )

                Spacer(Modifier.height(20.dp))

                Button(
                    onClick = {
                        if (!validateInputs()) return@Button
                        isLoading = true
                        feedback = null
                        if (isSignUp) {
                            onCreateAccount(email, password) { error ->
                                isLoading = false
                                feedback = if (error == null) null else LoginFeedback.EMAIL_AUTH_FAILED
                            }
                        } else {
                            onSignIn(email, password) { error ->
                                isLoading = false
                                feedback = if (error == null) null else LoginFeedback.EMAIL_AUTH_FAILED
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    enabled = !isLoading,
                    shape   = AIRIShapes.md,
                    colors  = ButtonDefaults.buttonColors(
                        containerColor         = accentColor,
                        contentColor           = AiriTheme.onSurface,
                        disabledContainerColor = accentColor.copy(alpha = 0.4f)
                    )
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            color       = AiriTheme.onBackground,
                            strokeWidth = 2.dp,
                            modifier    = Modifier.size(20.dp)
                        )
                    } else {
                        Text(
                            text       = stringResource(if (isSignUp) R.string.create_account else R.string.sign_in),
                            fontWeight = FontWeight.SemiBold,
                            fontSize   = 16.sp
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                TextButton(onClick = { isSignUp = !isSignUp; feedback = null }) {
                    Text(
                        text       = stringResource(
                            if (isSignUp) R.string.login_existing_account else R.string.login_new_account
                        ),
                        fontSize   = 14.sp,
                        color      = accentColor,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Spacer(Modifier.height(40.dp))
            Text(
                text      = stringResource(R.string.login_terms_privacy),
                fontSize  = 11.sp,
                color     = AiriTheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun LoginFeedbackBanner(feedback: LoginFeedback) {
    val message = when (feedback) {
        LoginFeedback.GOOGLE_NOT_CONFIGURED,
        LoginFeedback.GOOGLE_CLIENT_ID_MISSING -> stringResource(R.string.login_google_client_id_missing)
        LoginFeedback.GOOGLE_FIREBASE_CONFIG_MISSING -> stringResource(R.string.login_google_firebase_config_missing)
        LoginFeedback.GOOGLE_PROVIDER_DISABLED -> stringResource(R.string.login_google_provider_disabled)
        LoginFeedback.GOOGLE_SHA_MISMATCH -> stringResource(R.string.login_google_sha_mismatch)
        LoginFeedback.GOOGLE_APP_MISCONFIGURED -> stringResource(R.string.login_google_app_misconfigured)
        LoginFeedback.GOOGLE_CREDENTIAL_MANAGER_FAILURE -> stringResource(R.string.login_google_credential_failure)
        LoginFeedback.GOOGLE_NETWORK_FAILURE -> stringResource(R.string.login_google_network_failure)
        LoginFeedback.GOOGLE_UNKNOWN_FAILURE -> stringResource(R.string.login_google_unknown_failure)
        LoginFeedback.GOOGLE_CANCELLED -> stringResource(R.string.login_google_cancelled)
        LoginFeedback.GOOGLE_NO_ID_TOKEN -> stringResource(R.string.login_google_no_id_token)
        LoginFeedback.GOOGLE_EXCHANGE_FAILED -> stringResource(R.string.login_google_exchange_failed)
        LoginFeedback.GOOGLE_NO_ACCOUNT -> stringResource(R.string.login_google_no_account)
        LoginFeedback.GOOGLE_PLAY_SERVICES -> stringResource(R.string.login_google_play_services)
        LoginFeedback.GITHUB_CONTEXT_UNAVAILABLE -> stringResource(R.string.login_github_context_unavailable)
        LoginFeedback.GITHUB_FAILED -> stringResource(R.string.login_github_failed)
        LoginFeedback.ACCOUNT_EXISTS -> stringResource(R.string.login_account_exists)
        LoginFeedback.EMAIL_REQUIRED -> stringResource(R.string.login_email_required)
        LoginFeedback.EMAIL_INVALID -> stringResource(R.string.login_email_invalid)
        LoginFeedback.PASSWORD_TOO_SHORT -> stringResource(R.string.login_password_too_short)
        LoginFeedback.NEW_PASSWORD_TOO_SHORT -> stringResource(R.string.login_new_password_too_short)
        LoginFeedback.EMAIL_AUTH_FAILED -> stringResource(R.string.login_email_auth_failed)
    }
    Surface(
        color = AiriTheme.error.copy(alpha = 0.14f),
        contentColor = AiriTheme.onBackground,
        shape = AIRIShapes.md,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = message,
            color = AiriTheme.error,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun LoginButton(
    onClick: () -> Unit,
    enabled: Boolean,
    bgColor: Color,
    iconResId: Int? = null,
    iconTint: Color = Color.Unspecified,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    text: String
) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
        enabled = enabled,
        shape   = AIRIShapes.md,
        colors  = ButtonDefaults.buttonColors(
            containerColor         = bgColor,
            contentColor           = AiriTheme.onSurface,
            disabledContainerColor = bgColor.copy(alpha = 0.5f),
            disabledContentColor   = AiriTheme.onSurface.copy(alpha = 0.5f)
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
        contentPadding = PaddingValues(horizontal = 20.dp)
    ) {
        Row(
            verticalAlignment      = Alignment.CenterVertically,
            horizontalArrangement  = Arrangement.Center,
            modifier               = Modifier.fillMaxWidth()
        ) {
            if (iconResId != null) {
                Icon(
                    painter            = painterResource(id = iconResId),
                    contentDescription = null,
                    modifier           = Modifier.size(20.dp),
                    tint               = iconTint
                )
            } else if (icon != null) {
                Icon(
                    imageVector        = icon,
                    contentDescription = null,
                    modifier           = Modifier.size(20.dp),
                    tint               = AiriTheme.onBackground.copy(alpha = 0.8f)
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text       = text,
                fontWeight = FontWeight.SemiBold,
                fontSize   = 16.sp,
                color      = AiriTheme.onBackground
            )
        }
    }
}

@Composable
private fun loginFieldColors(accentColor: Color) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor      = accentColor,
    unfocusedBorderColor    = AiriTheme.outline,
    focusedTextColor        = AiriTheme.onSurface,
    unfocusedTextColor      = AiriTheme.onSurface,
    focusedLabelColor       = accentColor,
    unfocusedLabelColor     = AiriTheme.onSurfaceVariant,
    cursorColor             = accentColor,
    focusedContainerColor   = AiriTheme.surface,
    unfocusedContainerColor = AiriTheme.surface,
)
