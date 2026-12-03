package com.soumah.kotlinapp

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    private var count = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(48, 48, 48, 48)
        }

        val title = TextView(this).apply {
            text = "🟣 Appli Native Kotlin"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        val counterText = TextView(this).apply {
            text = "Compteur : 0"
            textSize = 18f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 32, 0, 32)
        }

        val btn = Button(this).apply {
            text = "Ajouter +1"
            setOnClickListener {
                count++
                counterText.text = "Compteur : " + count
            }
        }

        layout.addView(title)
        layout.addView(counterText)
        layout.addView(btn)
        setContentView(layout)
    }
}
