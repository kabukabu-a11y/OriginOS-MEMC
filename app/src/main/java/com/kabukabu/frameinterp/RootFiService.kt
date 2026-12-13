package com.kabukabu.frameinterp

import android.content.Intent
import android.os.IBinder
import com.topjohnwu.superuser.ipc.RootService

/**
 * Root mode: FiService running in a root process via libsu, so Shizuku
 * does not need to be started again after every reboot. Same AIDL
 * interface as the Shizuku UserService; WatchService picks one or the
 * other based on the rootMode setting.
 */
class RootFiService : RootService() {
    override fun onBind(intent: Intent): IBinder = FiService(applicationContext)
}
