package com.arcane.filter

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.provider.MediaStore
import android.widget.*
import android.graphics.ImageDecoder
import kotlin.math.*

class MainActivity : Activity() {
    lateinit var iv: ImageView
    lateinit var st: TextView
    var base: IntArray? = null
    var W = 0; var H = 0
    var sm: IntArray? = null; var smKey = -1
    var gx = FloatArray(0); var gy = FloatArray(0)
    var result: Bitmap? = null
    val names = listOf("Smooth (0-3)", "Colors (4-16)", "Outlines", "Color grade", "Rim light", "Glow", "Grain / brush")
    val defs = intArrayOf(2, 6, 60, 80, 50, 40, 40)
    val maxs = intArrayOf(3, 12, 100, 100, 100, 100, 100)
    val bars = ArrayList<SeekBar>()
    val lut = FloatArray(766) { exp(-(it * it) / (2f * 45f * 45f)) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this); root.orientation = LinearLayout.VERTICAL; root.setPadding(24, 24, 24, 24)
        val pick = Button(this); pick.text = "Choose photo"
        pick.setOnClickListener { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 1) }
        val app = Button(this); app.text = "Apply Arcane style"; app.setOnClickListener { apply() }
        val save = Button(this); save.text = "Save image"; save.setOnClickListener { save() }
        st = TextView(this); st.text = "Choose a photo to start."
        iv = ImageView(this); iv.adjustViewBounds = true
        root.addView(pick); root.addView(app); root.addView(save); root.addView(st); root.addView(iv)
        for (i in names.indices) {
            val t = TextView(this); t.text = names[i]
            val sb = SeekBar(this); sb.max = maxs[i]; sb.progress = defs[i]
            bars.add(sb); root.addView(t); root.addView(sb)
        }
        val sc = ScrollView(this); sc.addView(root); setContentView(sc)
    }

    override fun onActivityResult(rc: Int, res: Int, d: Intent?) {
        val uri = d?.data
        if (rc == 1 && res == RESULT_OK && uri != null) {
            try {
                val bm = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { dec, info, _ ->
                    val s = max(1f, max(info.size.width, info.size.height) / 1000f)
                    dec.setTargetSize((info.size.width / s).toInt(), (info.size.height / s).toInt())
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                W = bm.width; H = bm.height
                val p = IntArray(W * H); bm.getPixels(p, 0, W, 0, 0, W, H)
                base = p; smKey = -1
                iv.setImageBitmap(bm); st.text = "Photo loaded. Tap Apply."
            } catch (e: Throwable) { st.text = "Error: " + e.message }
        }
    }

    fun apply() {
        if (base == null) { st.text = "Choose a photo first."; return }
        val p = bars.map { it.progress }
        st.text = "Working..."
        Thread {
            try {
                prep(p[0])
                val o = process(sm!!, p[1] + 4, p[2] / 100f, p[3] / 100f, p[4] / 100f, p[5] / 100f, p[6] / 100f)
                val bmp = Bitmap.createBitmap(o, W, H, Bitmap.Config.ARGB_8888)
                runOnUiThread { result = bmp; iv.setImageBitmap(bmp); st.text = "Done." }
            } catch (e: Throwable) { runOnUiThread { st.text = "Error: $e" } }
        }.start()
    }

    // Step 1: bilateral filter smooths flat areas, keeps edges
    fun bil(s: IntArray): IntArray {
        val o = IntArray(s.size)
        for (y in 0 until H) for (x in 0 until W) {
            val c = s[y * W + x]; val cr = c shr 16 and 255; val cg = c shr 8 and 255; val cb = c and 255
            var a = 0f; var g = 0f; var b = 0f; var t = 0f
            for (dy in -3..3) {
                val yy = (y + dy).coerceIn(0, H - 1)
                for (dx in -3..3) {
                    val q = s[yy * W + (x + dx).coerceIn(0, W - 1)]
                    val qr = q shr 16 and 255; val qg = q shr 8 and 255; val qb = q and 255
                    val w = lut[abs(qr - cr) + abs(qg - cg) + abs(qb - cb)]
                    a += w * qr; g += w * qg; b += w * qb; t += w
                }
            }
            o[y * W + x] = (255 shl 24) or ((a / t).toInt() shl 16) or ((g / t).toInt() shl 8) or (b / t).toInt()
        }
        return o
    }

    fun prep(passes: Int) {
        if (smKey == passes) return
        smKey = passes
        var d = base!!
        for (i in 0 until passes) d = bil(d)
        sm = d
        val L = FloatArray(W * H) { val c = d[it]; .299f * (c shr 16 and 255) + .587f * (c shr 8 and 255) + .114f * (c and 255) }
        gx = FloatArray(W * H); gy = FloatArray(W * H)
        fun g(x: Int, y: Int) = L[y.coerceIn(0, H - 1) * W + x.coerceIn(0, W - 1)]
        for (y in 0 until H) for (x in 0 until W) {
            val k = y * W + x
            gx[k] = (g(x + 1, y - 1) + 2 * g(x + 1, y) + g(x + 1, y + 1) - g(x - 1, y - 1) - 2 * g(x - 1, y) - g(x - 1, y + 1)) / 4f
            gy[k] = (g(x - 1, y + 1) + 2 * g(x, y + 1) + g(x + 1, y + 1) - g(x - 1, y - 1) - 2 * g(x, y - 1) - g(x + 1, y - 1)) / 4f
        }
    }

    fun hs(a: Int, b: Int): Float {
        var h = a * 374761393 + b * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) ushr 8) / 16777216f
    }
    fun cl(v: Float) = v.coerceIn(0f, 255f).toInt()

    fun process(s: IntArray, lv: Int, ol: Float, gr: Float, rm: Float, gl: Float, tx: Float): IntArray {
        val n = (lv - 1).toFloat(); val k2 = 1f + .35f * gr
        val out = IntArray(W * H)
        for (y in 0 until H) for (x in 0 until W) {
            val k = y * W + x; val c = s[k]
            // Step 2: posterize
            var r = round((c shr 16 and 255) / 255f * n) / n * 255f
            var g = round((c shr 8 and 255) / 255f * n) / n * 255f
            var b = round((c and 255) / 255f * n) / n * 255f
            // Step 3: brush streaks
            val t = (hs((x + y / 2) / 9, y shr 1) - .5f) * 40f * tx
            r += t; g += t; b += t
            // Step 5: contrast + teal shadows, orange highlights
            r = (r - 128f) * k2 + 128f; g = (g - 128f) * k2 + 128f; b = (b - 128f) * k2 + 128f
            val l = ((.299f * r + .587f * g + .114f * b) / 255f).coerceIn(0f, 1f)
            val sh = (1 - l) * (1 - l) * .45f * gr; val hi = l * l * .3f * gr
            r += sh * (30f - r) + hi * (255f - r)
            g += sh * (70f - g) + hi * (150f - g)
            b += sh * (120f - b) + hi * (70f - b)
            // Step 4: wobbly outlines, heavier in shadow
            val gxv = gx[k]; val mag = hypot(gxv, gy[k])
            val e = ((mag - 30f) / 120f).coerceIn(0f, 1f) * (1.2f - l) * (.6f + .8f * hs(x shr 1, y shr 1))
            val f = 1f - e * ol * .9f; r *= f; g *= f; b *= f
            // Step 6: magenta rim on right edges, cyan on left
            val ra = (mag / 120f).coerceIn(0f, 1f) * rm * l
            if (gxv < 0) { r += 230f * ra; g += 40f * ra; b += 190f * ra } else { r += 10f * ra; g += 100f * ra; b += 130f * ra }
            // Step 7: film grain
            val gn = (hs(x * 7 + 3, y * 13 + 1) - .5f) * 30f * tx
            out[k] = (255 shl 24) or (cl(r + gn) shl 16) or (cl(g + gn) shl 8) or cl(b + gn)
        }
        // Step 7: bloom (blur bright parts) + vignette
        var bl: IntArray? = null
        if (gl > 0f) {
            val br = IntArray(W * H) {
                val c = out[it]
                (255 shl 24) or (cl(((c shr 16 and 255) - 150) * 2f) shl 16) or (cl(((c shr 8 and 255) - 150) * 2f) shl 8) or cl(((c and 255) - 150) * 2f)
            }
            val b0 = Bitmap.createBitmap(br, W, H, Bitmap.Config.ARGB_8888)
            val s1 = Bitmap.createScaledBitmap(b0, max(2, W / 6), max(2, H / 6), true)
            val s2 = Bitmap.createScaledBitmap(s1, max(2, W / 24), max(2, H / 24), true)
            val big = Bitmap.createScaledBitmap(s2, W, H, true)
            bl = IntArray(W * H); big.getPixels(bl, 0, W, 0, 0, W, H)
        }
        for (y in 0 until H) for (x in 0 until W) {
            val k = y * W + x; val c = out[k]
            var r = (c shr 16 and 255).toFloat(); var g = (c shr 8 and 255).toFloat(); var b = (c and 255).toFloat()
            if (bl != null) { val q = bl[k]; r += gl * 1.2f * (q shr 16 and 255); g += gl * 1.2f * (q shr 8 and 255); b += gl * 1.2f * (q and 255) }
            val d = hypot((x - W / 2f) / (W / 2f), (y - H / 2f) / (H / 2f)) / 1.414f
            val vv = ((d - .4f) / .6f).coerceIn(0f, 1f); val v = 1f - .6f * vv * vv
            out[k] = (255 shl 24) or (cl(r * v) shl 16) or (cl(g * v) shl 8) or cl(b * v)
        }
        return out
    }

    fun save() {
        val bmp = result ?: run { st.text = "Nothing to save yet."; return }
        val cv = ContentValues()
        cv.put(MediaStore.Images.Media.DISPLAY_NAME, "arcane_" + System.currentTimeMillis() + ".png")
        cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ArcaneFilter")
        val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
        if (u != null) { contentResolver.openOutputStream(u)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }; st.text = "Saved to Pictures/ArcaneFilter" }
    }
}
