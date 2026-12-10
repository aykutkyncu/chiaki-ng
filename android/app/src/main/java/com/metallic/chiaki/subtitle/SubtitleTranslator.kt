// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.subtitle

import android.os.Handler
import android.os.Looper
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * İngilizce metni Türkçeye çevirir.
 * İnternet varsa Google Çeviri kullanılır (daha kaliteli); yoksa ya da yanıt
 * gecikirse telefondaki model (internetsiz, ~30 MB, ilk kullanımda bir kez iner).
 * Aynı metni tekrar çevirmemek için son çevirileri hatırlar.
 */
class SubtitleTranslator
{
	companion object
	{
		private const val CACHE_SIZE = 400
		private const val ONLINE_THREADS = 4
		private const val CONNECT_TIMEOUT_MS = 1500
		private const val READ_TIMEOUT_MS = 2000
		private const val ONLINE_URL = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=tr&dt=t&q="
	}

	sealed class State
	{
		object Downloading : State()
		object Ready : State()
		object Failed : State()
	}

	private val offlineTranslator = Translation.getClient(
		TranslatorOptions.Builder()
			.setSourceLanguage(TranslateLanguage.ENGLISH)
			.setTargetLanguage(TranslateLanguage.TURKISH)
			.build()
	)
	private val onlineExecutor = Executors.newFixedThreadPool(ONLINE_THREADS)
	private val mainHandler = Handler(Looper.getMainLooper())

	// Sadece ana iş parçacığında kullanılır; en eski girdi önce silinir
	private val cache = object : LinkedHashMap<String, String>(CACHE_SIZE, 0.75f, true)
	{
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > CACHE_SIZE
	}

	/** Telefondaki (internetsiz) modelin durumu. */
	var state: State = State.Downloading
		private set

	/** Telefondaki modelin hazır olduğundan emin olur; yoksa indirir. */
	fun prepare(onState: (State) -> Unit)
	{
		state = State.Downloading
		onState(state)
		offlineTranslator.downloadModelIfNeeded(DownloadConditions.Builder().build())
			.addOnSuccessListener {
				state = State.Ready
				onState(state)
			}
			.addOnFailureListener {
				state = State.Failed
				onState(state)
			}
	}

	/** Çeviriyi ana iş parçacığında [onResult] ile verir; hiç çevrilemezse metnin aslını verir. */
	fun translate(text: String, onResult: (String) -> Unit)
	{
		cache[text]?.let {
			onResult(it)
			return
		}
		onlineExecutor.execute {
			val online = try { translateOnline(text) } catch(e: Exception) { null }
			mainHandler.post {
				if(online != null)
				{
					cache[text] = online
					onResult(online)
				}
				else
					translateOffline(text, onResult)
			}
		}
	}

	private fun translateOffline(text: String, onResult: (String) -> Unit)
	{
		if(state != State.Ready)
		{
			onResult(text)
			return
		}
		offlineTranslator.translate(text)
			.addOnSuccessListener { translated ->
				cache[text] = translated
				onResult(translated)
			}
			.addOnFailureListener { onResult(text) }
	}

	/** Google Çeviri'nin herkese açık adresi; anahtar gerekmez. Olmazsa null. */
	private fun translateOnline(text: String): String?
	{
		val connection = URL(ONLINE_URL + URLEncoder.encode(text, "UTF-8")).openConnection() as HttpURLConnection
		connection.connectTimeout = CONNECT_TIMEOUT_MS
		connection.readTimeout = READ_TIMEOUT_MS
		try
		{
			if(connection.responseCode != HttpURLConnection.HTTP_OK)
				return null
			val body = connection.inputStream.bufferedReader().use { it.readText() }
			val sentences = JSONArray(body).getJSONArray(0)
			val result = StringBuilder()
			for(i in 0 until sentences.length())
				result.append(sentences.getJSONArray(i).optString(0))
			return result.toString().trim().ifEmpty { null }
		}
		finally
		{
			connection.disconnect()
		}
	}

	fun close()
	{
		onlineExecutor.shutdownNow()
		offlineTranslator.close()
	}
}
