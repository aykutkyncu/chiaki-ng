// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.subtitle

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View

/** Çevrilmiş bir yazı: [box] oyun görüntüsüne göre 0..1 oranındadır. */
data class TranslatedPiece(val text: String, val box: RectF, val lineCount: Int)

/**
 * Oyun görüntüsünün üstüne, ekrandaki her İngilizce yazının yerine
 * Türkçesini koyu bir kutu içinde çizer. Dokunmaları engellemez.
 */
class TranslationOverlayView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
): View(context, attrs)
{
	companion object
	{
		private const val MIN_TEXT_SP = 9f
		private const val MAX_TEXT_SP = 24f
		/** Türkçe genelde İngilizceden uzun; kutu biraz genişleyebilsin. */
		private const val WIDTH_GROWTH = 1.25f
		private const val PADDING_DP = 3f
		private const val CORNER_DP = 4f
	}

	/** Yazıların çizileceği alan: oyun görüntüsünün bu görünüme göre konumu. */
	var videoView: View? = null

	private var pieces: List<TranslatedPiece> = emptyList()
	private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF101010.toInt() }
	private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
	private val ownLocation = IntArray(2)
	private val videoLocation = IntArray(2)
	private val rect = RectF()

	init
	{
		isClickable = false
		isFocusable = false
	}

	fun show(newPieces: List<TranslatedPiece>)
	{
		pieces = newPieces
		invalidate()
	}

	fun clear() = show(emptyList())

	private fun dp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)
	private fun sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)
		val video = videoView ?: return
		if(pieces.isEmpty() || video.width == 0 || video.height == 0)
			return
		getLocationOnScreen(ownLocation)
		video.getLocationOnScreen(videoLocation)
		val left = (videoLocation[0] - ownLocation[0]).toFloat()
		val top = (videoLocation[1] - ownLocation[1]).toFloat()
		pieces.forEach { drawPiece(canvas, it, left, top, video.width.toFloat(), video.height.toFloat()) }
	}

	private fun drawPiece(canvas: Canvas, piece: TranslatedPiece, left: Float, top: Float, videoWidth: Float, videoHeight: Float)
	{
		val boxWidth = piece.box.width() * videoWidth
		val boxHeight = piece.box.height() * videoHeight
		// Yazı boyu: orijinal satır yüksekliğine yakın
		textPaint.textSize = (boxHeight / piece.lineCount * 0.8f).coerceIn(sp(MIN_TEXT_SP), sp(MAX_TEXT_SP))
		val layoutWidth = (boxWidth * WIDTH_GROWTH).coerceAtMost(videoWidth).toInt().coerceAtLeast(1)
		val layout = StaticLayout.Builder.obtain(piece.text, 0, piece.text.length, textPaint, layoutWidth)
			.setAlignment(Layout.Alignment.ALIGN_CENTER)
			.build()

		// Kutuyu orijinal yazının ortasına hizala, görüntünün dışına taşırma
		val padding = dp(PADDING_DP)
		val centerX = left + piece.box.centerX() * videoWidth
		val centerY = top + piece.box.centerY() * videoHeight
		val drawLeft = (centerX - layoutWidth / 2f).coerceIn(left, left + videoWidth - layoutWidth)
		val drawTop = (centerY - layout.height / 2f).coerceIn(top, (top + videoHeight - layout.height).coerceAtLeast(top))
		// Kutu, İngilizce yazıyı da tamamen örtsün
		val originalLeft = left + piece.box.left * videoWidth
		val originalTop = top + piece.box.top * videoHeight
		rect.set(
			minOf(drawLeft, originalLeft) - padding,
			minOf(drawTop, originalTop) - padding,
			maxOf(drawLeft + layoutWidth, originalLeft + boxWidth) + padding,
			maxOf(drawTop + layout.height, originalTop + boxHeight) + padding)
		canvas.drawRoundRect(rect, dp(CORNER_DP), dp(CORNER_DP), backgroundPaint)
		canvas.save()
		canvas.translate(drawLeft, drawTop)
		layout.draw(canvas)
		canvas.restore()
	}
}
