package com.kimberlyway.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Проверка алгоритмов на искусственных сигналах. */
class EngineTest {
    private fun ex(id: Int) = EXERCISES.first { it.id == id }

    private class Feed(val engine: Engine) {
        var t = 0L
        fun run(ms: Long, sample: (Double) -> Triple<Double, Double, Double>) {
            val from = t
            while (t < from + ms) {
                val (x, y, z) = sample((t - from) / 1000.0)
                engine.onAccel(t, x, y, z)
                t += 10
            }
        }
        fun still(ms: Long) = run(ms) { Triple(0.0, 9.81, 0.0) }
        fun tilted(ms: Long, deg: Double) = run(ms) {
            val a = Math.toRadians(deg)
            Triple(0.0, 9.81 * cos(a), 9.81 * sin(a))
        }
    }

    @Test
    fun allVariantsPresent() {
        assertEquals((1..22).toList(), EXERCISES.map { it.id })
    }

    @Test
    fun countsSquats() {
        val f = Feed(Engine(ex(1)))
        f.still(2000)
        // 10 приседаний по 2 с: сначала движение вниз
        f.run(20_000) { s -> Triple(0.0, 9.81 - 2.0 * sin(2 * PI * s / 2), 0.0) }
        f.still(1000)
        assertEquals(10, f.engine.count)
    }

    @Test
    fun squatDepthWithoutPauses() {
        val f = Feed(Engine(ex(1)))
        f.still(2000)
        // 8 приседаний подряд глубиной 0.4 м по 2 с: x = -h/2 (1 - cos 2πt/T)
        f.run(16_000) { s -> Triple(0.0, 9.81 - 0.2 * PI * PI * cos(PI * s), 0.0) }
        f.still(1000)
        assertEquals(8, f.engine.count)
        assertEquals(40.0, f.engine.metrics()["Глубина, см"]!!, 6.0)
    }

    @Test
    fun squatDepthWithPauses() {
        val f = Feed(Engine(ex(1)))
        f.still(2000)
        // вниз 0.4 м за 1 с, пауза, вверх за 1 с, пауза
        val a = 2 * PI * 0.4
        repeat(5) {
            f.run(1000) { s -> Triple(0.0, 9.81 - a * sin(2 * PI * s), 0.0) }
            f.still(700)
            f.run(1000) { s -> Triple(0.0, 9.81 + a * sin(2 * PI * s), 0.0) }
            f.still(700)
        }
        assertEquals(40.0, f.engine.metrics()["Глубина, см"]!!, 6.0)
    }

    @Test
    fun ignoresNoise() {
        val f = Feed(Engine(ex(1)))
        f.still(2000)
        f.run(10_000) { s -> Triple(0.0, 9.81 + 0.3 * sin(2 * PI * s * 7), 0.0) }
        assertEquals(0, f.engine.count)
    }

    @Test
    fun jumpHeightFromFlightTime() {
        val f = Feed(Engine(ex(3)))
        f.still(2000)
        repeat(3) {
            f.run(400) { Triple(0.0, 0.5, 0.0) }
            f.still(1000)
        }
        assertEquals(3, f.engine.count)
        assertEquals(19.6, f.engine.metrics()["Макс. высота, см"]!!, 2.0)
    }

    @Test
    fun plankTime() {
        val f = Feed(Engine(ex(4)))
        f.still(2000)
        f.tilted(30_000, 90.0)
        f.still(3000)
        assertEquals(30.0, f.engine.metrics()["В позе, с"]!!, 1.0)
    }

    @Test
    fun countsSitUps() {
        val f = Feed(Engine(ex(7)))
        f.still(2000)
        repeat(5) {
            f.tilted(1500, 80.0)
            f.still(1500)
        }
        assertEquals(5, f.engine.count)
    }

    @Test
    fun reachHeight() {
        val f = Feed(Engine(ex(16)))
        f.still(2000)
        // подъём на 0.8 м за 1 с: a = 2πh/T² · sin(2πt/T)
        f.run(1000) { s -> Triple(0.0, 9.81 + 2 * PI * 0.8 * sin(2 * PI * s), 0.0) }
        f.still(1000)
        assertEquals(80.0, f.engine.metrics()["Высота, см"]!!, 8.0)
    }

    @Test
    fun minuteLimit() {
        val f = Feed(Engine(ex(20)))
        f.still(65_000)
        assertTrue(f.engine.finished)
        assertEquals(60.0, f.engine.durationSec, 0.001)
    }

    @Test
    fun runFinishesByGps() {
        val engine = Engine(ex(19))
        val f = Feed(engine)
        f.still(2000)
        engine.onLocation(f.t, 55.0, 37.0, 5.0)
        // 5 м/с на север, точка GPS раз в секунду
        for (second in 1..8) {
            f.run(1000) { s -> Triple(0.0, 9.81 + 6 * sin(2 * PI * s * 3), 0.0) }
            engine.onLocation(f.t, 55.0 + second * 5.0 / 111_195, 37.0, 5.0)
        }
        assertTrue(engine.finished)
        assertEquals(6.0, engine.durationSec, 0.5)
    }
}
