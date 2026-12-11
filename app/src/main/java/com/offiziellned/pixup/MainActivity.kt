package com.offiziellned.pixup

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class MainActivity : Activity() {

    private enum class Phase { EMPTY, LOADED, PROCESSING, DONE }

    // palette taken from the PixUp logo
    private val red = Color.parseColor("#B01825")
    private val cream = Color.parseColor("#EED7B8")
    private val light = Color.parseColor("#F5E6D0")
    private val deep = Color.parseColor("#8E1220")
    private val darkest = Color.parseColor("#1E0A10")
    private val emptyBg = Color.parseColor("#9A1420")
    private val viewerBg = Color.parseColor("#12060A")

    private val main = Handler(Looper.getMainLooper())

    private lateinit var body: Typeface
    private lateinit var poppins: Typeface

    private lateinit var root: FrameLayout
    private lateinit var logo: ImageView
    private lateinit var board: FrameLayout
    private lateinit var emptyView: LinearLayout
    private lateinit var boardImage: ImageView
    private lateinit var beforeTag: TextView
    private lateinit var processingFx: ProcessingOverlay
    private lateinit var badge: TextView
    private val modePills = mutableListOf<TextView>()
    private val scalePills = mutableListOf<TextView>()
    private lateinit var mainButton: TextView
    private lateinit var progressBox: LinearLayout
    private lateinit var progressFill: View
    private lateinit var progressText: TextView
    private lateinit var viewer: FrameLayout
    private lateinit var zoomView: ZoomImageView
    private lateinit var viewerTitle: TextView
    private lateinit var viewerBadge: TextView
    private lateinit var zoomText: TextView
    private lateinit var toast: TextView

    private var phase = Phase.EMPTY
    private var mode = "foto"
    private var scaleId = "4"   // "2", "3", "4" or "ultra" (4× UltraSharp)
    private var holding = false

    private var source: Bitmap? = null        // decoded input used for processing
    private var origW = 0
    private var origH = 0
    private var beforePreview: Bitmap? = null
    private var output: Bitmap? = null
    private var afterPreview: Bitmap? = null
    private var outW = 0
    private var outH = 0
    private var boardAnim: ValueAnimator? = null
    private var pendingSave = false

    // ---------- lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        body = loadFont("fonts/SpaceGrotesk.ttf", Typeface.SANS_SERIF)
        poppins = loadFont("fonts/Poppins-Bold.ttf", Typeface.DEFAULT_BOLD)
        buildUi()
        playSplash()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            viewer.visibility == View.VISIBLE -> closeViewer()
            phase == Phase.LOADED || phase == Phase.DONE -> resetToEmpty()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun handleIntent(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            if (uri != null && phase != Phase.PROCESSING) loadImage(uri)
        }
    }

    // ---------- helpers ----------

    private fun dp(v: Float): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).roundToInt()
    private fun dp(v: Int): Int = dp(v.toFloat())

    private fun loadFont(path: String, fallback: Typeface): Typeface =
        try { Typeface.createFromAsset(assets, path) } catch (e: Exception) { fallback }

    private fun weight(base: Typeface, w: Int): Typeface =
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(base, w, false)
        else Typeface.create(base, if (w >= 600) Typeface.BOLD else Typeface.NORMAL)

    private fun text(s: String, sizeSp: Float, w: Int = 400, color: Int = light): TextView =
        TextView(this).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            typeface = weight(body, w)
            setTextColor(color)
            includeFontPadding = false
        }

    private fun rounded(fill: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
        }

    private fun lp(w: Int, h: Int, top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h).apply { topMargin = top }

    // ---------- UI ----------

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(red) }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(40), dp(24), dp(28))
        }
        root.addView(column, FrameLayout.LayoutParams(-1, -1))

        column.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        logo = ImageView(this).apply {
            setImageResource(R.drawable.logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "PixUp"
        }
        column.addView(logo, lp(dp(112), dp(56)))

        // image board
        board = FrameLayout(this)
        column.addView(board, lp(-1, dp(230), dp(20)))

        emptyView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(emptyBg)
                cornerRadius = dp(20).toFloat()
                setStroke(dp(2), cream, dp(8).toFloat(), dp(6).toFloat())
            }
            addView(PickIcon(this@MainActivity, cream), LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(text("Pilih gambar", 18f, 700), lp(-2, -2, dp(14)))
            addView(text("Ketuk untuk buka galeri · JPG, PNG, WEBP", 13f, 400, cream), lp(-2, -2, dp(10)))
            setOnClickListener { pickImage() }
            contentDescription = "Pilih gambar dari galeri"
        }
        board.addView(emptyView, FrameLayout.LayoutParams(-1, -1))

        boardImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(darkest)
            visibility = View.GONE
            contentDescription = "Ketuk untuk layar penuh, tahan untuk lihat gambar asli"
        }
        board.addView(boardImage, FrameLayout.LayoutParams(-1, -1))

        processingFx = ProcessingOverlay(this, cream, darkest).apply { visibility = View.GONE }
        board.addView(processingFx, FrameLayout.LayoutParams(-1, -1))

        beforeTag = text("Sebelum", 12f, 700).apply {
            background = rounded(darkest, 8, cream, 1)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            visibility = View.GONE
        }
        board.addView(beforeTag, FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.TOP or Gravity.START; leftMargin = dp(10); topMargin = dp(10)
        })
        attachBoardTouch()

        badge = text("", 12f, 700).apply {
            background = rounded(darkest, 8, cream, 1)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            visibility = View.GONE
        }
        column.addView(badge, lp(-2, -2, dp(16)))

        // Konteks
        column.addView(text("Konteks", 15f, 500), lp(-1, -2, dp(24)))
        column.addView(pillRow(listOf("foto" to "Foto", "anime" to "Anime", "teks" to "Teks"), modePills) { id ->
            if (phase != Phase.PROCESSING) { mode = id; settingsChanged() }
        }, lp(-1, dp(44), dp(10)))

        // Perbesar
        column.addView(text("Perbesar", 15f, 500), lp(-1, -2, dp(16)))
        column.addView(pillRow(listOf("2" to "2×", "3" to "3×", "4" to "4×", "ultra" to "Ultra"), scalePills) { id ->
            if (phase != Phase.PROCESSING) { scaleId = id; settingsChanged() }
        }, lp(-1, dp(44), dp(10)))

        mainButton = TextView(this).apply {
            text = "PIXUP"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = poppins
            setTextColor(deep)
            background = rounded(cream, 16)
            setOnClickListener { onMainButton() }
        }
        column.addView(mainButton, lp(-1, dp(56), dp(20)))

        progressBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val bar = FrameLayout(this).apply { background = rounded(deep, 8); clipToOutline = true }
        progressFill = View(this).apply { background = rounded(cream, 8) }
        bar.addView(progressFill, FrameLayout.LayoutParams(0, -1))
        progressBox.addView(bar, LinearLayout.LayoutParams(-1, dp(8)))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(text("Memproses…", 13f, 500), LinearLayout.LayoutParams(0, -2, 1f))
        progressText = text("0%", 13f, 500)
        row.addView(progressText, LinearLayout.LayoutParams(-2, -2))
        progressBox.addView(row, lp(-1, -2, dp(8)))
        column.addView(progressBox, lp(-1, -2, dp(12)))

        column.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        column.addView(text("@offiziellNed", 13f, 500, cream).apply { gravity = Gravity.CENTER }, lp(-2, -2, dp(20)))

        buildViewer()

        toast = text("", 14f, 500).apply {
            background = rounded(darkest, 12)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            alpha = 0f
        }
        root.addView(toast, FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; bottomMargin = dp(72)
        })

        setContentView(root)
        refreshPills()
        refreshUi()
    }

    private fun pillRow(items: List<Pair<String, String>>, store: MutableList<TextView>, onPick: (String) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEachIndexed { i, (id, label) ->
            val pill = TextView(this).apply {
                text = label
                tag = id
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = weight(body, 700)
                setOnClickListener { onPick(id) }
            }
            store.add(pill)
            row.addView(pill, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) leftMargin = dp(8) })
        }
        return row
    }

    private fun refreshPills() {
        fun style(p: TextView, on: Boolean) {
            p.background = if (on) rounded(cream, 12, cream, 2) else rounded(Color.TRANSPARENT, 12, cream, 2)
            p.setTextColor(if (on) deep else light)
        }
        val ultra = scaleId == "ultra"
        modePills.forEach { style(it, it.tag == mode); it.alpha = if (ultra) 0.4f else 1f }
        scalePills.forEach { style(it, it.tag == scaleId) }
    }

    private fun buildViewer() {
        viewer = FrameLayout(this).apply {
            setBackgroundColor(viewerBg)
            visibility = View.GONE
            isClickable = true
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(28))
        }
        viewer.addView(col, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        viewerTitle = text("Hasil PixUp", 14f, 700)
        top.addView(viewerTitle, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(squareButton("×", "Tutup") { closeViewer() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(top, LinearLayout.LayoutParams(-1, -2))

        zoomView = ZoomImageView(this).apply {
            onHoldChanged = { h -> setHolding(h) }
            onZoomChanged = { if (::zoomText.isInitialized) zoomText.text = "$zoomPercent%" }
        }
        col.addView(zoomView, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(14); bottomMargin = dp(14) })

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bottom.addView(squareButton("−", "Perkecil") { zoomView.zoomStep(1f / 1.5f) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        zoomText = text("100%", 14f, 700).apply { gravity = Gravity.CENTER }
        bottom.addView(zoomText, LinearLayout.LayoutParams(dp(60), -2))
        bottom.addView(squareButton("+", "Perbesar tampilan") { zoomView.zoomStep(1.5f) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        bottom.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        viewerBadge = text("", 12f, 700).apply {
            background = rounded(darkest, 8, cream, 1)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        bottom.addView(viewerBadge, LinearLayout.LayoutParams(-2, -2))
        col.addView(bottom, LinearLayout.LayoutParams(-1, -2))

        root.addView(viewer, FrameLayout.LayoutParams(-1, -1))
    }

    private fun squareButton(label: String, desc: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = weight(body, 700)
            setTextColor(light)
            background = rounded(Color.TRANSPARENT, 12, cream, 1)
            contentDescription = desc
            setOnClickListener { onClick() }
        }

    // ---------- splash ----------

    private fun playSplash() {
        val splash = FrameLayout(this).apply { setBackgroundColor(red); isClickable = true }
        val big = ImageView(this).apply {
            setImageResource(R.drawable.logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            alpha = 0f; scaleX = 0.9f; scaleY = 0.9f
        }
        splash.addView(big, FrameLayout.LayoutParams(dp(128), dp(64), Gravity.CENTER))
        root.addView(splash, FrameLayout.LayoutParams(-1, -1))
        logo.alpha = 0f
        big.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(650).setInterpolator(DecelerateInterpolator())
            .withEndAction {
                main.postDelayed({
                    splash.animate().alpha(0f).setDuration(380).withEndAction { root.removeView(splash) }.start()
                    logo.animate().alpha(1f).setDuration(700).setStartDelay(150).start()
                }, 550)
            }.start()
    }

    // ---------- state rendering ----------

    private fun refreshUi() {
        val hasImage = phase != Phase.EMPTY
        emptyView.visibility = if (hasImage) View.GONE else View.VISIBLE
        boardImage.visibility = if (hasImage) View.VISIBLE else View.GONE
        badge.visibility = if (hasImage) View.VISIBLE else View.GONE
        progressBox.visibility = if (phase == Phase.PROCESSING) View.VISIBLE else View.GONE
        if (phase == Phase.PROCESSING) processingFx.start() else processingFx.stop()

        val showOld = phase != Phase.DONE || holding
        if (hasImage) {
            boardImage.setImageBitmap(if (showOld) beforePreview else afterPreview)
            badge.text = if (showOld) "$origW × $origH px" else "$outW × $outH px"
        }
        beforeTag.visibility = if (phase == Phase.DONE && holding) View.VISIBLE else View.GONE

        mainButton.text = if (phase == Phase.DONE) "SAVE" else "PIXUP"
        mainButton.alpha = if (phase == Phase.EMPTY || phase == Phase.PROCESSING) 0.5f else 1f

        if (viewer.visibility == View.VISIBLE) {
            zoomView.setBitmapKeepZoom(if (showOld) beforePreview else afterPreview)
            viewerTitle.text = when {
                phase == Phase.DONE && holding -> "Sebelum"
                phase == Phase.DONE -> "Hasil PixUp"
                else -> "Gambar asli"
            }
            viewerBadge.text = badge.text
        }
    }

    private fun setHolding(h: Boolean) {
        if (phase != Phase.DONE) { holding = false; return }
        holding = h
        refreshUi()
    }

    private fun settingsChanged() {
        refreshPills()
        if (phase == Phase.DONE) {
            phase = Phase.LOADED
            holding = false
            refreshUi()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachBoardTouch() {
        var held = false
        val holdRunnable = Runnable { held = true; setHolding(true) }
        boardImage.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { held = false; main.postDelayed(holdRunnable, 280) }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(holdRunnable)
                    if (held) setHolding(false)
                    else if (phase != Phase.PROCESSING) openViewer()
                }
                MotionEvent.ACTION_CANCEL -> { main.removeCallbacks(holdRunnable); if (held) setHolding(false) }
            }
            true
        }
    }

    private fun openViewer() {
        viewer.alpha = 0f
        viewer.visibility = View.VISIBLE
        zoomView.resetZoom()
        refreshUi()
        viewer.animate().alpha(1f).setDuration(180).start()
    }

    private fun closeViewer() {
        holding = false
        viewer.animate().alpha(0f).setDuration(160).withEndAction {
            viewer.visibility = View.GONE
            refreshUi()
        }.start()
    }

    private fun showToast(msg: String) {
        toast.text = msg
        toast.animate().cancel()
        toast.alpha = 0f
        toast.translationY = dp(8).toFloat()
        toast.animate().alpha(1f).translationY(0f).setDuration(200).withEndAction {
            toast.animate().alpha(0f).setStartDelay(1800).setDuration(300).start()
        }.start()
    }

    private fun alert(msg: String) {
        AlertDialog.Builder(this).setMessage(msg).setPositiveButton("OK", null).show()
    }

    // ---------- board size ----------

    private fun boardTarget(w: Int, h: Int): Pair<Int, Int> {
        val dm = resources.displayMetrics
        val colW = dm.widthPixels - dp(48) - 0
        val screenHdp = dm.heightPixels / dm.density
        val maxH = dp((screenHdp - 524f).coerceIn(160f, 420f))
        val ratio = w.toFloat() / h
        var bw = colW
        var bh = (bw / ratio).roundToInt()
        if (bh > maxH) { bh = maxH; bw = (bh * ratio).roundToInt() }
        return bw to bh
    }

    private fun setBoardSize(w: Int, h: Int) {
        val p = board.layoutParams as LinearLayout.LayoutParams
        p.width = w; p.height = h
        board.layoutParams = p
    }

    private fun animateBoardIn(imgW: Int, imgH: Int) {
        boardAnim?.cancel()
        val (tw, th) = boardTarget(imgW, imgH)
        val ratio = imgW.toFloat() / imgH
        val sh = min(th, dp(190))
        val sw = min(tw, (sh * ratio).roundToInt())
        setBoardSize(sw, sh)
        board.background = null
        board.foreground = rounded(Color.TRANSPARENT, 16, cream, 2)
        board.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        board.background = rounded(darkest, 16)
        board.clipToOutline = true
        board.alpha = 0f
        board.animate().alpha(1f).setDuration(300).start()
        if (sw == tw && sh == th) return
        boardAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 420
            duration = 600
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                val f = it.animatedValue as Float
                setBoardSize((sw + (tw - sw) * f).roundToInt(), (sh + (th - sh) * f).roundToInt())
            }
            start()
        }
    }

    private fun resetToEmpty() {
        boardAnim?.cancel()
        phase = Phase.EMPTY
        holding = false
        source?.recycle(); source = null
        output?.recycle(); output = null
        beforePreview = null; afterPreview = null
        board.foreground = null
        board.background = null
        board.clipToOutline = false
        setBoardSize(-1, dp(230))
        refreshUi()
    }

    // ---------- picking & decoding ----------

    private fun pickImage() {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(Intent.createChooser(i, "Pilih gambar"), REQ_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK && resultCode == RESULT_OK) data?.data?.let { loadImage(it) }
    }

    private fun loadImage(uri: Uri) {
        thread {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0) throw IllegalStateException("decode")

                val rotation = readRotation(uri)
                var sample = 1
                while (bounds.outWidth / sample > 4096 || bounds.outHeight / sample > 4096) sample *= 2
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = false
                }
                var bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    ?: throw IllegalStateException("decode")
                if (rotation != 0) {
                    val m = Matrix().apply { postRotate(rotation.toFloat()) }
                    val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                    if (r !== bmp) bmp.recycle()
                    bmp = r
                }
                if (bmp.config != Bitmap.Config.ARGB_8888) {
                    val c = bmp.copy(Bitmap.Config.ARGB_8888, false); bmp.recycle(); bmp = c
                }
                val rotated = rotation == 90 || rotation == 270
                val ow = if (rotated) bounds.outHeight else bounds.outWidth
                val oh = if (rotated) bounds.outWidth else bounds.outHeight
                val preview = scaledToMax(bmp, 2048)

                main.post {
                    boardAnim?.cancel()
                    output?.recycle(); output = null; afterPreview = null
                    source?.recycle()
                    source = bmp
                    beforePreview = preview
                    origW = ow; origH = oh
                    holding = false
                    phase = Phase.LOADED
                    refreshUi()
                    animateBoardIn(ow, oh)
                }
            } catch (e: Throwable) {
                main.post { alert("Gambar ini tidak bisa dibuka.") }
            }
        }
    }

    private fun readRotation(uri: Uri): Int = try {
        contentResolver.openInputStream(uri)?.use { s ->
            when (ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0
    } catch (e: Exception) { 0 }

    private fun scaledToMax(b: Bitmap, maxSide: Int): Bitmap {
        val longest = max(b.width, b.height)
        if (longest <= maxSide) return b
        val f = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(b, max(1, (b.width * f).roundToInt()), max(1, (b.height * f).roundToInt()), true)
    }

    // ---------- PixUp ----------

    private fun onMainButton() {
        when (phase) {
            Phase.EMPTY -> pickImage()
            Phase.LOADED -> runPixUp()
            Phase.DONE -> saveToGallery()
            Phase.PROCESSING -> Unit
        }
    }

    private fun showProgressPct(pct: Int) {
        val p = pct.coerceIn(0, 100)
        progressText.text = "$p%"
        val bar = progressFill.parent as View
        val lpFill = progressFill.layoutParams
        lpFill.width = (bar.width * p / 100f).roundToInt()
        progressFill.layoutParams = lpFill
    }

    private fun runPixUp() {
        val src = source ?: return
        phase = Phase.PROCESSING
        holding = false
        refreshUi()
        showProgressPct(0)

        val ultra = scaleId == "ultra"
        val wantScale = if (ultra) 4 else scaleId.toInt()
        val (modelName, modelScale) = when {
            ultra -> "ultrasharp-4x" to 4
            mode == "anime" -> "realesrgan-x4plus-anime" to 4
            mode == "teks" -> "realesr-animevideov3-x$wantScale" to wantScale
            else -> "realesrgan-x4plus" to 4
        }

        thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            var err: String? = null
            try {
                if (Native.gpuCount() <= 0) throw IllegalStateException("nogpu")
                val (param, bin) = ensureModel(modelName)

                // keep the model output within a safe size for phone memory
                val maxOut = 48_000_000.0
                var input = src
                val inPx = src.width.toDouble() * src.height * modelScale * modelScale
                if (inPx > maxOut) {
                    val f = sqrt(maxOut / inPx)
                    input = Bitmap.createScaledBitmap(src, max(1, (src.width * f).toInt()), max(1, (src.height * f).toInt()), true)
                }

                val raw = Bitmap.createBitmap(input.width * modelScale, input.height * modelScale, Bitmap.Config.ARGB_8888)
                val needResize = modelScale != wantScale
                val span = if (needResize) 92 else 100
                val ret = Native.upscale(param, bin, modelScale, 10, input, raw) { done, total ->
                    val pct = if (total > 0) done * span / total else 0
                    main.post { showProgressPct(pct) }
                }
                if (input !== src) input.recycle()
                if (ret != 0) { raw.recycle(); throw IllegalStateException("native $ret") }

                val result = if (needResize) {
                    val tw = raw.width * wantScale / modelScale
                    val th = raw.height * wantScale / modelScale
                    val r = Bitmap.createScaledBitmap(raw, tw, th, true)
                    if (r !== raw) raw.recycle()
                    r
                } else raw
                val preview = scaledToMax(result, 4096)

                main.post {
                    output?.recycle()
                    output = result
                    afterPreview = preview
                    outW = result.width; outH = result.height
                    showProgressPct(100)
                    phase = Phase.DONE
                    refreshUi()
                }
            } catch (e: OutOfMemoryError) {
                err = "Gambar terlalu besar untuk memori HP ini. Coba skala lebih kecil."
            } catch (e: IllegalStateException) {
                err = if (e.message == "nogpu") "HP ini belum mendukung Vulkan, jadi PixUp tidak bisa memproses gambar."
                else "Proses gagal (${e.message}). Coba lagi atau pilih skala lebih kecil."
            } catch (e: Throwable) {
                err = "Proses gagal: ${e.message}"
            }
            if (err != null) {
                val msg = err
                main.post {
                    phase = Phase.LOADED
                    refreshUi()
                    alert(msg)
                }
            }
        }
    }

    private fun ensureModel(name: String): Pair<String, String> {
        val dir = File(filesDir, "models").apply { mkdirs() }
        val out = listOf("param", "bin").map { ext ->
            val f = File(dir, "$name.$ext")
            val assetPath = "models/$name.$ext"
            val size = assets.openFd(assetPath).use { it.length }
            if (!f.exists() || f.length() != size) {
                assets.open(assetPath).use { input -> FileOutputStream(f).use { input.copyTo(it, 1 shl 16) } }
            }
            f.absolutePath
        }
        return out[0] to out[1]
    }

    // ---------- saving ----------

    private fun saveToGallery() {
        val bmp = output ?: return
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingSave = true
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_WRITE)
            return
        }
        val png = mode != "foto" && scaleId != "ultra"
        val name = "PixUp_" + System.currentTimeMillis() + if (png) ".png" else ".jpg"
        val mime = if (png) "image/png" else "image/jpeg"
        mainButton.alpha = 0.5f
        thread {
            val ok = try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, mime)
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PixUp")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("insert")
                    contentResolver.openOutputStream(uri)?.use {
                        bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it)
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                } else {
                    @Suppress("DEPRECATION")
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "PixUp").apply { mkdirs() }
                    val f = File(dir, name)
                    FileOutputStream(f).use {
                        bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it)
                    }
                    MediaScannerConnection.scanFile(this, arrayOf(f.absolutePath), arrayOf(mime), null)
                }
                true
            } catch (e: Throwable) { false }
            main.post {
                refreshUi()
                if (ok) showToast("Tersimpan ke Galeri") else alert("Gagal menyimpan gambar.")
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_WRITE && pendingSave) {
            pendingSave = false
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) saveToGallery()
            else alert("Izin penyimpanan dibutuhkan untuk menyimpan ke Galeri.")
        }
    }

    companion object {
        private const val REQ_PICK = 11
        private const val REQ_WRITE = 12
    }
}

