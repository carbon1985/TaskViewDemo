package com.example.taskviewdemo

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnLayout

class EmbeddedActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.decorView.setBackgroundColor(Color.TRANSPARENT)
        setContentView(R.layout.activity_embedded)

        val sizeText = findViewById<TextView>(R.id.embeddedSize)
        val editText = findViewById<EditText>(R.id.demoEditText)
        val root = findViewById<View>(android.R.id.content)
        root.doOnLayout {
            sizeText.text = getString(
                R.string.embedded_size_format,
                it.width,
                it.height
            )
        }
        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            sizeText.text = getString(R.string.embedded_size_format, v.width, v.height)
        }
        editText.requestFocus()
    }
}
