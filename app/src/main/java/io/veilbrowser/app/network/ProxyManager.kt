package io.veilbrowser.app.network

import androidx.webkit.ProxyConfig as WebKitProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import io.veilbrowser.app.model.ProxyConfig
import io.veilbrowser.app.model.ProxyMode
import java.util.concurrent.Executor

data class ProxyApplyResult(
    val supported: Boolean,
    val applied: Boolean,
    val message: String
)

/**
 * Configures WebView-level proxy routing (Orbot / Tor / SOCKS5 / HTTP) using AndroidX
 * ProxyController without requiring Android VPN permission.
 */
object ProxyManager {

    private val directExecutor = Executor { runnable -> runnable.run() }

    fun isProxyOverrideSupported(): Boolean {
        return WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
    }

    fun apply(config: ProxyConfig, onComplete: (ProxyApplyResult) -> Unit = {}) {
        if (!isProxyOverrideSupported()) {
            onComplete(
                ProxyApplyResult(
                    supported = false,
                    applied = false,
                    message = "System WebView does not support proxy override."
                )
            )
            return
        }

        val controller = ProxyController.getInstance()
        val ruleUrl = config.toProxyRuleUrl()

        if (config.mode == ProxyMode.DIRECT || ruleUrl == null) {
            try {
                controller.clearProxyOverride(directExecutor) {
                    onComplete(
                        ProxyApplyResult(
                            supported = true,
                            applied = true,
                            message = "Direct connection active."
                        )
                    )
                }
            } catch (e: Exception) {
                onComplete(
                    ProxyApplyResult(
                        supported = true,
                        applied = false,
                        message = "Failed to clear proxy: ${e.message}"
                    )
                )
            }
            return
        }

        try {
            val builder = WebKitProxyConfig.Builder()
                .addProxyRule(ruleUrl)
                .addBypassRule("localhost")
                .addBypassRule("127.0.0.1")
                .addBypassRule("<local>")

            controller.setProxyOverride(builder.build(), directExecutor) {
                onComplete(
                    ProxyApplyResult(
                        supported = true,
                        applied = true,
                        message = "Proxy active: $ruleUrl"
                    )
                )
            }
        } catch (e: Exception) {
            onComplete(
                ProxyApplyResult(
                    supported = true,
                    applied = false,
                    message = "Invalid proxy configuration: ${e.message}"
                )
            )
        }
    }
}
