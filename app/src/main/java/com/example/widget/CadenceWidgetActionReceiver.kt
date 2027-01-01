package com.example.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Non-exported receiver handling internal widget playback action PendingIntents.
 * Keeps [CadencePlayerWidgetProvider] strictly limited to system AppWidget broadcasts.
 */
class CadenceWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        when (action) {
            CadencePlayerWidgetProvider.ACTION_TOGGLE_PLAY_PAUSE,
            CadencePlayerWidgetProvider.ACTION_NEXT,
            CadencePlayerWidgetProvider.ACTION_PREVIOUS ->
                CadencePlayerWidgetProvider.forwardActionToService(context, action)
        }
    }
}
