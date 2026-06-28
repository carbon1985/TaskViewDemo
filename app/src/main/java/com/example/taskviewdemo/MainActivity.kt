package com.example.taskviewdemo

import android.os.Bundle
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : AppCompatActivity() {
    private lateinit var remoteCarTaskView: RemoteCarTaskView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        val statusText = findViewById<TextView>(R.id.statusText)
        remoteCarTaskView = findViewById(R.id.remoteCarTaskView)
        remoteCarTaskView.listener = object : RemoteCarTaskView.Listener {
            override fun onStatusChanged(message: String) {
                statusText.text = message
            }
        }

        findViewById<SeekBar>(R.id.heightSeekBar).setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    remoteCarTaskView.updateHeight(dp = 200 + progress)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) = Unit

                override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
            }
        )
        findViewById<Button>(R.id.relaunchButton).setOnClickListener {
            remoteCarTaskView.launchEmbeddedActivity()
        }
    }

    override fun onDestroy() {
        remoteCarTaskView.release()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        remoteCarTaskView.onHostAppeared()
    }

    override fun onStop() {
        remoteCarTaskView.onHostDisappeared()
        super.onStop()
    }
}
