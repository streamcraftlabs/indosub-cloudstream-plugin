package com.indosub.common

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.lagradost.cloudstream3.CommonActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

object DonationDialog {
    private const val PREFS_NAME = "craftlab_donate_prefs"
    private const val KEY_NEXT_SHOW_AT = "next_show_at"
    private const val REPO_SLUG = "streamcraftlabs/indosub-cloudstream-plugin"
    private const val QRIS_FILE = "qris-craftlab.png"
    private const val QRIS_SAVE_NAME = "QRIS-CRAFTLAB-DIGITAL.png"
    private const val CACHE_DIR_NAME = "craftlab_donate_cache"

    private const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L
    private const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1000L
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 5000

    private data class CryptoNetwork(
        val label: String,
        val fileName: String,
        val address: String
    )

    private val networks = listOf(
        CryptoNetwork(
            label = "X Layer",
            fileName = "usdt-xlayer-qr.png",
            address = "XKO4F561Df3F9b5AB98d46922e2e47AFe90a664ABd5"
        ),
        CryptoNetwork(
            label = "ERC-20 / Arb",
            fileName = "usdt-erc20-qr.png",
            address = "0x4f561df3f9b5ab98d46922e2e47afe90a664abd5"
        ),
        CryptoNetwork(
            label = "Solana",
            fileName = "usdt-solana-qr.png",
            address = "6zXi9TSJGii6wpZTpbJUnm7SEHeTq6arS5MJ2LDkxxJP"
        )
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isDialogInFlight = AtomicBoolean(false)

    fun maybeShow(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val nextShowAt = prefs.getLong(KEY_NEXT_SHOW_AT, 0L)

        // Opsi A: Pemakaian pertama (install baru maupun user lama setelah update) menunggu 7 hari penuh.
        if (nextShowAt <= 0L) {
            prefs.edit().putLong(KEY_NEXT_SHOW_AT, now + SEVEN_DAYS_MS).commit()
            return
        }
        if (now < nextShowAt) return
        if (!isDialogInFlight.compareAndSet(false, true)) return

        scope.launch {
            var dialogShown = false
            try {
                val hasLiveActivity = withContext(Dispatchers.Main) {
                    val act = CommonActivity.activity
                    act != null && !act.isFinishing && !act.isDestroyed
                }
                if (!hasLiveActivity) return@launch

                val qrisBytes = loadAssetBytes(appCtx, QRIS_FILE) ?: return@launch
                val qrisBitmap = decodeBitmap(qrisBytes) ?: return@launch

                withContext(Dispatchers.Main) {
                    val act = CommonActivity.activity
                    if (act == null || act.isFinishing || act.isDestroyed) return@withContext

                    val freshNow = System.currentTimeMillis()
                    if (prefs.getLong(KEY_NEXT_SHOW_AT, 0L) > freshNow) return@withContext

                    // Jadwalkan 7 hari berikutnya sebelum tampil agar tidak muncul dobel.
                    prefs.edit().putLong(KEY_NEXT_SHOW_AT, freshNow + SEVEN_DAYS_MS).commit()

                    showDialog(act, appCtx, qrisBytes, qrisBitmap) {
                        isDialogInFlight.set(false)
                    }
                    dialogShown = true
                }
            } catch (_: Throwable) {
                // Jangan sampai dialog donasi mengganggu stabilitas aplikasi utama.
            } finally {
                if (!dialogShown) {
                    isDialogInFlight.set(false)
                }
            }
        }
    }

    private fun extendCooldownTo30Days(appCtx: Context) {
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_NEXT_SHOW_AT, System.currentTimeMillis() + THIRTY_DAYS_MS).commit()
    }

