package com.kimberlyway.sensors

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.ListView

/** Список всех вариантов задания. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val list = ListView(this)
        list.fitsSystemWindows = true
        list.adapter = ArrayAdapter(
            this, android.R.layout.simple_list_item_1,
            EXERCISES.map { "${it.id}. ${it.title}" }
        )
        list.setOnItemClickListener { _, _, position, _ ->
            startActivity(
                Intent(this, ExerciseActivity::class.java).putExtra("id", EXERCISES[position].id)
            )
        }
        setContentView(list)
    }
}
