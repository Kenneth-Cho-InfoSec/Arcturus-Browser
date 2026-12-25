package com.arcturus.browser.browser.tab

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class VanishParticleTest {

    private fun particle(delayFrames: Float = 0f) = VanishParticle(
        x = 100f,
        y = 100f,
        color = 0xFF00FF00.toInt(),
        baseSize = 4f,
        delayFrames = delayFrames,
        vx = 0f,
        vy = 0f,
        mass = 1f,
        seed = 0f,
        decay = 0.01f,
    )

    @Test
    fun `delayed particle neither moves nor decays before its delay elapses`() {
        val p = particle(delayFrames = 5f)

        assertThat(p.advance(dt = 1f, globalTime = 0f, dragX = 0.972f, dragY = 0.968f)).isTrue()

        assertThat(p.x).isEqualTo(100f)
        assertThat(p.y).isEqualTo(100f)
        assertThat(p.life).isEqualTo(1f)
    }

    @Test
    fun `leftward wind pulls the particle left and shrinks it as it fades`() {
        val p = particle()

        repeat(10) { p.advance(dt = 1f, globalTime = it * 0.1f, dragX = 0.972f, dragY = 0.968f) }

        assertThat(p.x).isLessThan(100f)
        assertThat(p.life).isLessThan(1f)
        assertThat(p.size).isLessThan(p.baseSize)
    }

    @Test
    fun `particle dies once its life is spent`() {
        val p = particle()

        var alive = true
        var frames = 0
        while (alive && frames < 1000) {
            alive = p.advance(dt = 1f, globalTime = frames * 0.1f, dragX = 0.972f, dragY = 0.968f)
            frames++
        }

        assertThat(alive).isFalse()
        assertThat(frames).isLessThan(1000)
    }
}
