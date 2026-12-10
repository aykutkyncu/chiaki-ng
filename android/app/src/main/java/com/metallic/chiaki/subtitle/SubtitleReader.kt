// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.subtitle

import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** Ekranda bulunan bir yazı parçası. [box] görüntüye göre 0..1 oranındadır. */
data class TextPiece(val text: String, val box: RectF, val lineCount: Int)

/**
 * Oyun görüntüsünün tamamından düzenli aralıkla kare alır, ekrandaki bütün
 * yazıları yerleriyle birlikte telefonda (internetsiz) okur ve değişince
 * [onPieces] ile bildirir. Çevirme ve çizme işi bu sınıfın değil.
 */
class SubtitleReader(
	private val surfaceView: SurfaceView,
	private val onPieces: (List<TextPiece>) -> Unit
)
{
	companion object
	{
		/** Kaç milisaniyede bir kare alınacak. */
		private const val INTERVAL_MS = 300L
		/** Küçültülmüş kare genişliği: okuma için yeterli, hızlı. */
		private const val CAPTURE_WIDTH = 960
		/** En az bu kadar harf içermeyen yazılar (sayılar, simgeler) atlanır. */
		private const val MIN_LETTERS = 3
		/** Yazı bu kadar okuma üst üste görünmezse ekrandan kaldırılır (yanıp sönmesin). */
		private const val EMPTY_READS_TO_CLEAR = 2
		/** Altyazı bu yükseklikten aşağıda başlar (görüntünün alt %30'u). */
		private const val SUBTITLE_TOP = 0.70f
		/** Altyazı ortalıdır: ortası görüntü ortasından en fazla bu oranda sapar. */
		private const val SUBTITLE_MAX_CENTER_OFFSET = 0.15f
	}

	private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
	private val mainHandler = Handler(Looper.getMainLooper())
	private var copyThread: HandlerThread? = null
	private var isRunning = false
	@Volatile private var isBusy = false
	private var lastKey = ""
	private var emptyCount = 0

	fun start()
	{
		if(isRunning)
			return
		isRunning = true
		copyThread = HandlerThread("EkranOkuyucu").also { it.start() }
		mainHandler.post(tick)
	}

	fun stop()
	{
		isRunning = false
		lastKey = ""
		mainHandler.removeCallbacks(tick)
		copyThread?.quitSafely()
		copyThread = null
	}

	private val tick = object : Runnable
	{
		override fun run()
		{
			if(!isRunning)
				return
			captureFrame()
			mainHandler.postDelayed(this, INTERVAL_MS)
		}
	}

	private fun captureFrame()
	{
		val thread = copyThread ?: return
		val surface = surfaceView.holder.surface
		val frame = surfaceView.holder.surfaceFrame
		if(isBusy || surface == null || !surface.isValid || frame.width() <= 0 || frame.height() <= 0)
			return

		// Görüntünün tamamı, oranı korunarak küçültülür
		val height = (frame.height() * CAPTURE_WIDTH.toFloat() / frame.width()).toInt().coerceAtLeast(1)
		val bitmap = Bitmap.createBitmap(CAPTURE_WIDTH, height, Bitmap.Config.ARGB_8888)

		isBusy = true
		try
		{
			PixelCopy.request(surfaceView, bitmap, { result ->
				if(result == PixelCopy.SUCCESS)
					recognize(bitmap)
				else
				{
					bitmap.recycle()
					isBusy = false
				}
			}, Handler(thread.looper))
		}
		catch(e: IllegalArgumentException)
		{
			// Yüzey o an hazır değil; bir sonraki turda tekrar denenir
			bitmap.recycle()
			isBusy = false
		}
	}

	private fun recognize(bitmap: Bitmap)
	{
		val width = bitmap.width.toFloat()
		val height = bitmap.height.toFloat()
		recognizer.process(InputImage.fromBitmap(bitmap, 0))
			.addOnSuccessListener { result ->
				val pieces = result.textBlocks.mapNotNull { block ->
					val box = block.boundingBox ?: return@mapNotNull null
					val text = block.lines.joinToString(" ") { it.text }.replace(Regex("\\s+"), " ").trim()
					if(text.count { it.isLetter() } < MIN_LETTERS || !looksLikeText(text))
						return@mapNotNull null
					val area = RectF(box.left / width, box.top / height, box.right / width, box.bottom / height)
					if(!isSubtitleArea(area) || !text.any { it.isLowerCase() })
						return@mapNotNull null
					TextPiece(
						text,
						area,
						block.lines.size.coerceAtLeast(1))
				}
				handlePieces(pieces)
			}
			.addOnCompleteListener {
				bitmap.recycle()
				isBusy = false
			}
	}

	/**
	 * Sadece altyazı: ekranın alt kısmında ve ortalı yazılar. Görev metni,
	 * menü, tabela, bildirim gibi diğer yazılar çevrilmez.
	 */
	private fun isSubtitleArea(area: RectF) =
		area.top >= SUBTITLE_TOP && Math.abs(area.centerX() - 0.5f) <= SUBTITLE_MAX_CENTER_OFFSET

	/**
	 * Yanlış okunmuş çöp yazıları eler (ör. "D0, Intil", "K0000"): çoğu karakter harf
	 * olmalı ve en az bir düzgün kelime (3+ harf) bulunmalı.
	 */
	private fun looksLikeText(text: String): Boolean
	{
		val visible = text.count { !it.isWhitespace() }
		if(visible == 0 || text.count { it.isLetter() } < visible * 0.75f)
			return false
		val hasRealWord = text.split(' ').any { word ->
			val core = word.trim { !it.isLetterOrDigit() }
			core.length >= 3 && core.all { it.isLetter() || it == '\'' }
		}
		return hasRealWord && text.any { it.lowercaseChar() in "aeiouy" }
	}

	/** Ekrandaki yazılar değiştiyse bildirir (aynı ekran tekrar tekrar çevrilmesin). */
	private fun handlePieces(pieces: List<TextPiece>)
	{
		if(pieces.isEmpty() && ++emptyCount < EMPTY_READS_TO_CLEAR)
			return
		if(pieces.isNotEmpty())
			emptyCount = 0
		val key = pieces.joinToString("|") { it.text }
		if(key == lastKey)
			return
		lastKey = key
		onPieces(pieces)
	}

	fun close()
	{
		stop()
		recognizer.close()
	}
}
