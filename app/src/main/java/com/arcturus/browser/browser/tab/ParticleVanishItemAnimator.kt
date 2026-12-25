package com.arcturus.browser.browser.tab

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * One dissolving square from the tab-row vanish. Physics ported from the
 * particle_vanish_button prototype: delayed peel from the windward edge, gusting
 * leftward wind, vertical turbulence, drag, shrink and fade.
 */
internal class VanishParticle(
    var x: Float,
    var y: Float,
    val color: Int,
    val baseSize: Float,
    var delayFrames: Float,
    var vx: Float,
    var vy: Float,
    val mass: Float,
    val seed: Float,
    var life: Float = 1f,
    val decay: Float,
    val colorAlpha: Float = 1f,
) {
    val size: Float get() = baseSize * (0.45f + 0.55f * life)

    /** Returns false once the particle is dead. [dragX]/[dragY] are precomputed per frame. */
    fun advance(dt: Float, globalTime: Float, dragX: Float, dragY: Float): Boolean {
        if (delayFrames > 0f) {
            delayFrames -= dt
            return true
        }
        val gust = 0.75f + 0.55f * sin(globalTime * 1.2f + seed * 0.07f)
        val windX = -(0.07f + 0.06f * gust) / mass
        val turbY = sin(x * 0.015f + globalTime * 1.6f + seed) * 0.16f
        vx += windX * dt
        vy += ((-0.02f + turbY) / mass) * dt
        vx *= dragX
        vy *= dragY
        x += vx * dt
        y += vy * dt
        life -= decay * dt
        return life > 0f
    }
}

/**
 * Vanish-on-remove for the tab lists: the row turns into a grid of tiny squares that
 * peel away on a leftward wind while the row keeps its layout slot, so the list never
 * jumps mid-dissolve. Reduced motion skips straight to removal.
 */
