package com.instarush.android.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.instarush.android.R
import com.instarush.domain.model.BrowserPhase

@Composable
internal fun SettingsScreen(
    state: BrowserUiState,
    onBack: () -> Unit,
    onDesktopMode: () -> Unit,
    onReopen: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
) {
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(backFocus) { backFocus.requestFocus() }
    val canChangeDisplay = state.phase == BrowserPhase.Browsing
    val itemColors = ListItemDefaults.colors(
        headlineColor = MaterialTheme.colorScheme.onSurface,
        supportingColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.focusRequester(backFocus)) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_back),
                    contentDescription = stringResource(R.string.back),
                )
            }
            Text(
                text = stringResource(R.string.settings),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 4.dp).semantics { heading() },
            )
        }
        Column(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsHeading(stringResource(R.string.settings_browser))
            Surface(shape = RoundedCornerShape(16.dp)) {
                Column {
                    ListItem(
                        headlineContent = {
                            Text(
                                text = stringResource(R.string.desktop_mode),
                                color = if (canChangeDisplay) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        supportingContent = {
                            Text(
                                stringResource(
                                    when {
                                        !canChangeDisplay -> R.string.desktop_mode_unavailable
                                        state.desktopMode -> R.string.desktop_mode_active
                                        else -> R.string.mobile_mode_active
                                    },
                                ),
                            )
                        },
                        trailingContent = {
                            Switch(checked = state.desktopMode, enabled = canChangeDisplay, onCheckedChange = null)
                        },
                        colors = itemColors,
                        modifier = Modifier.toggleable(
                            value = state.desktopMode,
                            enabled = canChangeDisplay,
                            role = Role.Switch,
                            onValueChange = { onDesktopMode() },
                        ),
                    )
                    if (state.lastLink != null) {
                        HorizontalDivider()
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.reopen)) },
                            colors = itemColors,
                            modifier = Modifier.clickable(role = Role.Button, onClick = onReopen),
                        )
                    }
                }
            }
            SettingsHeading(stringResource(R.string.settings_account), modifier = Modifier.padding(top = 12.dp))
            Surface(shape = RoundedCornerShape(16.dp)) {
                val cookies = state.instagramCookies
                if (cookies == null) {
                    Column {
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.sign_in)) },
                            supportingContent = { Text(stringResource(R.string.sign_in_summary)) },
                            colors = itemColors,
                            modifier = Modifier.clickable(role = Role.Button, onClick = onSignIn),
                        )
                        HorizontalDivider()
                        ListItem(
                            headlineContent = {
                                Text(stringResource(R.string.clear_browser_data), color = MaterialTheme.colorScheme.error)
                            },
                            colors = itemColors,
                            modifier = Modifier.clickable(role = Role.Button, onClick = onSignOut),
                        )
                    }
                } else {
                    Column {
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.instagram_name)) },
                            supportingContent = {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                                    Text(stringResource(R.string.instagram_signed_in))
                                }
                            },
                            colors = itemColors,
                        )
                        HorizontalDivider()
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.instagram_cookies)) },
                            supportingContent = {
                                Text(pluralStringResource(
                                    R.plurals.instagram_cookie_summary, cookies.count,
                                    cookies.count, localizedBytes(cookies.bytes),
                                ))
                            },
                            colors = itemColors,
                            trailingContent = {
                                IconButton(onClick = onSignOut) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_delete),
                                        contentDescription = stringResource(R.string.sign_out),
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            },
                        )
                    }
                }
            }
            SettingsHeading(stringResource(R.string.settings_about), modifier = Modifier.padding(top = 12.dp))
            AboutCard()
        }
    }
}

private const val PROJECT_URL = "https://github.com/Juankyyy/instarush"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutCard() {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val version = remember(context) {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }
    val appName = stringResource(R.string.app_name)
    val linkUnavailable = stringResource(R.string.settings_about_link_unavailable)
    val openLink: (String) -> Unit = { url ->
        try {
            uriHandler.openUri(url)
        } catch (_: IllegalArgumentException) {
            Toast.makeText(context, linkUnavailable, Toast.LENGTH_SHORT).show()
        }
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (version == null) appName else stringResource(R.string.settings_about_version, appName, version),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(R.drawable.instarush_logo),
                    contentDescription = null,
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)),
                )
                Text(
                    stringResource(R.string.settings_about_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AboutLink(R.string.settings_about_repository, R.drawable.ic_external_link) { openLink(PROJECT_URL) }
                AboutLink(R.string.settings_about_latest_release, R.drawable.ic_download) {
                    openLink("$PROJECT_URL/releases/latest")
                }
                AboutLink(R.string.settings_about_report_issue, R.drawable.ic_bug) { openLink("$PROJECT_URL/issues/new") }
            }
        }
    }
}

@Composable
private fun AboutLink(label: Int, icon: Int, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(label), modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun SettingsHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
        modifier = modifier.padding(start = 8.dp).semantics { heading() },
    )
}
