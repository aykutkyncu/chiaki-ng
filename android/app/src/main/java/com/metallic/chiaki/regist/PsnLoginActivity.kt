// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.regist

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.metallic.chiaki.R
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Sony'nin kendi giriş sayfasını açar. Giriş bitince Sony'nin verdiği tek kullanımlık
 * kodla PSN hesap numarasını (Account ID) alır ve çağıran ekrana geri verir.
 * Kullanıcının şifresi bu uygulamadan geçmez; sadece Sony'nin sayfasına yazılır.
 */
class PsnLoginActivity : AppCompatActivity()
{
	companion object
	{
		const val EXTRA_ACCOUNT_ID = "psn_account_id"

		// chiaki-ng masaüstü sürümüyle aynı Uzaktan Oynatma istemci bilgileri
		private const val CLIENT_ID = "ba495a24-818c-472b-b12d-ff231c1b5745"
		private const val CLIENT_SECRET = "mvaiZkRsAsI1IBkY"
		private const val REDIRECT = "https://remoteplay.dl.playstation.net/remoteplay/redirect"
		private const val SCOPE = "psn:clientapp referenceDataService:countryConfig.read pushNotification:webSocket.desktop.connect sessionManager:remotePlaySession.system.update"
		private const val TOKEN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/token"
		private const val TIMEOUT_MS = 15_000

		private val LOGIN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/authorize" +
			"?service_entity=urn:service-entity:psn&response_type=code&client_id=$CLIENT_ID" +
			"&redirect_uri=$REDIRECT&scope=${enc(SCOPE)}&request_locale=tr_TR&ui=pr" +
			"&service_logo=ps&layout_type=popup&smcid=remoteplay&prompt=always&PlatformPrivacyWs1=minimal"

		private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
	}

	private var isHandled = false

	@SuppressLint("SetJavaScriptEnabled")
	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		title = getString(R.string.action_psn_login)

		// Her girişte temiz başla: önceki oturum çerezleri kalmasın
		CookieManager.getInstance().removeAllCookies(null)

		val webView = WebView(this)
		webView.settings.javaScriptEnabled = true
		webView.settings.domStorageEnabled = true
		webView.webViewClient = object : WebViewClient() {
			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
				checkRedirect(request.url)
		}
		setContentView(webView)
		webView.loadUrl(LOGIN_URL)
	}

	/** Sony giriş bitince yönlendirme adresine gider; kodu oradan alırız. */
	private fun checkRedirect(url: Uri): Boolean
	{
		if(!url.toString().startsWith(REDIRECT))
			return false
		if(isHandled)
			return true
		isHandled = true
		val code = url.getQueryParameter("code")
		if(code.isNullOrEmpty())
		{
			fail()
			return true
		}
		Thread { fetchAccountId(code) }.start()
		return true
	}

	private fun fetchAccountId(code: String)
	{
		val accountId = try
		{
			val body = "grant_type=authorization_code&code=${enc(code)}&scope=${enc(SCOPE)}&redirect_uri=${enc(REDIRECT)}"
			val token = JSONObject(request(TOKEN_URL, body)).getString("access_token")
			val userId = JSONObject(request("$TOKEN_URL/$token", null)).getString("user_id").toLong()
			val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(userId).array()
			Base64.encodeToString(bytes, Base64.NO_WRAP)
		}
		catch(e: Exception)
		{
			null
		}
		runOnUiThread {
			if(accountId == null)
				fail()
			else
			{
				setResult(RESULT_OK, Intent().putExtra(EXTRA_ACCOUNT_ID, accountId))
				finish()
			}
		}
	}

	/** body null ise GET, değilse form POST isteği atar ve yanıt metnini döner. */
	private fun request(url: String, body: String?): String
	{
		val conn = URL(url).openConnection() as HttpURLConnection
		try
		{
			conn.connectTimeout = TIMEOUT_MS
			conn.readTimeout = TIMEOUT_MS
			val basic = Base64.encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray(), Base64.NO_WRAP)
			conn.setRequestProperty("Authorization", "Basic $basic")
			if(body != null)
			{
				conn.requestMethod = "POST"
				conn.doOutput = true
				conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
				conn.outputStream.use { it.write(body.toByteArray()) }
			}
			if(conn.responseCode !in 200..299)
				throw IllegalStateException("HTTP ${conn.responseCode}")
			return conn.inputStream.bufferedReader().use { it.readText() }
		}
		finally
		{
			conn.disconnect()
		}
	}

	private fun fail()
	{
		Toast.makeText(this, R.string.psn_login_failed, Toast.LENGTH_LONG).show()
		finish()
	}
}
