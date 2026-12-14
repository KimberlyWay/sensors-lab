package com.kimberlyway.sensors

/** Способ обработки сигнала акселерометра. */
enum class Mode {
    BOUNCE,   // повторения по колебаниям вертикального ускорения
    TILT,     // повторения по изменению наклона телефона
    JUMP,     // прыжки: высота по времени полёта
    POSE,     // время в позе, отличной от исходной
    BRIDGE,   // качество мостика: угол, время, устойчивость
    REACH,    // высота вытяжения: двойное интегрирование
    RUN       // время пробегания 30 м
}

data class Exercise(
    val id: Int,
    val title: String,
    val hint: String,
    val mode: Mode,
    val threshold: Double = 1.0,    // м/с² для BOUNCE, градусы для TILT/POSE/BRIDGE
    val minGapMs: Long = 800,       // минимальное время между повторениями
    val limitSec: Int = 0,          // ограничение по времени (0 - нет)
    val withDepth: Boolean = false, // считать глубину движения
    val withTempo: Boolean = false, // считать темп в минуту
    val withQuality: Boolean = false
)

private const val POCKET = "Нажмите «Старт», уберите телефон в карман брюк и замрите до сигнала."
private const val HOODIE = "Нажмите «Старт», уберите телефон в карман толстовки и замрите до сигнала."
private const val HAND = "Нажмите «Старт», возьмите телефон в руку и замрите до сигнала."

val EXERCISES = listOf(
    Exercise(1, "Приседания: количество и глубина", "$HAND Приседая, поднимайте руку вверх.", Mode.BOUNCE, 1.0, 1200, withDepth = true),
    Exercise(2, "Отжимания", POCKET, Mode.BOUNCE, 0.8, 1000),
    Exercise(3, "Прыжки на месте: количество и высота", POCKET, Mode.JUMP, minGapMs = 500),
    Exercise(4, "Планка: длительность", "$POCKET Сначала стойте, потом примите планку, в конце встаньте.", Mode.POSE, 55.0),
    Exercise(5, "Бег на месте: шаги и скорость", POCKET, Mode.BOUNCE, 3.0, 250, withTempo = true),
    Exercise(6, "Подтягивания", POCKET, Mode.BOUNCE, 1.0, 1500),
    Exercise(7, "Подъём туловища из положения лёжа", "$HOODIE Во время отсчёта лягте на спину.", Mode.TILT, 45.0, 1200),
    Exercise(8, "Отжимания от стены", HOODIE, Mode.BOUNCE, 0.5, 1200),
    Exercise(9, "Выпады вперёд", "$POCKET Начинайте стоя.", Mode.BOUNCE, 1.5, 1800),
    Exercise(10, "Выпады в сторону", "$POCKET Начинайте стоя.", Mode.BOUNCE, 1.5, 1800),
    Exercise(11, "Выпады назад", "$POCKET Начинайте стоя.", Mode.BOUNCE, 1.5, 1800),
    Exercise(12, "Виньяса: количество и качество", POCKET, Mode.TILT, 50.0, 3000, withQuality = true),
    Exercise(13, "Прыжки через скакалку", POCKET, Mode.BOUNCE, 5.0, 280, withTempo = true),
    Exercise(14, "Наклон вперёд: глубина и прогресс", "$HAND Держите телефон у груди и наклоняйтесь вместе с ним.", Mode.TILT, 30.0, 1200),
    Exercise(15, "Мостик: качество выполнения", "Нажмите «Старт», лягте, положите телефон на живот и замрите до сигнала.", Mode.BRIDGE, 8.0),
    Exercise(16, "Вытяжение: высота", "$HAND После сигнала одним движением поднимите телефон как можно выше над головой и замрите.", Mode.REACH),
    Exercise(17, "Взмахи рук в противоположные стороны", "$HAND Начинайте с опущенной рукой.", Mode.TILT, 110.0, 500, withQuality = true),
    Exercise(18, "Время в сидячем положении", "$POCKET Начинайте стоя.", Mode.POSE, 55.0),
    Exercise(19, "Бег на 30 метров: время", "$POCKET Лучше на улице (GPS). Отсчёт времени начнётся с первого движения после сигнала.", Mode.RUN, 3.0, 220),
    Exercise(20, "Отжимания за 60 секунд", POCKET, Mode.BOUNCE, 0.8, 700, limitSec = 60),
    Exercise(21, "Приседания за 60 секунд", POCKET, Mode.BOUNCE, 1.0, 900, limitSec = 60),
    Exercise(22, "Подтягивания за 60 секунд", POCKET, Mode.BOUNCE, 1.0, 1200, limitSec = 60)
)