/** The small "picture" icon drawn in the empty board. */
private class PickIcon(context: Context, private val color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
    }

    override fun onDraw(canvas: Canvas) {
        val u = width / 24f
        paint.color = color
        paint.strokeWidth = 1.6f * u
        canvas.drawRect(3 * u, 3 * u, 21 * u, 21 * u, paint)
        val p = Path().apply {
            moveTo(3 * u, 16 * u); lineTo(8 * u, 11 * u); lineTo(12 * u, 15 * u); lineTo(15 * u, 12 * u); lineTo(21 * u, 18 * u)
        }
        canvas.drawPath(p, paint)
        canvas.drawRect(14 * u, 6 * u, 17 * u, 9 * u, paint)
    }
}

/** Animated "being processed" effect drawn on top of the image: a rotating light around the
 *  border plus a scan band sweeping up and down. Shaders are built once per size; each frame
 *  only moves them, so drawing stays cheap while the GPU is busy upscaling. */
private class ProcessingOverlay(context: Context, private val cream: Int, private val dark: Int) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f * d }
    private val scan = Paint()
    private val shade = Paint().apply { color = Color.argb(70, Color.red(dark), Color.green(dark), Color.blue(dark)) }
    private val rect = android.graphics.RectF()
    private val sweepMatrix = Matrix()
    private val scanMatrix = Matrix()
    private var sweep: android.graphics.SweepGradient? = null
    private var band: android.graphics.LinearGradient? = null
    private val bandH = 56f * d
    private var t = 0f
    private var anim: ValueAnimator? = null

    init { setLayerType(LAYER_TYPE_HARDWARE, null) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w <= 0 || h <= 0) return
        sweep = android.graphics.SweepGradient(w / 2f, h / 2f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, cream, Color.WHITE, Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 0.85f, 0.92f, 1f))
        band = android.graphics.LinearGradient(0f, -bandH / 2f, 0f, bandH / 2f,
            intArrayOf(Color.TRANSPARENT, Color.argb(110, Color.red(cream), Color.green(cream), Color.blue(cream)), Color.TRANSPARENT),
            null, android.graphics.Shader.TileMode.CLAMP)
        border.shader = sweep
        scan.shader = band
        val inset = border.strokeWidth / 2f
        rect.set(inset, inset, w - inset, h - inset)
    }

    fun start() {
        visibility = VISIBLE
        if (anim?.isRunning == true) return
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2400
            repeatCount = ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun stop() {
        anim?.cancel(); anim = null
        visibility = GONE
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val sw = sweep ?: return
        val bd = band ?: return
        canvas.drawRect(0f, 0f, w, h, shade)

        val p = if (t < 0.5f) t * 2f else 2f - t * 2f
        val y = -bandH + (h + bandH * 2f) * p
        scanMatrix.setTranslate(0f, y)
        bd.setLocalMatrix(scanMatrix)
        canvas.drawRect(0f, y - bandH / 2f, w, y + bandH / 2f, scan)

        sweepMatrix.setRotate(t * 720f, w / 2f, h / 2f)
        sw.setLocalMatrix(sweepMatrix)
        canvas.drawRoundRect(rect, 14f * d, 14f * d, border)
    }
}
