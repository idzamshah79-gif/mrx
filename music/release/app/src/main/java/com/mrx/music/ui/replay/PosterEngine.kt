package com.mrx.music.ui.replay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.mrx.music.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.util.Locale

/**
 * Pure policy and Canvas bitmap renderer for MRX Poster Studio.
 * Reuses [cacheForSharing], [saveToGallery], and [sendIntent] in [ReplayShareSheet].
 */
object PosterPolicy {
    const val MAX_TRACKS = 5
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 3f
    const val MIN_SCALE = 0.72f
    const val MAX_SCALE = 1.18f

    enum class Aspect(val label: String, val widthPx: Int, val heightPx: Int) {
        STORY_9_16("Story 9:16", 1080, 1920),
        FEED_4_5("Feed 4:5", 1080, 1350),
        SQUARE_1_1("Square 1:1", 1080, 1080),
    }

    enum class GlassLayout(val label: String) {
        FLOATING_CARDS("Floating Cards"),
        BOTTOM_DOCK("Bottom Dock"),
        FLOATING_PILL("Floating Pill"),
        EDITORIAL_TOP("Editorial Top"),
        COMPACT_BADGE("Compact Card"),
    }

    enum class BackdropTone(val label: String, val cardBgArgb: Int, val rimArgb: Int, val primaryTextArgb: Int, val mutedTextArgb: Int) {
        OBSIDIAN_GLASS("Obsidian Glass", 0xBA141418.toInt(), 0x42FFFFFF, 0xFFF7F7FA.toInt(), 0xFFB8B8C2.toInt()),
        LIQUID_LIGHT("Liquid Light", 0xCCF7F8FB.toInt(), 0x80FFFFFF.toInt(), 0xFF141417.toInt(), 0xFF56565C.toInt()),
        WARM_FROST("Warm Sunset", 0xB82A1619.toInt(), 0x4DFFE4E6, 0xFFFFF5F6.toInt(), 0xFFD9B6BA.toInt()),
        CRIMSON_TINT("MRX Crimson", 0xC433080F.toInt(), 0x59FA586A, 0xFFFFFFFF.toInt(), 0xFFF4B6BE.toInt()),
    }

    data class StudioState(
        val songs: List<Song> = emptyList(),
        val customHeadline: String = "",
        val aspect: Aspect = Aspect.STORY_9_16,
        val layout: GlassLayout = GlassLayout.FLOATING_CARDS,
        val backdrop: BackdropTone = BackdropTone.OBSIDIAN_GLASS,
        val zoom: Float = 1f,
        val panX: Float = 0f,
        val panY: Float = 0f,
        val cardScale: Float = 1f,
        val cardOffsetX: Float = 0f,
        val cardOffsetY: Float = 0f,
        val showIndexNumbers: Boolean = true,
        val showArtistLine: Boolean = true,
    )

    fun enforceMaxTracks(songs: List<Song>): List<Song> = songs.distinctBy { it.videoId }.take(MAX_TRACKS)

    fun hasExportableSelection(songs: List<Song>): Boolean = songs.size in 1..MAX_TRACKS

    fun moveTrack(songs: List<Song>, fromIndex: Int, toIndex: Int): List<Song> {
        if (fromIndex !in songs.indices || toIndex !in songs.indices || fromIndex == toIndex) return songs
        val mutable = songs.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        return mutable
    }

    fun clampZoom(zoom: Float): Float = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

    fun clampPan(pan: Float): Float = pan.coerceIn(-1f, 1f)

    fun clampCardScale(scale: Float): Float = scale.coerceIn(MIN_SCALE, MAX_SCALE)

    fun clampCardOffset(offset: Float): Float = offset.coerceIn(-0.45f, 0.45f)
}

class PosterUndoStack(initial: PosterPolicy.StudioState) {
    private val undo = ArrayDeque<PosterPolicy.StudioState>()
    private val redo = ArrayDeque<PosterPolicy.StudioState>()
    var current: PosterPolicy.StudioState = initial
        private set

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()

    fun push(next: PosterPolicy.StudioState) {
        if (next == current) return
        undo.addLast(current)
        if (undo.size > 30) undo.removeFirst()
        redo.clear()
        current = next
    }

