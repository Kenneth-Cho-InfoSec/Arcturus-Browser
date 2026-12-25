package com.arcturus.browser.utils

import com.arcturus.browser.preference.UserPreferences
import android.content.Context
import android.provider.Settings

/**
 * Mirrors Agora's motion policy for View animations: reduced motion (the app's Reduce
 * motion toggle, or the system animator scale being off) swaps spatial transitions for
 * plain fades. Opacity/color feedback stays; slide/scale travel is what gets dropped.
 */
object MotionPolicy {

    fun isReduceMotion(context: Context, userPreferences: UserPreferences?): Boolean {
        if (userPreferences?.reducedMotionEnabled == true) return true
        return systemAnimationsDisabled(context)
    }

    fun isReduceMotion(context: Context): Boolean = systemAnimationsDisabled(context)

    private fun systemAnimationsDisabled(context: Context): Boolean = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    } catch (_: Settings.SettingNotFoundException) {
        false
    }
}
