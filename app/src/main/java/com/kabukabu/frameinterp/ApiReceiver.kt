package com.kabukabu.frameinterp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * External Intent API for Tasker / MacroDroid etc.
 *
 * Send a broadcast with one of these actions:
 *   com.kabukabu.frameinterp.action.START
 *   com.kabukabu.frameinterp.action.STOP
 *   com.kabukabu.frameinterp.action.PAUSE_ONCE
 *   com.kabukabu.frameinterp.action.CYCLE_MODE
 *   com.kabukabu.frameinterp.action.REMEASURE_AUTO
 *   com.kabukabu.frameinterp.action.TOGGLE_SR
 *   com.kabukabu.frameinterp.action.TOGGLE_HZ
 *   com.kabukabu.frameinterp.action.RESET
 *
 * Note: any app can send these. They only start/stop interpolation with
 * the settings already configured in the app; no settings can be changed
 * through this API.
 */
class ApiReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = when (intent.action) {
            "com.kabukabu.frameinterp.action.START" -> WatchService.ACTION_START
            "com.kabukabu.frameinterp.action.STOP" -> WatchService.ACTION_STOP
            "com.kabukabu.frameinterp.action.PAUSE_ONCE" -> WatchService.ACTION_PAUSE_ONCE
            "com.kabukabu.frameinterp.action.CYCLE_MODE" -> WatchService.ACTION_CYCLE
            "com.kabukabu.frameinterp.action.REMEASURE_AUTO" -> WatchService.ACTION_REMEASURE
            "com.kabukabu.frameinterp.action.TOGGLE_SR" -> WatchService.ACTION_TOGGLE_SR
            "com.kabukabu.frameinterp.action.TOGGLE_HZ" -> WatchService.ACTION_TOGGLE_HZ
            "com.kabukabu.frameinterp.action.RESET" -> WatchService.ACTION_RESET
            else -> return
        }
        WatchService.send(context, action)
    }
}
