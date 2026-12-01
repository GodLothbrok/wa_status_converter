package com.ciater.waconverter

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaCodecInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Crop
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val OUT_W = 1080
private const val OUT_H = 1920
private const val OUT_FPS = 30f
private const val SHARPEN_AMOUNT = 0.5f

class MainActivity : ComponentActivity() {

    private var picked: Uri? = null
    private var pickedMime: String = ""
    private var hasPreview = false
    private lateinit var info: TextView
    private lateinit var log: TextView
    private lateinit var cropHint: TextView
    private lateinit var cropView: CropView
    private lateinit var bar: ProgressBar
    private lateinit var convertBtn: Button
    private lateinit var rbFill: RadioButton
    private lateinit var rbHevc: RadioButton
    private lateinit var bitrateInput: EditText
    private lateinit var qualityInput: EditText
    private val ui = Handler(Looper.getMainLooper())

    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            picked = uri
            pickedMime = contentResolver.getType(uri) ?: ""
            info.text = "Dipilih: $pickedMime\n$uri"
            convertBtn.isEnabled = true
            loadPreview(uri, pickedMime.startsWith("video/"))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        fun text(s: String) = TextView(this).apply { this.text = s; textSize = 15f }

        root.addView(text("CebongConverter").apply { textSize = 22f })
        root.addView(text("Foto/video HEIC/HEVC -> 1080x1920, siap untuk status WhatsApp"))
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        root.addView(text("Versi $ver").apply { textSize = 12f })

        root.addView(Button(this).apply {
            this.text = "Pilih foto / video"
            setOnClickListener {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            }
        })
        info = text("Belum ada file dipilih")
        root.addView(info)

        // --- Mode bingkai (RadioButton WAJIB punya id agar saling eksklusif) ---
        root.addView(text("Mode bingkai (sumber bukan 9:16):"))
        val frameGroup = RadioGroup(this)
        rbFill = RadioButton(this).apply { id = View.generateViewId(); this.text = "Isi penuh (crop, bagian bisa dipilih)" }
        val rbFit = RadioButton(this).apply { id = View.generateViewId(); this.text = "Muat semua (bar hitam)" }
        frameGroup.addView(rbFill)
        frameGroup.addView(rbFit)
        frameGroup.check(rbFill.id)
        root.addView(frameGroup)

