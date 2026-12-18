package com.indosub.idlix

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class IDLIXPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(Idlix(context.applicationContext))
        openSettings = { ctx ->
            showSettingsDialog(ctx)
        }
    }

    private fun showSettingsDialog(context: Context) {
        val prefs = context.getSharedPreferences(Idlix.PREFS_NAME, Context.MODE_PRIVATE)
        val dp = context.resources.displayMetrics.density
        val pad = (16 * dp).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }

        fun addField(label: String, hint: String, initial: String, isPassword: Boolean = false): EditText {
            val tv = TextView(context).apply {
                text = label
                setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
            }
            val et = EditText(context).apply {
                this.hint = hint
                setText(initial)
                if (isPassword) {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                } else {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                }
            }
            container.addView(tv)
            container.addView(et)
            return et
        }

        val urlInput = addField(
            "Custom Mirror URL (Opsional)",
            Idlix.DEFAULT_MAIN_URL,
            prefs.getString(Idlix.KEY_CUSTOM_URL, "") ?: ""
        )
        val userInput = addField(
            "Username / Email (Opsional)",
            "Username akun",
            prefs.getString(Idlix.KEY_USERNAME, "") ?: ""
        )
        val passInput = addField(
            "Password (Opsional)",
            "Password akun",
            prefs.getString(Idlix.KEY_PASSWORD, "") ?: "",
            isPassword = true
        )

        AlertDialog.Builder(context)
            .setTitle("Pengaturan IDLIX")
            .setView(container)
            .setPositiveButton("Simpan") { _, _ ->
                prefs.edit()
                    .putString(Idlix.KEY_CUSTOM_URL, urlInput.text.toString().trim().trimEnd('/'))
                    .putString(Idlix.KEY_USERNAME, userInput.text.toString().trim())
                    .putString(Idlix.KEY_PASSWORD, passInput.text.toString())
                    .apply()
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
