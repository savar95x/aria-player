package dev.savar.aria.share

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.palette.graphics.Palette
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dev.savar.aria.data.SongArt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * What goes on a story: a song (title + artist) or an album (title + artist + year · songs).
 * [searchText] is what Instagram's music sticker needs to find the same track.
 */
data class StoryContent(
    val art: SongArt?,
    val title: String,
    val subtitle: String,
    val detail: String?,
    val searchText: String,
)

/**
 * Renders a 1080×1920 Instagram story card with plain Canvas (no Compose, so it works off-screen):
 * the cover blurred and darkened into a backdrop tinted with its own colour, the sharp cover large
 * in the upper middle with a soft glow, title and artist under it, and an empty band below for
 * Instagram's own music sticker (Aria isn't Spotify, so the song is added in Instagram).
 */
object StoryCard {
    const val W = 1080
    const val H = 1920

    suspend fun render(context: Context, content: StoryContent): Bitmap = withContext(Dispatchers.Default) {
        val cover = content.art?.let { loadCover(context, it) }
        val out = createBitmap(W, H)
        val canvas = Canvas(out)
        val swatch = cover?.let { Palette.from(it.scale(96, 96)).generate() }
        val accent = swatch?.let { it.vibrantSwatch ?: it.dominantSwatch ?: it.mutedSwatch }?.rgb ?: 0xFF3A3A44.toInt()
        val deep = swatch?.darkMutedSwatch?.rgb ?: ColorUtils.blendARGB(accent, Color.BLACK, 0.7f)

        // Backdrop: the cover, hugely blurred, then a tint of its own colour fading to near-black.
        if (cover != null) drawBlurredBackdrop(canvas, cover) else canvas.drawColor(deep)
        Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, H.toFloat(),
                intArrayOf(
                    ColorUtils.setAlphaComponent(ColorUtils.blendARGB(accent, Color.BLACK, 0.35f), 150),
                    ColorUtils.setAlphaComponent(ColorUtils.blendARGB(deep, Color.BLACK, 0.5f), 205),
                    ColorUtils.setAlphaComponent(Color.BLACK, 235),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }.let { canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), it) }

        // The cover: big, rounded, with a coloured glow under it.
        val size = 800f
        val left = (W - size) / 2f
        val top = 300f
        val rect = RectF(left, top, left + size, top + size)
        val radius = 44f
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(accent, Color.BLACK, 0.2f), 150)
            maskFilter = BlurMaskFilter(90f, BlurMaskFilter.Blur.NORMAL)
        }.let { canvas.drawRoundRect(RectF(rect).apply { offset(0f, 40f); inset(30f, 30f) }, radius, radius, it) }
        if (cover != null) {
            val shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    val s = maxOf(size / cover.width, size / cover.height)
                    setScale(s, s)
                    postTranslate(left - (cover.width * s - size) / 2f, top - (cover.height * s - size) / 2f)
                })
            }
            canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
        } else {
            canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ColorUtils.blendARGB(accent, Color.BLACK, 0.4f) })
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.setAlphaComponent(Color.WHITE, 120)
                textSize = 260f
                textAlign = Paint.Align.CENTER
            }.let { canvas.drawText("♪", rect.centerX(), rect.centerY() + 90f, it) }
        }

        // Title (up to 2 lines), artist, and an optional quiet detail line, left-aligned to the cover.
        var y = rect.bottom + 84f
        val textWidth = size.toInt()
        y += drawText(
            canvas, content.title, left, y, textWidth, maxLines = 2,
            paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 68f
                typeface = Typeface.create(Typeface.DEFAULT, 700, false)
                letterSpacing = -0.01f
            },
        ) + 14f
        y += drawText(
            canvas, content.subtitle, left, y, textWidth, maxLines = 1,
            paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.setAlphaComponent(Color.WHITE, 205)
                textSize = 46f
                typeface = Typeface.create(Typeface.DEFAULT, 500, false)
            },
        )
        content.detail?.let {
            y += 12f
            drawText(
                canvas, it, left, y, textWidth, maxLines = 1,
                paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = ColorUtils.setAlphaComponent(Color.WHITE, 140)
                    textSize = 36f
                },
            )
        }
        out
    }

    /** Saves the card, copies the song name (for Instagram's music sticker) and opens Instagram's share. */
    fun shareToInstagram(context: Context, card: Bitmap, content: StoryContent) {
        val uri = save(context, card)
        copySearchText(context, content)
        val toInstagram = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setPackage("com.instagram.android")
        }
        val intent = if (toInstagram.resolveActivity(context.packageManager) != null) toInstagram
        else Intent.createChooser(toInstagram.setPackage(null), "Share")
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Any app (WhatsApp, Telegram, save to gallery via Files…). */
    fun shareElsewhere(context: Context, card: Bitmap, content: StoryContent) {
        val uri = save(context, card)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, content.searchText)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun copySearchText(context: Context, content: StoryContent) {
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("Song", content.searchText))
    }

    private fun save(context: Context, card: Bitmap): android.net.Uri {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // one card at a time, nothing piles up
        val file = File(dir, "aria-story-${System.currentTimeMillis()}.png")
        file.outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return FileProvider.getUriForFile(context, "${context.packageName}.share", file)
    }

    private suspend fun loadCover(context: Context, art: SongArt): Bitmap? {
        val request = ImageRequest.Builder(context).data(art.copy(sizePx = 1000)).allowHardware(false).build()
        return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    /**
     * A soft wash of the cover's colours: centre-crop it into a tiny 9:16 bitmap, box-blur that a few
     * times (cheap at this size), then stretch it over the card with filtering. Plain downscale and
     * upscale left visible bands at the cover's edges.
     */
    private fun drawBlurredBackdrop(canvas: Canvas, cover: Bitmap) {
        val sw = 54
        val sh = 96
        val small = createBitmap(sw, sh)
        Canvas(small).drawBitmap(
            cover,
            Matrix().apply {
                val s = maxOf(sw / cover.width.toFloat(), sh / cover.height.toFloat())
                setScale(s, s)
                postTranslate((sw - cover.width * s) / 2f, (sh - cover.height * s) / 2f)
            },
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        repeat(3) { boxBlur(px, sw, sh, radius = 6) }
        small.setPixels(px, 0, sw, 0, 0, sw, sh)
        canvas.drawBitmap(small, null, RectF(0f, 0f, W.toFloat(), H.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    /** One horizontal + one vertical box-blur pass, edges clamped. */
    private fun boxBlur(px: IntArray, w: Int, h: Int, radius: Int) {
        val tmp = IntArray(px.size)
        fun pass(src: IntArray, dst: IntArray, len: Int, lines: Int, at: (line: Int, i: Int) -> Int) {
            val n = radius * 2 + 1
            for (line in 0 until lines) {
                var r = 0; var g = 0; var b = 0
                for (k in -radius..radius) {
                    val c = src[at(line, k.coerceIn(0, len - 1))]
                    r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
                }
                for (i in 0 until len) {
                    dst[at(line, i)] = (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
                    val out = src[at(line, (i - radius).coerceIn(0, len - 1))]
                    val inn = src[at(line, (i + radius + 1).coerceIn(0, len - 1))]
                    r += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                    g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                    b += (inn and 0xFF) - (out and 0xFF)
                }
            }
        }
        pass(px, tmp, w, h) { y, x -> y * w + x }
        pass(tmp, px, h, w) { x, y -> y * w + x }
    }

    private fun drawText(canvas: Canvas, text: String, x: Float, y: Float, width: Int, maxLines: Int, paint: TextPaint): Float {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
        return layout.height.toFloat()
    }
}
