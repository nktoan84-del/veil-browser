# Veil Browser

A lightweight, zero-telemetry, ephemeral-by-default FOSS Android browser built on hardened Android System WebView and Jetpack Compose (Material 3).

## Core Privacy & Security Guarantees

- **Zero Telemetry & Zero Proprietary SDKs**: No analytics, no crash reporters, no Google Play Services, `WebView.MetricsOptOut = true`, `WebView.EnableSafeBrowsing = false`, no search autocomplete, and `android:allowBackup="false"`.
- **Offline-First Multi-Layer Ad & Tracker Shield**:
  - Bundled core domain, URL, and cosmetic filter rules load locally on first launch with **0 background network calls**.
  - Lock-free `DomainTrie` + ABP/uBO URL matcher running in `WebViewClient.shouldInterceptRequest`.
  - Cosmetic CSS injection hides empty ad slots.
  - Automatic tracking parameter stripping (`utm_*`, `fbclid`, `gclid`, `mc_eid`, `igshid`, etc.) and click-redirector unwrapping (`l.facebook.com`, `google.com/url`, `out.reddit.com`).
  - Optional manual or Wi-Fi-only community filter updates (Peter Lowe, HaGeZi Light, EasyPrivacy).
- **Ephemeral by Default**:
  - One-tap **Wipe** button, pinned **"Tap to erase session"** notification, and automatic wipe when swiped from Recents (`onTaskRemoved`).
  - Erases tabs, cookies, HTTP cache, WebStorage/IndexedDB, form data, history, and per-session shield exceptions while keeping local bookmarks, settings, and filter lists.
- **WebView & Network Hardening**:
  - **HTTPS-Only Mode** with automatic upgrade and explicit per-session warning interstitial (exempts `localhost`, private LAN, `.local`, `.onion`).
  - **External Intent Guard**: prompts before any page can launch external Android apps (`intent://`, `mailto:`, `tel:`, etc.) and blocks `file://` / `content://` / `javascript:` navigation.
  - **Anti-Fingerprinting**: Normalized User-Agent, `Sec-GPC: 1` & `DNT: 1` headers, WebRTC IP-leak blocking, Battery & Sensor API blocking, 3rd-party cookies blocked, strict TLS certificate validation.
  - **On-Device Hardening**: `FLAG_SECURE` enabled by default (toggleable), incognito keyboard (`IME_FLAG_NO_PERSONALIZED_LEARNING`), Scoped Storage downloads (`Downloads/Veil`) with warnings for `.apk` / executable files.
  - **Proxy / Tor Support**: Built-in AndroidX `ProxyController` presets for Orbot/Tor (SOCKS5 / HTTP) and custom proxies.

## Build & Test

```bash
gradle testDebugUnitTest
gradle assembleDebug
gradle assembleRelease
```

Requirements: Android SDK 35, JDK 17+, Gradle 8.8+, Android 10+ (API 29) target devices.