        cropHint = text("Geser di atas gambar untuk memilih bagian yang diambil").apply {
            textSize = 13f; visibility = View.GONE
        }
        root.addView(cropHint)
        cropView = CropView(this).apply { visibility = View.GONE }
        root.addView(cropView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        frameGroup.setOnCheckedChangeListener { _, _ -> updateCropVisibility() }

        // --- Codec ---
        root.addView(text("Codec video:"))
        val codecGroup = RadioGroup(this)
        val rbH264 = RadioButton(this).apply { id = View.generateViewId(); this.text = "H.264 (paling kompatibel)" }
        rbHevc = RadioButton(this).apply { id = View.generateViewId(); this.text = "HEVC / H.265" }
        codecGroup.addView(rbH264)
        codecGroup.addView(rbHevc)
        codecGroup.check(rbH264.id)
        root.addView(codecGroup)

        root.addView(text("Bitrate video (Mbps):"))
        bitrateInput = EditText(this).apply {
            setText("12")
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        root.addView(bitrateInput)

        root.addView(text("Kualitas JPEG foto (1-100):"))
        qualityInput = EditText(this).apply {
            setText("100")
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        root.addView(qualityInput)

        convertBtn = Button(this).apply {
            this.text = "Konversi"
            isEnabled = false
            setOnClickListener { startConvert() }
        }
        root.addView(convertBtn)
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(bar)
        log = text("").apply { gravity = Gravity.START }
        root.addView(log)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun setLog(s: String) = ui.post { log.text = s }

    private fun updateCropVisibility() {
        val show = rbFill.isChecked && hasPreview
        cropView.visibility = if (show) View.VISIBLE else View.GONE
        cropHint.visibility = if (show) View.VISIBLE else View.GONE
    }

    // ---------------- PRATINJAU UNTUK PILIH BAGIAN CROP ----------------

    private fun loadPreview(uri: Uri, isVideo: Boolean) {
        hasPreview = false
        updateCropVisibility()
        thread {
            try {
                val bmp = if (isVideo) videoFrame(uri) else photoPreview(uri)
                ui.post {
                    if (picked == uri) {
                        cropView.setImage(bmp)
                        hasPreview = true
                        updateCropVisibility()
                    }
                }
            } catch (e: Exception) {
                setLog("Pratinjau gagal (crop akan di tengah): ${e.message}")
            }
        }
    }

    private fun photoPreview(uri: Uri): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { dec, info, _ ->
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            dec.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            var n = 1
            val longSide = max(info.size.width, info.size.height)
            while (longSide / (n * 2) >= 1200) n *= 2
            if (n > 1) dec.setTargetSampleSize(n)
        }

    private fun videoFrame(uri: Uri): Bitmap {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(this, uri)
            val f = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: throw IllegalStateException("frame video kosong")
            val m = max(f.width, f.height)
            return if (m > 1280) {
                val s = 1280f / m
                Bitmap.createScaledBitmap(f, (f.width * s).roundToInt(), (f.height * s).roundToInt(), true)
            } else f
        } finally {
            r.release()
        }
    }

    private fun startConvert() {
        val uri = picked ?: return
        convertBtn.isEnabled = false
        bar.progress = 0
        if (pickedMime.startsWith("video/")) convertVideo(uri) else convertPhoto(uri)
    }

    // ---------------- FOTO ----------------

    private fun convertPhoto(uri: Uri) {
        setLog("Memproses foto...")
        val fill = rbFill.isChecked
        val fr = if (fill && hasPreview) cropView.cropRect() else null
        val quality = (qualityInput.text.toString().toIntOrNull() ?: 100).coerceIn(1, 100)
        thread {
            try {
                val src = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { dec, info, _ ->
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    dec.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                    var n = 1
                    val shortSide = min(info.size.width, info.size.height)
                    while (shortSide / (n * 2) >= OUT_H) n *= 2
                    if (n > 1) dec.setTargetSampleSize(n)
                }
                val out = if (fill) renderFill(src, fr) else renderFit(src)
                sharpen(out, SHARPEN_AMOUNT)
                val name = "status_${System.currentTimeMillis()}.jpg"
                val saved = saveStream(name, "image/jpeg", false) { os ->
                    out.compress(Bitmap.CompressFormat.JPEG, quality, os)
                }
                setLog(if (saved) "Selesai: Pictures/CebongConverter/$name (${OUT_W}x$OUT_H, JPEG q$quality)"
                       else "Gagal menyimpan")
            } catch (e: Exception) {
                setLog("Error foto: ${e.message}")
            }
            ui.post { convertBtn.isEnabled = true; bar.progress = 100 }
        }
    }

    // Mode "isi penuh": ambil jendela 9:16 pada posisi pilihan pengguna, lalu skala ke 1080x1920.
    private fun renderFill(src: Bitmap, fr: RectF?): Bitmap {
        val t = OUT_W.toFloat() / OUT_H
        val a = src.width.toFloat() / src.height
        val cwp: Int
        val chp: Int
        if (a > t) {
            chp = src.height
            cwp = (src.height * t).roundToInt().coerceAtMost(src.width)
        } else {
            cwp = src.width
            chp = (src.width / t).roundToInt().coerceAtMost(src.height)
        }
        val fx = fr?.left ?: ((1f - cwp.toFloat() / src.width) / 2f)
        val fy = fr?.top ?: ((1f - chp.toFloat() / src.height) / 2f)
        val x = (fx * src.width).roundToInt().coerceIn(0, src.width - cwp)
        val y = (fy * src.height).roundToInt().coerceIn(0, src.height - chp)
        val cropped = Bitmap.createBitmap(src, x, y, cwp, chp)
        return finish(scaleHQ(cropped, OUT_W, OUT_H), 0f, 0f)
    }

    // Mode "muat semua": seluruh gambar masuk bingkai, sisa diisi hitam.
    private fun renderFit(src: Bitmap): Bitmap {
        val s = min(OUT_W.toFloat() / src.width, OUT_H.toFloat() / src.height)
        val tw = (src.width * s).roundToInt()
        val th = (src.height * s).roundToInt()
        return finish(scaleHQ(src, tw, th), (OUT_W - tw) / 2f, (OUT_H - th) / 2f)
    }

    // Selalu menghasilkan bitmap baru yang mutable (dibutuhkan untuk sharpen).
    private fun finish(scaled: Bitmap, left: Float, top: Float): Bitmap {
        val out = Bitmap.createBitmap(OUT_W, OUT_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.BLACK)
        c.drawBitmap(scaled, left, top, Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        return out
    }

    // Downscale bertahap (halving) supaya tidak aliasing, lalu langkah akhir bilinear.
    private fun scaleHQ(src: Bitmap, tw: Int, th: Int): Bitmap {
        var cur = src
        while (cur.width / 2 >= tw && cur.height / 2 >= th) {
            cur = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
        }
        if (cur.width != tw || cur.height != th) cur = Bitmap.createScaledBitmap(cur, tw, th, true)
        return cur
    }

    // Unsharp ringan setelah downscale (mengembalikan ketajaman yang hilang).
    private fun sharpen(b: Bitmap, amt: Float) {
        val w = b.width; val h = b.height
        val p = IntArray(w * h)
        b.getPixels(p, 0, w, 0, 0, w, h)
        val o = p.copyOf()
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                var res = 0xFF shl 24
                for (sh in intArrayOf(16, 8, 0)) {
                    val c = (p[i] shr sh) and 255
                    val avg = (((p[i - w] shr sh) and 255) + ((p[i + w] shr sh) and 255) +
                            ((p[i - 1] shr sh) and 255) + ((p[i + 1] shr sh) and 255)) / 4f
                    val v = (c + amt * (c - avg)).roundToInt().coerceIn(0, 255)
                    res = res or (v shl sh)
                }
                o[i] = res
            }
        }
        b.setPixels(o, 0, w, 0, 0, w, h)
    }

    // ---------------- VIDEO ----------------

    private fun convertVideo(uri: Uri) {
        val mbps = bitrateInput.text.toString().toFloatOrNull() ?: 12f
        val bitrate = (mbps * 1_000_000).toInt()
        val hevc = rbHevc.isChecked
        val fill = rbFill.isChecked
        val fr = if (fill && hasPreview) cropView.cropRect() else null

        val sb = VideoEncoderSettings.Builder()
            .setBitrate(bitrate)
            .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            .setiFrameIntervalSeconds(1f)
        if (hevc) {
            sb.setEncodingProfileLevel(
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain,
                MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel41
            )
        } else {
            sb.setEncodingProfileLevel(
                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
                MediaCodecInfo.CodecProfileLevel.AVCLevel41
            )
        }

        val effects = mutableListOf<Effect>(FrameDropEffect.createDefaultFrameDropEffect(OUT_FPS))
        if (fill && fr != null) {
            // Crop dalam koordinat NDC (-1..1): left, right, bottom, top.
            if (fr.width() < 0.9999f || fr.height() < 0.9999f) {
                effects.add(Crop(fr.left * 2f - 1f, fr.right * 2f - 1f, 1f - fr.bottom * 2f, 1f - fr.top * 2f))
            }
            effects.add(Presentation.createForWidthAndHeight(OUT_W, OUT_H, Presentation.LAYOUT_SCALE_TO_FIT))
        } else {
            val layout = if (fill) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                         else Presentation.LAYOUT_SCALE_TO_FIT
            effects.add(Presentation.createForWidthAndHeight(OUT_W, OUT_H, layout))
        }

        val edited = EditedMediaItem.Builder(MediaItem.fromUri(uri))
            .setEffects(Effects(emptyList(), effects))
            .build()
        val composition = Composition.Builder(EditedMediaItemSequence(edited))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()

        val outFile = File(cacheDir, "out_${System.currentTimeMillis()}.mp4")
        var finished = false

        val transformer = Transformer.Builder(this)
            .setVideoMimeType(if (hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(
                DefaultEncoderFactory.Builder(this)
                    .setRequestedVideoEncoderSettings(sb.build())
                    .setEnableFallback(false)
                    .build()
            )
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    finished = true
                    thread {
                        val name = "status_${System.currentTimeMillis()}.mp4"
                        val ok = saveStream(name, "video/mp4", true) { os ->
                            outFile.inputStream().use { it.copyTo(os) }
                        }
                        outFile.delete()
                        val mb = exportResult.fileSizeBytes / 1_048_576.0
                        setLog(if (ok) "Selesai: Movies/CebongConverter/$name\n" +
                                "${OUT_W}x$OUT_H, maks ${OUT_FPS.toInt()} fps, target ${mbps} Mbps, " +
                                "ukuran %.1f MB".format(mb) else "Gagal menyimpan")
                        ui.post { convertBtn.isEnabled = true; bar.progress = 100 }
                    }
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    finished = true
                    setLog("Error video: ${exportException.errorCodeName}\n${exportException.message}")
                    ui.post { convertBtn.isEnabled = true }
                }
            })
            .build()

        setLog("Memproses video (hardware encoder)...")
        transformer.start(composition, outFile.absolutePath)

        val holder = ProgressHolder()
        val poll = object : Runnable {
            override fun run() {
                if (finished) return
                if (transformer.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) {
                    bar.progress = holder.progress
                }
                ui.postDelayed(this, 500)
            }
        }
        ui.post(poll)
    }

    // ---------------- SIMPAN ----------------

    private fun saveStream(name: String, mime: String, video: Boolean, write: (java.io.OutputStream) -> Unit): Boolean {
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                         else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val dir = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/CebongConverter")
        }
        val uri = contentResolver.insert(collection, values) ?: return false
        contentResolver.openOutputStream(uri)?.use { write(it) } ?: return false
        return true
    }
}