class ParticleVanishItemAnimator(
    private val recyclerView: RecyclerView,
    private val accentColor: () -> Int,
    private val textColor: () -> Int,
    private val reducedMotion: () -> Boolean,
) : SimpleItemAnimator() {

    private val decoration = ParticleVanishDecoration(recyclerView)
    private val running = LinkedHashMap<RecyclerView.ViewHolder, ValueAnimator>()
    private val runningMoves = LinkedHashMap<RecyclerView.ViewHolder, ValueAnimator>()
    private val pendingMoves = LinkedHashMap<RecyclerView.ViewHolder, ValueAnimator>()

    init {
        supportsChangeAnimations = false
        recyclerView.addItemDecoration(decoration)
    }

    override fun animateRemove(holder: RecyclerView.ViewHolder): Boolean {
        val item = holder.itemView
        if (running.containsKey(holder)) return false
        if (reducedMotion() || item.width == 0 || item.height == 0) {
            dispatchRemoveFinished(holder)
            return false
        }
        // Several tabs vanishing together use 2dp particles: fewer squares, less per-frame work.
        val particleSizeDp = if (running.isEmpty()) 1f else 2f
        val vanishMs = decoration.spawn(item, particleSizeDp).coerceIn(300L, MAX_VANISH_MS)
        if (vanishMs <= 0L) {
            dispatchRemoveFinished(holder)
            return false
        }
        // The particle layer takes over immediately, exactly like the prototype.
        item.alpha = 0f
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = vanishMs
            addUpdateListener { recyclerView.postInvalidateOnAnimation() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = finishRemove(holder)
            })
            start()
        }
        running[holder] = animator
        return true
    }

    private fun finishRemove(holder: RecyclerView.ViewHolder) {
        if (!running.containsKey(holder)) return
        if (decoration.hasParticles(holder.itemView)) {
            // Frames can run slower than the 60fps estimate; release the fill only once
            // the last particle is actually gone.
            recyclerView.postInvalidateOnAnimation()
            recyclerView.postDelayed({ finishRemove(holder) }, 32L)
            return
        }
        running.remove(holder)
        decoration.clear(holder.itemView)
        holder.itemView.alpha = 1f
        dispatchRemoveFinished(holder)
        if (running.isEmpty()) {
            // Fill-the-gap moves only begin once every vanish has completed.
            flushPendingMoves()
        }
    }

    private fun flushPendingMoves() {
        val moves = LinkedHashMap(pendingMoves)
        pendingMoves.clear()
        moves.forEach { (holder, animator) ->
            runningMoves[holder] = animator
            animator.start()
        }
    }

    override fun animateAdd(holder: RecyclerView.ViewHolder): Boolean {
        dispatchAddFinished(holder)
        return false
    }

    override fun animateMove(
        holder: RecyclerView.ViewHolder,
        fromX: Int,
        fromY: Int,
        toX: Int,
        toY: Int,
    ): Boolean {
        if (reducedMotion()) {
            dispatchMoveFinished(holder)
            return false
        }
        val view = holder.itemView
        // A row can be asked to move again while an earlier move is queued; keeping both
        // loses the old offset and overlaps the row above, so drop the stale one first.
        (pendingMoves.remove(holder) ?: runningMoves.remove(holder))?.let { stale ->
            stale.removeAllListeners()
            stale.cancel()
        }
        view.translationX = 0f
        view.translationY = 0f
        val startX = fromX - toX
        val startY = fromY - toY
        view.translationX = startX.toFloat()
        view.translationY = startY.toFloat()
        val animator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = MOVE_DURATION_MS
            addUpdateListener { animation ->
                val fraction = animation.animatedValue as Float
                view.translationX = startX * fraction
                view.translationY = startY * fraction
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.translationX = 0f
                    view.translationY = 0f
                    runningMoves.remove(holder)
                    dispatchMoveFinished(holder)
                }
            })
        }
        pendingMoves[holder] = animator
        if (running.isEmpty()) {
            // RecyclerView may dispatch this move before the matching remove in the same
            // batch; wait one frame so a vanish that starts now can hold the fill back.
            recyclerView.post {
                if (running.isEmpty()) flushPendingMoves()
            }
        }
        return true
    }

    override fun animateChange(
        oldHolder: RecyclerView.ViewHolder,
        newHolder: RecyclerView.ViewHolder,
        fromLeft: Int,
        fromTop: Int,
        toLeft: Int,
        toTop: Int,
    ): Boolean {
        if (oldHolder !== newHolder) dispatchChangeFinished(newHolder, true)
        dispatchChangeFinished(oldHolder, false)
        return false
    }

    override fun runPendingAnimations() = Unit

    override fun endAnimation(holder: RecyclerView.ViewHolder) {
        running.remove(holder)?.let { animator ->
            animator.removeAllListeners()
            animator.cancel()
            decoration.clear(holder.itemView)
            holder.itemView.alpha = 1f
            dispatchRemoveFinished(holder)
        }
        pendingMoves.remove(holder)?.let { animator ->
            animator.removeAllListeners()
            holder.itemView.translationX = 0f
            holder.itemView.translationY = 0f
            dispatchMoveFinished(holder)
        }
        runningMoves.remove(holder)?.let { animator ->
            animator.removeAllListeners()
            animator.cancel()
            holder.itemView.translationX = 0f
            holder.itemView.translationY = 0f
            dispatchMoveFinished(holder)
        }
    }

    override fun endAnimations() {
        (running.keys + runningMoves.keys + pendingMoves.keys).toList().distinct().forEach(::endAnimation)
    }

    override fun isRunning(): Boolean =
        running.isNotEmpty() || runningMoves.isNotEmpty() || pendingMoves.isNotEmpty()

    private companion object {
        const val MAX_VANISH_MS = 2500L
        const val MOVE_DURATION_MS = 220L
    }
}

