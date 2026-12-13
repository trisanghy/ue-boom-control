package com.trisanghy.ueboomcontrol

import android.service.notification.NotificationListenerService

// Android requires explicit notification access for cross-app media sessions.
// No notification content is stored or transmitted.
class BoomMediaListener : NotificationListenerService()