    private fun showDialog(
        activity: Activity,
        appCtx: Context,
        initialQrisBytes: ByteArray,
        initialQrisBitmap: Bitmap,
        onDismissed: () -> Unit
    ) {
        val dp = activity.resources.displayMetrics.density
        fun px(v: Int): Int = (v * dp).toInt()

        var showingCrypto = false
        var selectedNetworkIndex = 0
        val latestQrisBytes: ByteArray = initialQrisBytes
        val bitmapCache = HashMap<String, Bitmap>()
        bitmapCache[QRIS_FILE] = initialQrisBitmap

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(12), px(18), px(8))
        }

        val subtitle = TextView(activity).apply {
            text = "Plugin ini 100% gratis & tanpa iklan. Jika bermanfaat, bantu dukung perawatan & pembaruan oleh CraftLab Digital melalui QRIS atau Crypto (USDT)."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#D1D5DB"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, px(12))
        }
        root.addView(subtitle)

        // Baris Tab: QRIS [default] | Crypto (USDT)
        val tabsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = px(12)
            }
        }

        val qrisTabBtn = makeFocusableButton(activity, "QRIS", dp, active = true)
        val cryptoTabBtn = makeFocusableButton(activity, "Crypto (USDT)", dp, active = false)
        tabsRow.addView(
            qrisTabBtn,
            LinearLayout.LayoutParams(0, px(40), 1f).apply { rightMargin = px(6) }
        )
        tabsRow.addView(
            cryptoTabBtn,
            LinearLayout.LayoutParams(0, px(40), 1f).apply { leftMargin = px(6) }
        )
        root.addView(tabsRow)

        // ============================================================
        // Panel QRIS (Default)
        // ============================================================
        val qrisPanel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.VISIBLE
        }

        val qrisFrame = FrameLayout(activity).apply {
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = px(10).toFloat()
            }
            setPadding(px(8), px(8), px(8), px(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = px(8)
            }
        }
        val qrisQrView = ImageView(activity).apply {
            adjustViewBounds = true
            maxHeight = px(270)
            maxWidth = px(250)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(initialQrisBitmap)
        }
        qrisFrame.addView(qrisQrView)
        qrisPanel.addView(qrisFrame)

        val qrisCaption = TextView(activity).apply {
            text = "Merchant: CRAFTLAB DIGITAL • Scan dari GoPay / DANA / OVO / ShopeePay / m-Banking"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.parseColor("#9CA3AF"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, px(10))
        }
        qrisPanel.addView(qrisCaption)

        val saveQrisBtn = makeFocusableButton(activity, "Simpan QRIS ke Galeri", dp, active = true, isPrimary = true)
        qrisPanel.addView(
            saveQrisBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                px(42)
            )
        )
        root.addView(qrisPanel)

        // ============================================================
        // Panel Crypto (USDT)
        // ============================================================
        val cryptoPanel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }

        val netRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = px(10)
            }
        }

        val netButtons = networks.mapIndexed { idx, net ->
            val btn = makeFocusableButton(activity, net.label, dp, active = idx == 0, textSp = 11.5f)
            netRow.addView(
                btn,
                LinearLayout.LayoutParams(0, px(36), 1f).apply {
                    if (idx > 0) leftMargin = px(4)
                    if (idx < networks.lastIndex) rightMargin = px(4)
                }
            )
            btn
        }
        cryptoPanel.addView(netRow)

        val cryptoQrFrame = FrameLayout(activity).apply {
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = px(10).toFloat()
            }
            setPadding(px(10), px(10), px(10), px(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = px(8)
            }
        }
        val cryptoQrView = ImageView(activity).apply {
            adjustViewBounds = true
            maxHeight = px(220)
            maxWidth = px(220)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        cryptoQrFrame.addView(cryptoQrView)
        cryptoPanel.addView(cryptoQrFrame)

        val cryptoStatusText = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.parseColor("#9CA3AF"))
            gravity = Gravity.CENTER
            text = "Jaringan: ${networks.first().label} • USDT"
            setPadding(0, 0, 0, px(4))
        }
        cryptoPanel.addView(cryptoStatusText)

        val addressText = TextView(activity).apply {
            text = networks.first().address
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.parseColor("#F3F4F6"))
            gravity = Gravity.CENTER
            setTextIsSelectable(true)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1F2937"))
                cornerRadius = px(6).toFloat()
            }
            setPadding(px(10), px(8), px(10), px(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = px(10)
            }
        }
        cryptoPanel.addView(addressText)

        val copyBtn = makeFocusableButton(activity, "Salin Alamat USDT", dp, active = true, isPrimary = true)
        cryptoPanel.addView(
            copyBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                px(42)
            )
        )
        root.addView(cryptoPanel)

        val scrollView = ScrollView(activity).apply {
            addView(root)
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("Dukung Pengembangan Plugin")
            .setView(scrollView)
            .setPositiveButton("Tutup", null)
            .setCancelable(true)
            .create()

        dialog.setOnDismissListener {
            onDismissed()
        }

        fun updateTabStyles() {
            styleButton(qrisTabBtn, dp, active = !showingCrypto, isPrimary = false)
            styleButton(cryptoTabBtn, dp, active = showingCrypto, isPrimary = false)
            qrisPanel.visibility = if (showingCrypto) View.GONE else View.VISIBLE
            cryptoPanel.visibility = if (showingCrypto) View.VISIBLE else View.GONE
        }

        fun selectNetwork(index: Int) {
            selectedNetworkIndex = index
            val net = networks[index]
            netButtons.forEachIndexed { i, btn ->
                styleButton(btn, dp, active = i == index, isPrimary = false)
            }
            cryptoStatusText.text = "Jaringan: ${net.label} • USDT"
            addressText.text = net.address

            val cachedBmp = bitmapCache[net.fileName]
            if (cachedBmp != null) {
                cryptoQrView.setImageBitmap(cachedBmp)
                return
            }

            cryptoStatusText.text = "Memuat QR ${net.label}..."
            scope.launch {
                val bytes = loadAssetBytes(appCtx, net.fileName)
                val bmp = bytes?.let { decodeBitmap(it) }
                withContext(Dispatchers.Main) {
                    if (!dialog.isShowing) return@withContext
                    if (bmp != null) {
                        bitmapCache[net.fileName] = bmp
                        if (selectedNetworkIndex == index) {
                            cryptoQrView.setImageBitmap(bmp)
                            cryptoStatusText.text = "Jaringan: ${net.label} • USDT"
                        }
                    } else if (selectedNetworkIndex == index) {
                        cryptoStatusText.text = "Gagal memuat QR (alamat di atas tetap bisa disalin)"
                    }
                }
            }
        }

        qrisTabBtn.setOnClickListener {
            showingCrypto = false
            updateTabStyles()
        }

        cryptoTabBtn.setOnClickListener {
            showingCrypto = true
            updateTabStyles()
            selectNetwork(selectedNetworkIndex)
        }

        netButtons.forEachIndexed { idx, btn ->
            btn.setOnClickListener { selectNetwork(idx) }
        }

        saveQrisBtn.setOnClickListener {
            saveQrisBtn.isEnabled = false
            scope.launch {
                val savedMsg = savePngToGallery(appCtx, latestQrisBytes, QRIS_SAVE_NAME)
                withContext(Dispatchers.Main) {
                    saveQrisBtn.isEnabled = true
                    if (savedMsg != null) {
                        extendCooldownTo30Days(appCtx)
                        Toast.makeText(appCtx, savedMsg, Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(appCtx, "Gagal menyimpan QRIS. Periksa izin penyimpanan.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        copyBtn.setOnClickListener {
            val net = networks[selectedNetworkIndex]
            val clipboard = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("USDT ${net.label}", net.address))
                extendCooldownTo30Days(appCtx)
                Toast.makeText(
                    appCtx,
                    "Alamat USDT ${net.label} disalin! Terima kasih atas dukungannya.",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(appCtx, "Clipboard tidak tersedia.", Toast.LENGTH_SHORT).show()
            }
        }

        updateTabStyles()
        dialog.show()
    }

    private fun makeFocusableButton(
        context: Context,
        label: String,
        dp: Float,
        active: Boolean,
        isPrimary: Boolean = false,
        textSp: Float = 12.5f
    ): Button {
        return Button(context).apply {
            text = label
            isAllCaps = false
            isFocusable = true
            isFocusableInTouchMode = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
            setTextColor(Color.WHITE)
            setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
            styleButton(this, dp, active, isPrimary)
        }
    }

    private fun styleButton(btn: Button, dp: Float, active: Boolean, isPrimary: Boolean) {
        val radius = 8f * dp
        val normalColor = when {
            isPrimary -> Color.parseColor("#2563EB")
            active -> Color.parseColor("#1D4ED8")
            else -> Color.parseColor("#374151")
        }
        val pressedColor = when {
            isPrimary || active -> Color.parseColor("#1E40AF")
            else -> Color.parseColor("#4B5563")
        }
        val strokeWidth = (2 * dp).toInt().coerceAtLeast(2)

        val normal = GradientDrawable().apply {
            setColor(normalColor)
            cornerRadius = radius
        }
        val focused = GradientDrawable().apply {
            setColor(normalColor)
            cornerRadius = radius
            setStroke(strokeWidth, Color.parseColor("#93C5FD"))
        }
        val pressed = GradientDrawable().apply {
            setColor(pressedColor)
            cornerRadius = radius
            setStroke(strokeWidth, Color.parseColor("#BFDBFE"))
        }

        btn.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
        btn.setTextColor(if (active || isPrimary) Color.WHITE else Color.parseColor("#E5E7EB"))
    }

    private fun loadAssetBytes(appCtx: Context, fileName: String): ByteArray? {
        val cacheDir = File(appCtx.cacheDir, CACHE_DIR_NAME)
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val cacheFile = File(cacheDir, fileName)
        val isFresh = cacheFile.exists() &&
            cacheFile.length() > 0L &&
            (System.currentTimeMillis() - cacheFile.lastModified()) < SEVEN_DAYS_MS
        if (isFresh) {
            val cached = runCatching { cacheFile.readBytes() }.getOrNull()
            if (cached != null && cached.isNotEmpty()) return cached
        }

        val urls = listOf(
            "https://raw.githubusercontent.com/$REPO_SLUG/main/assets/$fileName",
            "https://cdn.jsdelivr.net/gh/$REPO_SLUG@main/assets/$fileName"
        )
        for (url in urls) {
            val downloaded = downloadBytes(url)
            if (downloaded != null && downloaded.isNotEmpty() && decodeBitmap(downloaded) != null) {
                runCatching { cacheFile.writeBytes(downloaded) }
                return downloaded
            }
        }

        if (cacheFile.exists() && cacheFile.length() > 0L) {
            return runCatching { cacheFile.readBytes() }.getOrNull()
        }
        return null
    }

    private fun downloadBytes(urlStr: String): ByteArray? {
        return runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "CloudStream-CraftLab")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                conn.inputStream.use { it.readBytes() }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun decodeBitmap(bytes: ByteArray): Bitmap? {
        return runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun savePngToGallery(appCtx: Context, pngBytes: ByteArray, fileName: String): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val resolver = appCtx.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CraftLab")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching null
                resolver.openOutputStream(uri)?.use { it.write(pngBytes) } ?: run {
                    resolver.delete(uri, null, null)
                    return@runCatching null
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "QRIS tersimpan di Galeri (Pictures/CraftLab)! Terima kasih atas dukungannya."
            }.getOrNull()
        } else {
            val publicSaved = runCatching {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "CraftLab"
                )
                if (!dir.exists() && !dir.mkdirs()) return@runCatching null
                val outFile = File(dir, fileName)
                outFile.writeBytes(pngBytes)
                MediaScannerConnection.scanFile(
                    appCtx,
                    arrayOf(outFile.absolutePath),
                    arrayOf("image/png"),
                    null
                )
                "QRIS tersimpan di Galeri (Pictures/CraftLab)! Terima kasih atas dukungannya."
            }.getOrNull()
            if (publicSaved != null) return publicSaved

            runCatching {
                val fallbackDir = File(
                    appCtx.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: appCtx.filesDir,
                    "CraftLab"
                )
                if (!fallbackDir.exists()) fallbackDir.mkdirs()
                val outFile = File(fallbackDir, fileName)
                outFile.writeBytes(pngBytes)
                "QRIS tersimpan di ${outFile.absolutePath}"
            }.getOrNull()
        }
    }
}
