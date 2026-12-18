package com.indosub.rebahin

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class RebahinPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(Rebahin(context.applicationContext))
        openSettings = { ctx ->
            showSettingsDialog(ctx)
        }
    }

    private fun showSettingsDialog(context: Context) {
        val prefs = context.getSharedPreferences(Rebahin.PREFS_NAME, Context.MODE_PRIVATE)
        val dp = context.resources.displayMetrics.density
        val pad = (16 * dp).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val tv = TextView(context).apply {
            text = "Custom Mirror URL (Opsional)"
            setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
        }
        val urlInput = EditText(context).apply {
            hint = Rebahin.DEFAULT_MAIN_URL
            setText(prefs.getString(Rebahin.KEY_CUSTOM_URL, "") ?: "")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        container.addView(tv)
        container.addView(urlInput)

        AlertDialog.Builder(context)
            .setTitle("Pengaturan Rebahin")
            .setView(container)
            .setPositiveButton("Simpan") { _, _ ->
                prefs.edit()
                    .putString(Rebahin.KEY_CUSTOM_URL, urlInput.text.toString().trim().trimEnd('/'))
                    .apply()
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
