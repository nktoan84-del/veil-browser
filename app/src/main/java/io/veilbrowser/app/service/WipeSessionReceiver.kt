package io.veilbrowser.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.veilbrowser.app.VeilApplication

/**
 * Triggered when the user taps the pinned "Tap to erase session" notification.
 * Immediately wipes all ephemeral session data and notifies any active UI.
 */
class WipeSessionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_WIPE_SESSION) return
        val app = context.applicationContext as? VeilApplication
        app?.performImmediateWipe()
        SessionLifecycleService.stopWatching(context)
    }

    companion object {
        const val ACTION_WIPE_SESSION = "io.veilbrowser.app.ACTION_WIPE_SESSION"
    }
}
