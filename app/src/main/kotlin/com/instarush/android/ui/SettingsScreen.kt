package com.instarush.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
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
                            Text(stringResource(R.string.sign_out), color = MaterialTheme.colorScheme.error)
                        },
                        supportingContent = { Text(stringResource(R.string.sign_out_summary)) },
                        colors = itemColors,
                        modifier = Modifier.clickable(role = Role.Button, onClick = onSignOut),
                    )
                }
            }
        }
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
