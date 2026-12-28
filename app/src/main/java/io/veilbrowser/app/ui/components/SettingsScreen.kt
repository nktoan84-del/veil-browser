package io.veilbrowser.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.veilbrowser.app.BuildConfig
import io.veilbrowser.app.model.BrowserSettings
import io.veilbrowser.app.model.ProxyConfig
import io.veilbrowser.app.model.ProxyMode
import io.veilbrowser.app.model.SearchEngine
import io.veilbrowser.app.model.ThemeMode
import io.veilbrowser.app.privacy.FilterStats

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: BrowserSettings,
    filterStats: FilterStats,
    isUpdatingFilters: Boolean,
    proxyStatusMessage: String?,
    onBack: () -> Unit,
    onSelectSearchEngine: (SearchEngine) -> Unit,
    onCustomSearchTemplateChange: (String) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onForceWebDarkChange: (Boolean) -> Unit,
    onFlagSecureChange: (Boolean) -> Unit,
    onHttpsOnlyChange: (Boolean) -> Unit,
    onAntiFingerprintChange: (Boolean) -> Unit,
    onAutoUpdateWifiChange: (Boolean) -> Unit,
    onUpdateFiltersNow: () -> Unit,
    onUpdateProxyConfig: (ProxyConfig) -> Unit
) {
    var customSearchDraft by remember(settings.customSearchTemplate) {
        mutableStateOf(settings.customSearchTemplate)
    }
    var customProxyHost by remember(settings.proxyConfig.customHost) {
        mutableStateOf(settings.proxyConfig.customHost)
    }
    var customProxyPort by remember(settings.proxyConfig.customPort) {
        mutableStateOf(settings.proxyConfig.customPort.toString())
    }
    var customProxyScheme by remember(settings.proxyConfig.customScheme) {
        mutableStateOf(settings.proxyConfig.customScheme)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { SectionHeader("Privacy & Security") }

            item {
                SettingsSwitchRow(
                    title = "HTTPS-Only Mode",
                    subtitle = "Automatically upgrade HTTP to HTTPS and warn before unencrypted sites",
                    checked = settings.httpsOnlyEnabled,
                    onCheckedChange = onHttpsOnlyChange
                )
            }
            item {
                SettingsSwitchRow(
                    title = "Screen Privacy (FLAG_SECURE)",
                    subtitle = "Hide preview in Recents and block screenshots",
                    checked = settings.flagSecureEnabled,
                    onCheckedChange = onFlagSecureChange
                )
            }
            item {
                SettingsSwitchRow(
                    title = "Anti-Fingerprinting & WebRTC Guard",
                    subtitle = "Send GPC header, block WebRTC IP leaks, battery, and motion sensors",
                    checked = settings.antiFingerprintEnabled,
                    onCheckedChange = onAntiFingerprintChange
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }
            item { SectionHeader("Ad & Tracker Filter Lists") }

            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "${filterStats.totalRules} active rules (${filterStats.domainCount} domains, ${filterStats.urlRuleCount} URL rules, ${filterStats.cosmeticRuleCount} cosmetic)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = onUpdateFiltersNow,
                        enabled = !isUpdatingFilters
                    ) {
                        Text(if (isUpdatingFilters) "Updating filters…" else "Update Community Filters Now")
                    }
                }
            }

            item {
                SettingsSwitchRow(
                    title = "Auto-update filters on Wi-Fi",
                    subtitle = "Optional daily update from public FOSS lists (EasyPrivacy, Peter Lowe, HaGeZi). Off by default for 0 background connections.",
                    checked = settings.autoUpdateFiltersWifi,
                    onCheckedChange = onAutoUpdateWifiChange
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }
            item { SectionHeader("Search Engine (Autocomplete Always Off)") }

            item {
                Column {
                    SearchEngine.entries.forEach { engine ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectSearchEngine(engine) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.searchEngine == engine,
                                onClick = { onSelectSearchEngine(engine) }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(engine.displayName, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (settings.searchEngine == SearchEngine.CUSTOM) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = customSearchDraft,
                            onValueChange = {
                                customSearchDraft = it
                                onCustomSearchTemplateChange(it)
                            },
                            label = { Text("Custom Search URL (use %s for query)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }
            item { SectionHeader("Proxy / Orbot / Tor") }

            item {
                Column {
                    ProxyMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onUpdateProxyConfig(settings.proxyConfig.copy(mode = mode))
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.proxyConfig.mode == mode,
                                onClick = {
                                    onUpdateProxyConfig(settings.proxyConfig.copy(mode = mode))
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(mode.displayName, style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    if (settings.proxyConfig.mode == ProxyMode.CUSTOM) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = customProxyScheme,
                                onValueChange = { customProxyScheme = it },
                                label = { Text("Scheme") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = customProxyHost,
                                onValueChange = { customProxyHost = it },
                                label = { Text("Host") },
                                singleLine = true,
                                modifier = Modifier.weight(1.5f)
                            )
                            OutlinedTextField(
                                value = customProxyPort,
                                onValueChange = { customProxyPort = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Port") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                val port = customProxyPort.toIntOrNull() ?: 9050
                                onUpdateProxyConfig(
                                    ProxyConfig(
                                        mode = ProxyMode.CUSTOM,
                                        customScheme = customProxyScheme.ifBlank { "socks5" },
                                        customHost = customProxyHost.ifBlank { "127.0.0.1" },
                                        customPort = port
                                    )
                                )
                            }
                        ) {
                            Text("Apply Custom Proxy")
                        }
                    }

                    if (!proxyStatusMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = proxyStatusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }
            item { SectionHeader("Appearance") }

            item {
                Column {
                    ThemeMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectThemeMode(mode) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.themeMode == mode,
                                onClick = { onSelectThemeMode(mode) }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(mode.displayName, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            item {
                SettingsSwitchRow(
                    title = "Force Dark Mode on Websites",
                    subtitle = "Apply WebView algorithmic darkening to bright web pages",
                    checked = settings.forceWebDark,
                    onCheckedChange = onForceWebDarkChange
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }
            item { SectionHeader("About Veil Browser") }
            item {
                Column(modifier = Modifier.padding(bottom = 32.dp)) {
                    Text(
                        text = "Veil Browser v${BuildConfig.VERSION_NAME} (FOSS)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Zero analytics, zero telemetry, zero Google Play Services, no cloud backup, and WebView MetricsOptOut + SafeBrowsing disabled by default.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
    )
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
