// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.subtitle

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Oyun görüntüsünün alt kısmından düzenli aralıkla kare alır, oradaki yazıyı
 * telefonda (internetsiz) okur ve yeni bir satır bulunca [onText] ile bildirir.
 * Ekranda gösterme işi bu sınıfın değil; sadece okur.
 */
class SubtitleReader(
	private val surfaceView: SurfaceView,
	private val onText: (String) -> Unit
)
{
	companion object
	{
		/** Kaç milisaniyede bir kare alınacak (saniyede ~2 kez). */
		private const val INTERVAL_MS = 500L
		/** Görüntünün alttaki ne kadarlık kısmı taranacak (altyazılar genelde orada). */
		private const val BOTTOM_FRACTION = 0.22f
		/** Altyazılar ortalıdır: satırın ortası görüntü ortasından en fazla bu oranda sapabilir. */
		private const val MAX_CENTER_OFFSET = 0.18f
		/** Küçük ölçekli kare: okuma için yeterli, hızlı. */
		private const val CAPTURE_WIDTH = 1280
		/** Bundan kısa yazılar (tuş simgeleri, sayılar) altyazı sayılmaz. */
		private const val MIN_TEXT_LENGTH = 4
		/** Bu kadar kare üst üste yazı yoksa altyazı bitti sayılır (~1,5 sn). */
		private const val EMPTY_FRAMES_TO_CLEAR = 3
	}

	private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
	private val mainHandler = Handler(Looper.getMainLooper())
	private var copyThread: HandlerThread? = null
	private var isRunning = false
	@Volatile private var isBusy = false
	private var lastText = ""
	private var emptyCount = 0

	fun start()
	{
		if(isRunning)
			return
		isRunning = true
		copyThread = HandlerThread("AltyaziOkuyucu").also { it.start() }
		mainHandler.post(tick)
	}

	fun stop()
	{
		isRunning = false
		lastText = ""
		emptyCount = 0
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
		// PixelCopy koordinatları görünümün değil, yüzeyin (görüntü tamponunun) boyutundadır
		val frame = surfaceView.holder.surfaceFrame
		if(isBusy || surface == null || !surface.isValid || frame.width() <= 0 || frame.height() <= 0)
			return

		// Görüntünün oranını koruyarak küçült, sadece alt bölümü kopyala
		val scale = CAPTURE_WIDTH.toFloat() / frame.width()
		val fullHeight = (frame.height() * scale).toInt()
		val cropHeight = (fullHeight * BOTTOM_FRACTION).toInt().coerceAtLeast(1)
		val bitmap = Bitmap.createBitmap(CAPTURE_WIDTH, cropHeight, Bitmap.Config.ARGB_8888)
		val srcTop = (frame.height() * (1f - BOTTOM_FRACTION)).toInt()
		val srcRect = Rect(0, srcTop, frame.width(), frame.height())

		isBusy = true
		try
		{
			PixelCopy.request(surfaceView, srcRect, bitmap, { result ->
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
		recognizer.process(InputImage.fromBitmap(bitmap, 0))
			.addOnSuccessListener { result ->
				// Satır sonlarını boşluğa çevir: çeviri cümleyi bütün görsün
				val width = bitmap.width
				val text = result.textBlocks
					.flatMap { it.lines }
					.filter { isSubtitleLine(it.text, it.boundingBox, width) }
					.joinToString(" ") { it.text }
					.replace(Regex("\\s+"), " ")
					.trim()
				handleText(text)
			}
			.addOnCompleteListener {
				bitmap.recycle()
				isBusy = false
			}
	}

	/**
	 * Oyundaki tabela, menü, harita yazılarını eler: altyazı satırı ortalıdır
	 * ve küçük harf içerir (tabelalar genelde tamamen BÜYÜK harftir).
	 */
	private fun isSubtitleLine(text: String, box: Rect?, width: Int): Boolean
	{
		if(box == null || !text.any { it.isLowerCase() })
			return false
		val offset = Math.abs(box.exactCenterX() - width / 2f) / width
		return offset <= MAX_CENTER_OFFSET
	}

	/**
	 * Yeni satırı bildirir. Altyazı ekrandan kalkınca (birkaç kare üst üste boş)
	 * boş metin bildirir ki ekrandaki kutu da kalksın.
	 */
	private fun handleText(text: String)
	{
		if(text.length < MIN_TEXT_LENGTH)
		{
			emptyCount++
			if(emptyCount == EMPTY_FRAMES_TO_CLEAR && lastText.isNotEmpty())
			{
				lastText = ""
				onText("")
			}
			return
		}
		emptyCount = 0
		if(text != lastText)
		{
			lastText = text
			onText(text)
		}
	}

	fun close()
	{
		stop()
		recognizer.close()
	}
}
