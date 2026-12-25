package com.arcturus.browser.utils

import com.arcturus.browser.preference.UserPreferences
import android.animation.ObjectAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView

/**
 * Agora-style label crossfade (200ms) for text that swaps in place — tab titles,
 * header labels. Skipped entirely under reduced motion.
 */
object LabelCrossfade {

    fun apply(textView: TextView, newText: CharSequence, userPreferences: UserPreferences?) {
        val context = textView.context
        if (userPreferences?.reducedMotionEnabled == true || MotionPolicy.isReduceMotion(context)) {
            textView.text = newText
            return
        }
        if (textView.text == newText) return
        textView.animate().cancel()
        ObjectAnimator.ofFloat(textView, View.ALPHA, 0f).apply {
            duration = 100
            interpolator = DecelerateInterpolator()
            addUpdateListener { textView.text = newText }
            start()
        }
        ObjectAnimator.ofFloat(textView, View.ALPHA, 1f).apply {
            duration = 100
            startDelay = 100
            interpolator = DecelerateInterpolator()
            start()
        }
    }
}
