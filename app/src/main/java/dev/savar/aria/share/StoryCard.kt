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
import android.graphics.RadialGradient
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
import kotlin.random.Random

/**
 * What goes on a story: a song (title + artist + album) or an album (title + artist + year · songs).
 * [searchText] is what Instagram's music sticker needs to find the same track. [lyrics] are the
 * song's lines for the Lyric layout (empty for albums or songs without lyrics), [lyricIndex] the
 * line playing when you hit share. [positionMs]/[durationMs] feed the Classic layout's progress row.
 */
data class StoryContent(
    val art: SongArt?,
    val title: String,
    val subtitle: String,
    val detail: String?,
    val searchText: String,
    val lyrics: List<String> = emptyList(),
    val lyricIndex: Int = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val label: String = "LISTENING TO",
)

enum class StoryLayout(val title: String) { Classic("Classic"), Lyric("Lyric"), FullBleed("Full") }

/** The app's own font (resolved from the user's Font setting), regular and bold. */
data class StoryFonts(val regular: Typeface, val bold: Typeface)

/**
 * Renders a 1080×1920 Instagram story card with plain Canvas (works off-screen). Every layout shares
 * the same backdrop: the cover's colours, heavily blurred and tinted, with film grain and a soft
 * vignette so it reads like a print, not a flat gradient. Each leaves room near the bottom for
 * Instagram's own music sticker (Aria isn't Spotify, the song is added in Instagram).
 */
object StoryCard {
    const val W = 1080
    const val H = 1920

    suspend fun render(
        context: Context,
        content: StoryContent,
        layout: StoryLayout,
        fonts: StoryFonts,
        lyricLines: List<Int> = listOf(content.lyricIndex),
    ): Bitmap = withContext(Dispatchers.Default) {
        val cover = content.art?.let { loadCover(context, it) }
        val out = createBitmap(W, H)
        val canvas = Canvas(out)
        val palette = cover?.let { Palette.from(it.scale(96, 96)).generate() }
        val accent = palette?.let { it.vibrantSwatch ?: it.dominantSwatch ?: it.mutedSwatch }?.rgb ?: 0xFF3A3A44.toInt()
        val deep = palette?.darkMutedSwatch?.rgb ?: ColorUtils.blendARGB(accent, Color.BLACK, 0.7f)
        when (layout) {
            StoryLayout.Classic -> classic(canvas, content, cover, accent, deep, fonts)
            StoryLayout.Lyric -> lyric(canvas, content, cover, accent, deep, fonts, lyricLines)
            StoryLayout.FullBleed -> fullBleed(canvas, content, cover, accent, deep, fonts)
        }
        out
    }

    // ---- layouts --------------------------------------------------------------------------------

    /** Centred: label, big cover with a glow, bold title, artist, detail, and a quiet progress row. */
    private fun classic(c: Canvas, content: StoryContent, cover: Bitmap?, accent: Int, deep: Int, fonts: StoryFonts) {
        backdrop(c, cover, accent, deep)
        val cx = W / 2f
        label(c, content.label, cx, 236f, fonts, Paint.Align.CENTER)
        val size = 780f
        val rect = RectF(cx - size / 2, 300f, cx + size / 2, 300f + size)
        coverWithGlow(c, cover, rect, 48f, accent)
        var y = rect.bottom + 88f
        y += text(c, content.title, 80f, y, W - 160, 2, fonts.bold, 78f, Color.WHITE, center = true, tracking = -0.015f) + 18f
        y += text(c, content.subtitle, 80f, y, W - 160, 1, fonts.regular, 46f, alpha(Color.WHITE, 215), center = true)
        content.detail?.let {
            y += 10f
            y += text(c, it, 80f, y, W - 160, 1, fonts.regular, 34f, alpha(Color.WHITE, 140), center = true)
        }
        // A small "now playing" row: fills the space with intent and sits above the sticker area.
        if (content.durationMs > 0) progressRow(c, content, y + 70f, fonts)
    }

