package io.veilbrowser.app.privacy

/**
 * Balanced, site-compatible anti-fingerprinting and privacy hardening scripts injected into pages.
 *
 * Goals:
 * - Signal Global Privacy Control (GPC) and Do Not Track in JS
 * - Prevent WebRTC local/public IP enumeration leaks
 * - Disable hardware/sensor telemetry APIs (Battery, DeviceMotion/Orientation sensors, AmbientLight)
 * - Inject cosmetic CSS to collapse empty ad placeholders without breaking page layout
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
     * Wraps raw cosmetic CSS in a safe JS snippet that inserts/updates `<style id="veil-cosmetic">`.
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
                el.textContent = '$escaped';
              } catch (_) {}
            })();
        """.trimIndent()
    }
}
