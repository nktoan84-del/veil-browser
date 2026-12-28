package io.veilbrowser.app.privacy

/**
 * Balanced, site-compatible anti-fingerprinting, cosmetic CSS injection, and dynamic ad cleaner
 * scripts injected into pages (preferring WebViewCompat.addDocumentStartJavaScript when available).
 */
object AntiFingerprintScripts {

    const val HARDENING_SCRIPT: String = """
        (function() {
          if (window.__veilHardened) return;
          Object.defineProperty(window, '__veilHardened', { value: true, configurable: false });

          try {
            Object.defineProperty(navigator, 'globalPrivacyControl', {
              get: function() { return true; },
              configurable: true
            });
          } catch (_) {}

          try {
            Object.defineProperty(navigator, 'doNotTrack', {
              get: function() { return '1'; },
              configurable: true
            });
          } catch (_) {}

          // Block WebRTC peer connections to prevent local/VPN IP leaks
          try {
            var blockedRtc = function() {
              throw new DOMException('WebRTC disabled by Veil Privacy Shield', 'NotAllowedError');
            };
            if ('RTCPeerConnection' in window) {
              Object.defineProperty(window, 'RTCPeerConnection', { value: blockedRtc, configurable: true });
            }
            if ('webkitRTCPeerConnection' in window) {
              Object.defineProperty(window, 'webkitRTCPeerConnection', { value: blockedRtc, configurable: true });
            }
            if ('RTCDataChannel' in window) {
              Object.defineProperty(window, 'RTCDataChannel', { value: blockedRtc, configurable: true });
            }
          } catch (_) {}

          // Block Battery Status API fingerprinting
          try {
            if (typeof navigator.getBattery === 'function') {
              navigator.getBattery = function() {
                return Promise.reject(new DOMException('Blocked by Veil', 'NotAllowedError'));
              };
            }
          } catch (_) {}

          // Reduce hardware/network fingerprinting surfaces
          try {
            if ('deviceMemory' in navigator) {
              Object.defineProperty(navigator, 'deviceMemory', { get: function() { return 4; }, configurable: true });
            }
            if ('hardwareConcurrency' in navigator) {
              Object.defineProperty(navigator, 'hardwareConcurrency', { get: function() { return 4; }, configurable: true });
            }
          } catch (_) {}

          // Disable generic sensor constructors (accelerometer, gyroscope, ambient light)
          try {
            var sensors = ['Accelerometer', 'Gyroscope', 'LinearAccelerationSensor', 'Magnetometer', 'AmbientLightSensor', 'AbsoluteOrientationSensor', 'RelativeOrientationSensor'];
            for (var i = 0; i < sensors.length; i++) {
              if (sensors[i] in window) {
                Object.defineProperty(window, sensors[i], { value: undefined, configurable: true });
              }
            }
          } catch (_) {}

          // Deny camera/mic enumeration via MediaDevices by default
          try {
            if (navigator.mediaDevices) {
              navigator.mediaDevices.enumerateDevices = function() { return Promise.resolve([]); };
              navigator.mediaDevices.getUserMedia = function() {
                return Promise.reject(new DOMException('Permission denied by Veil', 'NotAllowedError'));
              };
            }
          } catch (_) {}
        })();
    """

    /**
     * Lightweight runtime ad cleaner for SPAs and video players (e.g., YouTube mobile)
     * where ad containers or in-player ad overlays are injected dynamically after page load.
     */
    const val DYNAMIC_AD_CLEANER_SCRIPT: String = """
        (function() {
          if (window.__veilAdCleaner) return;
          Object.defineProperty(window, '__veilAdCleaner', { value: true, configurable: false });

          // Stub common global ad/anti-adblock variables safely without breaking pages
          try {
            var noop = function() {};
            if (typeof window.adsbygoogle === 'undefined') {
              window.adsbygoogle = { loaded: true, push: noop };
            }
          } catch (_) {}

          var host = (location && location.hostname) ? location.hostname.toLowerCase() : '';
          var isYouTube = host === 'youtube.com' || host.endsWith('.youtube.com');

          if (isYouTube) {
            var skipYouTubeAds = function() {
              try {
                var player = document.querySelector('.html5-video-player');
                if (player && player.classList.contains('ad-showing')) {
                  var video = player.querySelector('video');
                  if (video && isFinite(video.duration) && video.duration > 0) {
                    video.muted = true;
                    video.currentTime = video.duration;
                  }
                  var skipBtn = document.querySelector(
                    '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, button[class*="skip"]'
                  );
                  if (skipBtn) skipBtn.click();
                }
                var overlays = document.querySelectorAll(
                  'ytm-promoted-sparkles-web-renderer, ytm-promoted-video-renderer, ytd-ad-slot-renderer, ad-slot-renderer, .ytp-ad-overlay-close-button'
                );
                for (var i = 0; i < overlays.length; i++) {
                  if (overlays[i].classList && overlays[i].classList.contains('ytp-ad-overlay-close-button')) {
                    overlays[i].click();
                  } else {
                    overlays[i].style.setProperty('display', 'none', 'important');
                  }
                }
              } catch (_) {}
            };

            setInterval(skipYouTubeAds, 600);
          }
        })();
    """

    /**
     * Wraps chunked cosmetic CSS in a safe JS snippet that inserts/updates `<style id="veil-cosmetic">`.
     */
    fun buildCosmeticInjectionScript(css: String): String {
        if (css.isBlank()) return ""
        val escaped = css
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "")
            .replace("\r", "")
        return """
            (function() {
              try {
                var id = 'veil-cosmetic';
                var el = document.getElementById(id);
                if (!el) {
                  el = document.createElement('style');
                  el.id = id;
                  el.type = 'text/css';
                  (document.head || document.documentElement).appendChild(el);
                }
                if (el.textContent !== '$escaped') {
                  el.textContent = '$escaped';
                }
              } catch (_) {}
            })();
        """.trimIndent()
    }
}
