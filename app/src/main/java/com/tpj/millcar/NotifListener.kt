package com.tpj.millcar

import android.service.notification.NotificationListenerService

const val WAZE = "com.waze"

/** Üres: csak azért kell, hogy a rendszer engedje látni és vezérelni az aktív zenelejátszót. */
class NotifListener : NotificationListenerService()
