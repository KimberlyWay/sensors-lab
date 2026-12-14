package com.kimberlyway.sensors

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Record(
    val time: Long,
    val exercise: Int,
    val values: LinkedHashMap<String, Double>,
    var edited: Boolean = false
)

/** История и настройки между запусками (SharedPreferences + JSON). */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("data", Context.MODE_PRIVATE)

    fun all(): MutableList<Record> {
        val arr = JSONArray(prefs.getString("records", "[]"))
        return MutableList(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val values = LinkedHashMap<String, Double>()
            val names = o.getJSONArray("names")
            val nums = o.getJSONArray("values")
            for (j in 0 until names.length()) values[names.getString(j)] = nums.getDouble(j)
            Record(o.getLong("time"), o.getInt("exercise"), values, o.optBoolean("edited"))
        }
    }

    private fun write(list: List<Record>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(
                JSONObject()
                    .put("time", r.time)
                    .put("exercise", r.exercise)
                    .put("edited", r.edited)
                    .put("names", JSONArray(r.values.keys.toList()))
                    .put("values", JSONArray(r.values.values.toList()))
            )
        }
        prefs.edit().putString("records", arr.toString()).apply()
    }

    fun add(r: Record) = write(all().apply { add(r) })

    fun update(r: Record) = write(all().map { if (it.time == r.time) r else it })

    fun delete(time: Long) = write(all().filter { it.time != time })

    fun sensitivity(exercise: Int): Int = prefs.getInt("sens$exercise", 1)

    fun setSensitivity(exercise: Int, level: Int) =
        prefs.edit().putInt("sens$exercise", level).apply()
}

val SENSITIVITY_NAMES = listOf("низкая", "обычная", "высокая")
val SENSITIVITY_VALUES = listOf(0.7, 1.0, 1.4)
