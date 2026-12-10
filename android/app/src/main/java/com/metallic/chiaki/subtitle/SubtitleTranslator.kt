// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.subtitle

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

/**
 * İngilizce metni telefonda (internetsiz) Türkçeye çevirir.
 * Dil modeli ilk kullanımda bir kez indirilir (~30 MB), sonra hep telefonda kalır.
 * Aynı satırı tekrar çevirmemek için son çevirileri hatırlar.
 */
class SubtitleTranslator
{
	companion object
	{
		private const val CACHE_SIZE = 200
	}

	sealed class State
	{
		object Downloading : State()
		object Ready : State()
		object Failed : State()
	}

	private val translator = Translation.getClient(
		TranslatorOptions.Builder()
			.setSourceLanguage(TranslateLanguage.ENGLISH)
			.setTargetLanguage(TranslateLanguage.TURKISH)
			.build()
	)

	// Erişim sırasına göre tutulan küçük önbellek; en eski girdi önce silinir
	private val cache = object : LinkedHashMap<String, String>(CACHE_SIZE, 0.75f, true)
	{
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > CACHE_SIZE
	}

	var state: State = State.Downloading
		private set

	/** Dil modelinin telefonda olduğundan emin olur; yoksa indirir. */
	fun prepare(onState: (State) -> Unit)
	{
		state = State.Downloading
		onState(state)
		translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
			.addOnSuccessListener {
				state = State.Ready
				onState(state)
			}
			.addOnFailureListener {
				state = State.Failed
				onState(state)
			}
	}

	/** Çeviriyi [onResult] ile verir. Model hazır değilse veya çeviri olmazsa çağrılmaz. */
	fun translate(text: String, onResult: (String) -> Unit)
	{
		if(state != State.Ready)
			return
		cache[text]?.let {
			onResult(it)
			return
		}
		translator.translate(text)
			.addOnSuccessListener { translated ->
				cache[text] = translated
				onResult(translated)
			}
			// Çevrilemezse aslını göster; diğer parçalar beklemede kalmasın
			.addOnFailureListener { onResult(text) }
	}

	fun close()
	{
		translator.close()
	}
}