    fun undo(): PosterPolicy.StudioState? {
        val previous = undo.removeLastOrNull() ?: return null
        redo.addLast(current)
        current = previous
        return current
    }

    fun redo(): PosterPolicy.StudioState? {
        val restored = redo.removeLastOrNull() ?: return null
        undo.addLast(current)
        current = restored
        return current
    }
}

object PosterBitmapRenderer {

    fun render(
        state: PosterPolicy.StudioState,
        photoBitmap: Bitmap?,
        artworkByVideoId: Map<String, Bitmap>,
    ): Bitmap {
        val w = state.aspect.widthPx
        val h = state.aspect.heightPx
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        drawBackground(canvas, w.toFloat(), h.toFloat(), photoBitmap, state)
        drawGlassCard(canvas, w.toFloat(), h.toFloat(), state, artworkByVideoId)
        return out
    }

    private fun drawBackground(
        canvas: Canvas,
        w: Float,
        h: Float,
        photo: Bitmap?,
        state: PosterPolicy.StudioState,
    ) {
        if (photo != null && !photo.isRecycled) {
            val bw = photo.width.toFloat().coerceAtLeast(1f)
            val bh = photo.height.toFloat().coerceAtLeast(1f)
            val baseScale = maxOf(w / bw, h / bh) * PosterPolicy.clampZoom(state.zoom)
            val drawW = bw * baseScale
            val drawH = bh * baseScale
            val extraX = ((drawW - w) / 2f).coerceAtLeast(0f)
            val extraY = ((drawH - h) / 2f).coerceAtLeast(0f)
            val left = (w - drawW) / 2f + PosterPolicy.clampPan(state.panX) * extraX
            val top = (h - drawH) / 2f + PosterPolicy.clampPan(state.panY) * extraY
            val matrix = Matrix().apply {
                setScale(baseScale, baseScale)
                postTranslate(left, top)
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(photo, matrix, paint)
        } else {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(0xFF1A070D.toInt(), 0xFF10131C.toInt(), 0xFF0A0A0C.toInt()),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, w, h, bgPaint)
        }

        // Gentle bottom gradient scrim so typography and glass edge remain legible over bright photos.
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h * 0.4f, 0f, h,
                intArrayOf(Color.TRANSPARENT, 0x80000000.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
    }

    private fun drawGlassCard(
        canvas: Canvas,
        w: Float,
        h: Float,
        state: PosterPolicy.StudioState,
        artworkByVideoId: Map<String, Bitmap>,
    ) {
        val tracks = PosterPolicy.enforceMaxTracks(state.songs)
        if (state.layout == PosterPolicy.GlassLayout.FLOATING_CARDS && tracks.isNotEmpty()) {
            drawFloatingCardsAroundHero(canvas, w, h, state, tracks, artworkByVideoId)
            return
        }

        val tone = state.backdrop
        val scale = PosterPolicy.clampCardScale(state.cardScale)
        val margin = w * 0.065f
        val maxCardW = (w - margin * 2f) * scale.coerceAtMost(1f)
        val rowHeight = if (tracks.size <= 1) 144f * scale else 96f * scale
        val headerHeight = if (state.customHeadline.isNotBlank()) 66f * scale else 40f * scale
        val footerHeight = 46f * scale
        val pad = 34f * scale
        val cardH = (pad * 2f + headerHeight + maxOf(1, tracks.size) * rowHeight + footerHeight)
            .coerceAtMost(h * 0.78f)
        val baseLeft = (w - maxCardW) / 2f
        val baseTop = when (state.layout) {
            PosterPolicy.GlassLayout.EDITORIAL_TOP -> h * 0.08f
            PosterPolicy.GlassLayout.FLOATING_PILL,
            PosterPolicy.GlassLayout.FLOATING_CARDS -> (h - cardH) * 0.56f
            PosterPolicy.GlassLayout.BOTTOM_DOCK -> h - cardH - h * 0.065f
            PosterPolicy.GlassLayout.COMPACT_BADGE -> h - cardH - h * 0.09f
        }
        val left = (baseLeft + PosterPolicy.clampCardOffset(state.cardOffsetX) * w).coerceIn(24f, (w - maxCardW - 24f).coerceAtLeast(24f))
        val top = (baseTop + PosterPolicy.clampCardOffset(state.cardOffsetY) * h).coerceIn(36f, (h - cardH - 36f).coerceAtLeast(36f))
        val rect = RectF(left, top, left + maxCardW, top + cardH)
        val corner = if (state.layout == PosterPolicy.GlassLayout.FLOATING_PILL) 48f * scale else 38f * scale

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.cardBgArgb
            style = Paint.Style.FILL
        }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.rimArgb
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        val path = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, rimPaint)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.mutedTextArgb
            textSize = 23f * scale
            letterSpacing = 0.14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.primaryTextArgb
            textSize = (if (tracks.size <= 1) 36f else 28f) * scale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val artistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.mutedTextArgb
            textSize = (if (tracks.size <= 1) 26f else 22f) * scale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }

        val innerLeft = rect.left + pad
        var y = rect.top + pad + 20f * scale
        val headerLabel = state.customHeadline.ifBlank {
            if (tracks.size <= 1) "NOW SPINNING" else "MRX MIX · ${tracks.size} TRACKS"
        }.uppercase(Locale.ROOT)
        canvas.drawText(ellipsize(headerLabel, labelPaint, maxCardW - pad * 2f), innerLeft, y, labelPaint)
        y += headerHeight - 14f * scale

        if (tracks.isEmpty()) {
            canvas.drawText("Select 1–5 songs for your poster", innerLeft, y + 36f * scale, titlePaint)
        } else {
            val artSize = if (tracks.size <= 1) 104f * scale else 66f * scale
            tracks.forEachIndexed { idx, song ->
                val artRect = RectF(innerLeft, y, innerLeft + artSize, y + artSize)
                val artClip = Path().apply { addRoundRect(artRect, 14f * scale, 14f * scale, Path.Direction.CW) }
                val bmp = artworkByVideoId[song.videoId]
                canvas.save()
                canvas.clipPath(artClip)
                if (bmp != null && !bmp.isRecycled) {
                    canvas.drawBitmap(bmp, null, artRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                } else {
                    val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FA586A }
                    canvas.drawRect(artRect, placeholderPaint)
                }
                canvas.restore()

                val textLeft = artRect.right + 20f * scale
                val availW = (rect.right - pad - textLeft).coerceAtLeast(80f)
                val prefix = if (state.showIndexNumbers && tracks.size > 1) "${idx + 1}. " else ""
                val titleBaseline = y + artSize * (if (state.showArtistLine) 0.44f else 0.60f)
                canvas.drawText(ellipsize(prefix + song.title, titlePaint, availW), textLeft, titleBaseline, titlePaint)
                if (state.showArtistLine && song.artist.isNotBlank()) {
                    canvas.drawText(
                        ellipsize(song.artist, artistPaint, availW),
                        textLeft,
                        titleBaseline + 32f * scale,
                        artistPaint,
                    )
                }
                y += rowHeight
            }
        }

        val footerY = rect.bottom - pad * 0.72f
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFA586A.toInt()
            textSize = 21f * scale
            letterSpacing = 0.18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("MRX MUSIC STUDIO", innerLeft, footerY, brandPaint)
    }

    private fun drawFloatingCardsAroundHero(
        canvas: Canvas,
        w: Float,
        h: Float,
        state: PosterPolicy.StudioState,
        tracks: List<Song>,
        artworkByVideoId: Map<String, Bitmap>,
    ) {
        val tone = state.backdrop
        val scale = PosterPolicy.clampCardScale(state.cardScale)
        val count = tracks.size.coerceIn(1, PosterPolicy.MAX_TRACKS)
        val cardW = ((if (count == 1) 660f else 480f) * scale).coerceAtMost(w - 64f)
        val cardH = (106f * scale)
        val padX = 48f
        val dx = PosterPolicy.clampCardOffset(state.cardOffsetX) * w
        val dy = PosterPolicy.clampCardOffset(state.cardOffsetY) * h

        val positions: List<Pair<Float, Float>> = when (count) {
            1 -> listOf((w - cardW) / 2f to h - cardH - 92f)
            2 -> listOf(
                padX to h * 0.14f,
                (w - cardW - padX) to (h - cardH - 92f),
            )
            3 -> listOf(
                padX to h * 0.12f,
                (w - cardW - padX) to h * 0.52f,
                padX to (h - cardH - 86f),
            )
            4 -> listOf(
                padX to h * 0.10f,
                (w - cardW - padX) to h * 0.24f,
                padX to (h - cardH * 2f - 118f),
                (w - cardW - padX) to (h - cardH - 82f),
            )
            else -> listOf(
                padX to h * 0.09f,
                (w - cardW - padX) to h * 0.22f,
                padX to h * 0.50f,
                (w - cardW - padX) to (h - cardH * 2f - 118f),
                padX to (h - cardH - 82f),
            )
        }

        if (state.customHeadline.isNotBlank()) {
            val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFF7F7FA.toInt()
                textSize = 28f * scale
                letterSpacing = 0.12f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText(
                ellipsize(state.customHeadline.uppercase(Locale.ROOT), headPaint, w - 96f),
                48f,
                68f,
                headPaint,
            )
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.cardBgArgb
            style = Paint.Style.FILL
        }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.rimArgb
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.primaryTextArgb
            textSize = 24f * scale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val artistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.mutedTextArgb
            textSize = 19f * scale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val trackBarBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF }
        val trackBarFg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFA233B.toInt() }

        tracks.forEachIndexed { idx, song ->
            val (rawX, rawY) = positions[idx]
            val x = (rawX + dx).coerceIn(24f, (w - cardW - 24f).coerceAtLeast(24f))
            val y = (rawY + dy).coerceIn(48f, (h - cardH - 36f).coerceAtLeast(48f))
            val rect = RectF(x, y, x + cardW, y + cardH)
            val corner = 26f * scale
            val path = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }
            canvas.drawPath(path, fillPaint)
            canvas.drawPath(path, rimPaint)

            val artSize = cardH - 24f
            val artRect = RectF(x + 12f, y + 12f, x + 12f + artSize, y + 12f + artSize)
            val artClip = Path().apply { addRoundRect(artRect, 14f * scale, 14f * scale, Path.Direction.CW) }
            val bmp = artworkByVideoId[song.videoId]
            canvas.save()
            canvas.clipPath(artClip)
            if (bmp != null && !bmp.isRecycled) {
                canvas.drawBitmap(bmp, null, artRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            } else {
                canvas.drawRect(artRect, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFA233B.toInt() })
            }
            canvas.restore()

            val textLeft = artRect.right + 16f
            val availW = (rect.right - 20f - textLeft).coerceAtLeast(60f)
            val prefix = if (state.showIndexNumbers && count > 1) "${idx + 1}. " else ""
            canvas.drawText(
                ellipsize(prefix + song.title, titlePaint, availW),
                textLeft,
                y + cardH * 0.42f,
                titlePaint,
            )
            if (state.showArtistLine && song.artist.isNotBlank()) {
                canvas.drawText(
                    ellipsize(song.artist, artistPaint, availW),
                    textLeft,
                    y + cardH * 0.67f,
                    artistPaint,
                )
            }
            val barTop = y + cardH - 14f
            canvas.drawRoundRect(RectF(textLeft, barTop, textLeft + availW, barTop + 3.5f), 2f, 2f, trackBarBg)
            canvas.drawRoundRect(RectF(textLeft, barTop, textLeft + availW * 0.45f, barTop + 3.5f), 2f, 2f, trackBarFg)
        }
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text, 0, end) + paint.measureText("…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }

    suspend fun saveJpegToGallery(
        context: Context,
        bitmap: Bitmap,
        label: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val name = "mrx-poster-${label.replace(' ', '-').lowercase(Locale.ROOT)}.jpg"
        runCatching {
            val values = android.content.ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MRX Music")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri: Uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext false
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            true
        }.getOrDefault(false)
    }
}