    /** The picked lyric lines take the stage (one per row, in song order); the song is a small caption. */
    private fun lyric(c: Canvas, content: StoryContent, cover: Bitmap?, accent: Int, deep: Int, fonts: StoryFonts, indices: List<Int>) {
        backdrop(c, cover, accent, deep, stronger = true)
        val left = 96f
        val line = indices.sorted().mapNotNull { content.lyrics.getOrNull(it)?.takeIf(String::isNotBlank) }
            .joinToString("\n").ifBlank { content.title }
        val thumb = RectF(left, 220f, left + 150f, 370f)
        coverWithGlow(c, cover, thumb, 22f, accent, glow = false)
        val captionW = (W - thumb.right - 32f - left).toInt()
        text(c, content.title, thumb.right + 32f, 238f, captionW, 1, fonts.bold, 44f, Color.WHITE)
        text(c, content.subtitle, thumb.right + 32f, 298f, captionW, 1, fonts.regular, 36f, alpha(Color.WHITE, 190))
        // Big quote mark in the cover's colour, then the line itself, as large as fits in ~6 lines.
        val quote = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = alpha(ColorUtils.blendARGB(accent, Color.WHITE, 0.35f), 210)
            textSize = 260f
            typeface = fonts.bold
        }
        c.drawText("“", left - 12f, 720f, quote)
        val width = (W - left * 2).toInt()
        // As large as fits: shrink until it's within ~8 rows (several picked lines need more room).
        var sizePx = 92f
        var layout = layoutFor(line, width, fonts.bold, sizePx, Color.WHITE, 12, tracking = -0.02f)
        while (layout.lineCount > 8 && sizePx > 48f) {
            sizePx -= 6f
            layout = layoutFor(line, width, fonts.bold, sizePx, Color.WHITE, 12, tracking = -0.02f)
        }
        c.save()
        c.translate(left, 760f)
        layout.draw(c)
        c.restore()
        val ruleY = 760f + layout.height + 64f
        c.drawRoundRect(
            RectF(left, ruleY, left + 120f, ruleY + 8f), 4f, 4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ColorUtils.blendARGB(accent, Color.WHITE, 0.3f) },
        )
    }

    /** The cover fills the story, darkened at the bottom; the text sits on it like a poster. */
    private fun fullBleed(c: Canvas, content: StoryContent, cover: Bitmap?, accent: Int, deep: Int, fonts: StoryFonts) {
        if (cover != null) {
            val s = maxOf(W / cover.width.toFloat(), H / cover.height.toFloat())
            c.drawBitmap(
                cover,
                Matrix().apply {
                    setScale(s, s)
                    postTranslate((W - cover.width * s) / 2f, (H - cover.height * s) / 2f)
                },
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        } else {
            backdrop(c, null, accent, deep)
        }
        Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, H.toFloat(),
                intArrayOf(alpha(Color.BLACK, 120), Color.TRANSPARENT, alpha(deep, 140), alpha(Color.BLACK, 245)),
                floatArrayOf(0f, 0.28f, 0.55f, 0.82f),
                Shader.TileMode.CLAMP,
            )
        }.let { c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), it) }
        grainAndVignette(c)
        val left = 96f
        val width = (W - left * 2).toInt()
        label(c, content.label, left, 236f, fonts, Paint.Align.LEFT)
        var y = 1180f
        y += text(c, content.title, left, y, width, 2, fonts.bold, 104f, Color.WHITE, tracking = -0.025f) + 20f
        y += text(c, content.subtitle, left, y, width, 1, fonts.regular, 52f, alpha(Color.WHITE, 220))
        content.detail?.let { text(c, it, left, y + 12f, width, 1, fonts.regular, 36f, alpha(Color.WHITE, 150)) }
    }

    // ---- pieces ---------------------------------------------------------------------------------

    /** Blurred cover colours + a tint of its own colour fading to near-black + grain + vignette. */
    private fun backdrop(c: Canvas, cover: Bitmap?, accent: Int, deep: Int, stronger: Boolean = false) {
        if (cover != null) blurredCover(c, cover) else c.drawColor(deep)
        Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, H.toFloat(),
                intArrayOf(
                    alpha(ColorUtils.blendARGB(accent, Color.BLACK, 0.3f), if (stronger) 170 else 130),
                    alpha(ColorUtils.blendARGB(deep, Color.BLACK, 0.45f), if (stronger) 215 else 195),
                    alpha(Color.BLACK, 235),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }.let { c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), it) }
        grainAndVignette(c)
    }

    private fun grainAndVignette(c: Canvas) {
        Paint().apply {
            shader = RadialGradient(
                W / 2f, H * 0.42f, H * 0.75f,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, alpha(Color.BLACK, 120)),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }.let { c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), it) }
        Paint().apply {
            shader = BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }.let { c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), it) }
    }

    /** Fine film grain: a small tile of random light and dark specks at very low alpha. */
    private val grain: Bitmap by lazy {
        val n = 192
        val rnd = Random(7)
        val px = IntArray(n * n) {
            val v = rnd.nextInt(256)
            Color.argb(rnd.nextInt(10, 26), v, v, v)
        }
        createBitmap(n, n).apply { setPixels(px, 0, n, 0, 0, n, n) }
    }

    private fun coverWithGlow(c: Canvas, cover: Bitmap?, rect: RectF, radius: Float, accent: Int, glow: Boolean = true) {
        if (glow) {
            val inset = rect.width() * 0.04f
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = alpha(ColorUtils.blendARGB(accent, Color.BLACK, 0.15f), 160)
                maskFilter = BlurMaskFilter(rect.width() * 0.12f, BlurMaskFilter.Blur.NORMAL)
            }.let { c.drawRoundRect(RectF(rect).apply { offset(0f, rect.height() * 0.05f); inset(inset, inset) }, radius, radius, it) }
        }
        if (cover != null) {
            val size = rect.width()
            val shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    val s = maxOf(size / cover.width, size / cover.height)
                    setScale(s, s)
                    postTranslate(rect.left - (cover.width * s - size) / 2f, rect.top - (cover.height * s - size) / 2f)
                })
            }
            c.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
        } else {
            c.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ColorUtils.blendARGB(accent, Color.BLACK, 0.4f) })
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = alpha(Color.WHITE, 120)
                textSize = rect.width() * 0.33f
                textAlign = Paint.Align.CENTER
            }.let { c.drawText("♪", rect.centerX(), rect.centerY() + rect.width() * 0.11f, it) }
        }
    }

    /** Small spaced-out caps label. */
    private fun label(c: Canvas, text: String, x: Float, baseline: Float, fonts: StoryFonts, align: Paint.Align) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = alpha(Color.WHITE, 165)
            textSize = 28f
            letterSpacing = 0.28f
            typeface = fonts.bold
            textAlign = align
        }.let { c.drawText(text, x, baseline, it) }
    }

    /** "1:12 ━━━━●──── 3:36", centred. */
    private fun progressRow(c: Canvas, content: StoryContent, top: Float, fonts: StoryFonts) {
        val barLeft = 250f
        val barRight = W - 250f
        val y = top + 18f
        val f = (content.positionMs.toFloat() / content.durationMs).coerceIn(0f, 1f)
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alpha(Color.WHITE, 60); strokeWidth = 8f; strokeCap = Paint.Cap.ROUND }
        val fill = Paint(track).apply { color = alpha(Color.WHITE, 225) }
        c.drawLine(barLeft, y, barRight, y, track)
        val knob = barLeft + (barRight - barLeft) * f
        c.drawLine(barLeft, y, knob, y, fill)
        c.drawCircle(knob, y, 13f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        val times = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alpha(Color.WHITE, 160); textSize = 30f; typeface = fonts.regular }
        times.textAlign = Paint.Align.RIGHT
        c.drawText(formatTime(content.positionMs), barLeft - 30f, y + 11f, times)
        times.textAlign = Paint.Align.LEFT
        c.drawText(formatTime(content.durationMs), barRight + 30f, y + 11f, times)
    }

    private fun formatTime(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun alpha(color: Int, a: Int) = ColorUtils.setAlphaComponent(color, a)

    // ---- text -----------------------------------------------------------------------------------

    private fun layoutFor(
        text: String, width: Int, typeface: Typeface, size: Float, color: Int, maxLines: Int,
        center: Boolean = false, tracking: Float = 0f,
    ): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            this.typeface = typeface
            letterSpacing = tracking
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(if (center) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.05f)
            .build()
    }

    /** Draws text at (x, top) and returns its height. */
    private fun text(
        c: Canvas, text: String, x: Float, top: Float, width: Int, maxLines: Int,
        typeface: Typeface, size: Float, color: Int, center: Boolean = false, tracking: Float = 0f,
    ): Float {
        if (text.isBlank()) return 0f
        val layout = layoutFor(text, width, typeface, size, color, maxLines, center, tracking)
        c.save()
        c.translate(x, top)
        layout.draw(c)
        c.restore()
        return layout.height.toFloat()
    }

    // ---- cover + backdrop -----------------------------------------------------------------------

    private suspend fun loadCover(context: Context, art: SongArt): Bitmap? {
        val request = ImageRequest.Builder(context).data(art.copy(sizePx = 1080)).allowHardware(false).build()
        return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    /**
     * A soft wash of the cover's colours: centre-crop it into a tiny 9:16 bitmap, box-blur that a few
     * times (cheap at this size), then stretch it over the card with filtering. Plain downscale and
     * upscale left visible bands at the cover's edges.
     */
    private fun blurredCover(canvas: Canvas, cover: Bitmap) {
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
                    val col = src[at(line, k.coerceIn(0, len - 1))]
                    r += (col shr 16) and 0xFF; g += (col shr 8) and 0xFF; b += col and 0xFF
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

    // ---- sharing --------------------------------------------------------------------------------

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

    /** Any app (WhatsApp, Telegram, Files…). */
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
}