private class ParticleVanishDecoration(private val recyclerView: RecyclerView) :
    RecyclerView.ItemDecoration() {

    private class Burst(val view: View, val particles: MutableList<VanishParticle>)

    private val bursts = LinkedHashMap<View, Burst>()
    private val paint = Paint()
    private val bounds = Rect()
    private var lastFrameMs = 0L
    private var globalTime = 0f

    /** Spawns the dissolve and returns how long its longest-lived particle needs, in ms. */
    fun spawn(view: View, particleSizeDp: Float): Long {
        if (view.width <= 0 || view.height <= 0) return 0L
        bounds.set(view.left, view.top, view.right, view.bottom)
        // Sample the row's own pixels so the particles literally come out of the tab
        // (its card color, text and icon), clipped to the card's rounded corners.
        val snapshot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val snapshotCanvas = Canvas(snapshot)
        val radius = minOf(
            view.resources.getDimension(com.arcturus.browser.R.dimen.browser_row_corner_radius),
            view.height / 2f,
        )
        snapshotCanvas.clipPath(
            android.graphics.Path().apply {
                addRoundRect(
                    0f, 0f, view.width.toFloat(), view.height.toFloat(),
                    radius, radius, android.graphics.Path.Direction.CW,
                )
            }
        )
        view.draw(snapshotCanvas)
        val density = view.resources.displayMetrics.density
        var step = STEP_DP * density
        // Finer grid = smaller, denser particles; keep the per-row cost bounded.
        val estimated = (bounds.width() / step) * (bounds.height() / step)
        if (estimated > MAX_PARTICLES) {
            step *= kotlin.math.sqrt(estimated / MAX_PARTICLES)
        }
        val random = Random(System.nanoTime())
        val particles = ArrayList<VanishParticle>()
        var py = 0f
        while (py < bounds.height()) {
            var px = 0f
            while (px < bounds.width()) {
                val u = px / bounds.width()
                val v = py / bounds.height()
                val sampled = snapshot.getPixel(
                    px.toInt().coerceIn(0, snapshot.width - 1),
                    py.toInt().coerceIn(0, snapshot.height - 1),
                )
                // Transparent source stays transparent: no particle for empty pixels.
                val sourceAlpha = android.graphics.Color.alpha(sampled)
                if (sourceAlpha == 0) {
                    px += step
                    continue
                }
                particles += VanishParticle(
                    x = bounds.left + px,
                    y = bounds.top + py,
                    color = sampled,
                    baseSize = density * particleSizeDp * (0.9f + random.nextFloat() * 0.3f),
                    delayFrames = (u * 0.75f + random.nextFloat() * 0.25f) * 60f,
                    vx = (random.nextFloat() - 0.5f) * 0.9f,
                    vy = (random.nextFloat() - 0.5f) * 1.4f,
                    mass = 0.65f + random.nextFloat() * 0.85f,
                    seed = random.nextFloat() * 100f,
                    decay = 0.020f + random.nextFloat() * 0.012f,
                    colorAlpha = sourceAlpha / 255f,
                )
                px += step
            }
            py += step
        }
        snapshot.recycle()
        bursts[view] = Burst(view, particles)
        lastFrameMs = SystemClock.uptimeMillis()
        // Delayed particles can outlive any fixed duration; the animator must last as
        // long as the slowest one so the fill-the-gap move waits for a fully clear row.
        val frameMs = 16.67f
        val longest = particles.maxOfOrNull { (it.delayFrames + 1f / it.decay) * frameMs } ?: 0f
        return (longest * 1.2f).toLong() + 50L
    }

    fun hasParticles(view: View): Boolean = bursts[view]?.particles?.isNotEmpty() == true

    fun clear(view: View) {
        bursts.remove(view)
    }

    override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        if (bursts.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val rawDt = if (lastFrameMs == 0L) 16L else (now - lastFrameMs).coerceIn(0L, 50L)
        lastFrameMs = now
        val dt = rawDt / 16.67f
        globalTime += rawDt / 1000f
        val dragX = 0.972f.pow(dt)
        val dragY = 0.968f.pow(dt)

        val burstIterator = bursts.values.iterator()
        while (burstIterator.hasNext()) {
            val burst = burstIterator.next()
            if (!burst.view.isAttachedToWindow) {
                burstIterator.remove()
                continue
            }
            val particleIterator = burst.particles.iterator()
            while (particleIterator.hasNext()) {
                val particle = particleIterator.next()
                if (!particle.advance(dt, globalTime, dragX, dragY)) {
                    particleIterator.remove()
                    continue
                }
                paint.color = particle.color
                paint.alpha = (particle.life * particle.colorAlpha * 255).toInt().coerceIn(0, 255)
                val half = particle.size / 2f
                c.drawRect(particle.x - half, particle.y - half, particle.x + half, particle.y + half, paint)
            }
            if (burst.particles.isEmpty()) burstIterator.remove()
        }
    }

    private companion object {
        // 1dp squares on a ~1.6dp grid: 3x the previous particle count.
        const val STEP_DP = 1.6f
        const val MAX_PARTICLES = 9600f
    }
}
