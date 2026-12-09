package com.audi.audio

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat

/**
 * NotificationListenerService required by Android's [android.media.session.MediaSessionManager]
 * to observe active media sessions from external streaming and local music apps.
 */
class AudioNotificationListenerService : NotificationListenerService() {

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    // No-op: bound solely to enable MediaSessionManager active session access.
  }

  override fun onNotificationRemoved(sbn: StatusBarNotification?) {
    // No-op
  }

  companion object {
    fun componentName(context: Context): ComponentName =
      ComponentName(context.applicationContext, AudioNotificationListenerService::class.java)

    fun isEnabled(context: Context): Boolean =
      NotificationManagerCompat.getEnabledListenerPackages(context.applicationContext)
        .contains(context.packageName)
  }
}
