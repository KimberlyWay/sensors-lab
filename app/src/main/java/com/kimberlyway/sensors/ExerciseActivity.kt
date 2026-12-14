package com.kimberlyway.sensors

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Экран упражнения: старт/стоп, текущие показатели и история с исправлением. */
class ExerciseActivity : Activity() {
    private lateinit var ex: Exercise
    private lateinit var store: Store
    private lateinit var live: TextView
    private lateinit var button: Button
    private lateinit var history: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var wasRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ex = EXERCISES.first { it.id == intent.getIntExtra("id", 1) }
        store = Store(this)
        title = "Вариант ${ex.id}"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = column()
        val pad = (16 * resources.displayMetrics.density).toInt()
        root.setPadding(pad, pad, pad, pad)
        root.addView(text(ex.title, 22f))
        root.addView(text(ex.hint, 15f))
        root.addView(text("Экран можно выключить кнопкой питания, измерение продолжится.", 13f))

        val sens = Button(this)
        fun sensLabel() {
            sens.text = "Чувствительность: ${SENSITIVITY_NAMES[store.sensitivity(ex.id)]}"
        }
        sensLabel()
        sens.setOnClickListener {
            store.setSensitivity(ex.id, (store.sensitivity(ex.id) + 1) % SENSITIVITY_NAMES.size)
            sensLabel()
        }
        if (ex.mode != Mode.REACH) root.addView(sens)

        live = text("", 28f)
        root.addView(live)

        button = Button(this)
        button.setOnClickListener {
            if (Tracker.exercise == null) start() else live.append("\nДля остановки удерживайте кнопку")
        }
        // долгое нажатие, чтобы не остановить случайно в кармане
        button.setOnLongClickListener {
            if (Tracker.exercise == null) return@setOnLongClickListener false
            startService(Intent(this, TrackingService::class.java).setAction(TrackingService.ACTION_STOP))
            true
        }
        root.addView(button)

        root.addView(text("История (нажмите, чтобы исправить)", 18f))
        history = column()
        root.addView(history)

        val scroll = ScrollView(this)
        scroll.fitsSystemWindows = true
        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        showHistory()
        handler.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresh)
    }

    private val refresh = object : Runnable {
        override fun run() {
            val current = Tracker.exercise
            val engine = Tracker.engine
            button.text = if (current == null) "Старт" else "Стоп (удерживать)"
            live.text = when {
                current == null -> ""
                current.id != ex.id -> "Идёт вариант ${current.id}"
                Tracker.countdown > 0 -> "Приготовьтесь: ${Tracker.countdown}"
                engine == null || !engine.calibrated -> "Замрите..."
                else -> format(engine.metrics()) + "\nПрошло: ${engine.durationSec.toInt()} с"
            }
            if (wasRunning && current == null) showHistory()
            wasRunning = current != null
            handler.postDelayed(this, 250)
        }
    }

    private fun start() {
        val wanted = ArrayList<String>()
        if (ex.mode == Mode.RUN) {
            wanted.add(Manifest.permission.ACCESS_FINE_LOCATION)
            wanted.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1) else launch()
    }

    // без разрешений тоже работает: бег тогда считается по шагам
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        launch()
    }

    private fun launch() {
        startForegroundService(Intent(this, TrackingService::class.java).putExtra("id", ex.id))
    }

    private fun showHistory() {
        history.removeAllViews()
        val records = store.all().filter { it.exercise == ex.id }.sortedByDescending { it.time }
        if (records.isEmpty()) history.addView(text("Пока пусто", 15f))
        val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        for ((index, r) in records.withIndex()) {
            val mark = if (r.edited) " (исправлено)" else ""
            var row = date.format(Date(r.time)) + mark + "\n" + format(r.values)
            // вариант 14: прогресс относительно прошлого раза
            val angle = r.values["Макс. угол, °"]
            val previous = records.getOrNull(index + 1)?.values?.get("Макс. угол, °")
            if (ex.id == 14 && angle != null && previous != null) {
                val diff = angle - previous
                row += "\nПрогресс: " + (if (diff > 0) "+" else "") + number(diff) + "° к прошлому разу"
            }
            val item = text(row, 16f)
            item.setOnClickListener { edit(r) }
            history.addView(item)
        }
    }

    private fun edit(r: Record) {
        val box = column()
        val inputs = r.values.map { (name, value) ->
            box.addView(text(name, 14f))
            val input = EditText(this)
            input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            input.setText(number(value))
            box.addView(input)
            name to input
        }
        AlertDialog.Builder(this)
            .setTitle("Исправить результат")
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                for ((name, input) in inputs) {
                    val value = input.text.toString().replace(',', '.').toDoubleOrNull() ?: continue
                    if (number(value) != number(r.values.getValue(name))) {
                        r.values[name] = value
                        r.edited = true
                    }
                }
                store.update(r)
                showHistory()
            }
            .setNeutralButton("Удалить") { _, _ ->
                store.delete(r.time)
                showHistory()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun number(v: Double) =
        if (v == Math.rint(v)) v.toLong().toString() else String.format(Locale.US, "%.1f", v)

    private fun format(values: Map<String, Double>) =
        values.entries.joinToString("\n") { "${it.key}: ${number(it.value)}" }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun text(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
        setPadding(0, 12, 0, 12)
    }
}
