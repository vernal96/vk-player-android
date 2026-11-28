package dev.vernal.vkplayer.web

import android.content.Context
import android.os.SystemClock
import android.webkit.CookieManager
import dev.vernal.vkplayer.auth.VK_ACCOUNT_HOSTS
import dev.vernal.vkplayer.auth.VkWebLoginIdentity
import dev.vernal.vkplayer.auth.vkAccountOrigin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Read-only website contracts. Signed playback URLs belong to the separate stream resolver. */
interface VkWebsiteApi {
	suspend fun identity(refresh: Boolean = false): String
	suspend fun ajax(account: String, action: String, parameters: Map<String, String>): JSONArray
	suspend fun api(account: String, method: String, parameters: Map<String, String>): Any
}

/** WebView bootstraps the existing login only; catalog pages are fetched and decoded by OkHttp. */
class VkWebsiteClient(context: Context) : VkWebsiteApi {
	private val bootstrap = VkWebSession(context, playback = false)
	private val videoBootstrap = VkWebSession(context, playback = false)
	private val mutex = Mutex()
	private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
		.callTimeout(30, TimeUnit.SECONDS).build()
	private var cached: Credentials? = null
	private var videoCached: Credentials? = null
	private var accountOrigin: String? = null
	@Volatile private var generation = 0
	// Deliberately not a data class: tokens must never appear in generated toString()/logs.
	private class Credentials(val account: String, val origin: String, val apiDomain: String,
		val agent: String, val token: String, val generation: Int, val clientId: String?, val created: Long = SystemClock.elapsedRealtime())

	fun reset() {
		generation++
		cached = null
		videoCached = null
		accountOrigin = null
		bootstrap.reset()
		videoBootstrap.reset()
	}

	internal fun acceptLogin(identity: VkWebLoginIdentity) {
		val origin = vkAccountOrigin(identity.origin) ?: throw VkWebException("SESSION_UNAVAILABLE")
		require(identity.accountId.matches(Regex("[1-9][0-9]*")))
		reset()
		accountOrigin = origin
		cached = Credentials(identity.accountId, origin, "", identity.userAgent, "", generation, null)
	}

	private fun accountPage() = "${accountOrigin ?: "https://vk.com"}/feed"

	private suspend fun credentials(token: Boolean, refresh: Boolean = false, video: Boolean = false): Credentials = mutex.withLock {
		(if (video) videoCached else cached)?.takeIf { !refresh && it.generation == generation && SystemClock.elapsedRealtime() - it.created < 240_000 &&
			(!token || it.token.isNotBlank()) }?.let { return@withLock it }
		val operation = generation
		val session = if (video) videoBootstrap else bootstrap
		val originUrl = if (video) "https://vkvideo.ru/" else accountPage()
		session.use(originUrl, reload = refresh) { view ->
			repeat(120) {
				val ready = VkWebSession.evaluate(view, "!!window.vk && typeof vk.id !== 'undefined'" +
					if (token) " && !!window.vkApi && typeof vkApi.login === 'function'" else "")
				if (ready == "true") {
					val data = session.promise(view, """(async function() {
						const id = Number(window.vk.id);
						if (!Number.isSafeInteger(id) || id < 0 || (!$video && id === 0)) throw Error('LOGIN_REQUIRED');
						let token = '';
						if ($token && id > 0) {
							const published = vk.webToken;
							const fresh = published?.access_token && !published.is_anonym &&
								Number(published.expired_at) > Date.now() / 1000 + 30;
							const auth = fresh ? published : await window.vkApi.login('web_token', {},
								$video ? {domain:location.hostname, path:'al_video.php', appId:52461373} : {});
							if (!auth?.access_token) throw Error('API_SESSION_UNAVAILABLE');
							if (Number(auth.user_id) > 0 && Number(auth.user_id) !== id) throw Error('ACCOUNT_CHANGED');
							token = auth.access_token;
						}
						if (Number(window.vk.id) !== id) throw Error('ACCOUNT_CHANGED');
						return {id:String(id), origin:location.origin, apiDomain:vk.apiConfigDomains?.apiDomain || '', token:token};
					})()""")
					if (operation != generation) throw VkWebException("ACCOUNT_CHANGED")
					val origin = data.getString("origin").toHttpUrl()
					if (!origin.isHttps || origin.port != 443 || origin.host !in (if (video) VIDEO_ORIGINS else VK_ACCOUNT_HOSTS))
						throw VkWebException("SESSION_UNAVAILABLE")
					val domain = data.getString("apiDomain")
					if (token && domain !in (if (video) VIDEO_API_DOMAINS else VK_API_DOMAINS)) throw VkWebException("SESSION_UNAVAILABLE")
					return@use Credentials(data.getString("id"), origin.toString().trimEnd('/'), domain,
						view.settings.userAgentString, data.getString("token"), operation, if (video) "52461373" else null)
						.also { if (video) videoCached = it else cached = it }
				}
				delay(150)
			}
			throw VkWebException("SESSION_UNAVAILABLE")
		}
	}

	override suspend fun identity(refresh: Boolean): String = credentials(false, refresh).account

	private suspend fun <T> authenticated(account: String, token: Boolean, request: suspend (Credentials) -> T): T {
		repeat(2) { attempt ->
			val auth = credentials(token, refresh = attempt > 0)
			if (auth.account != account) throw VkWebException("ACCOUNT_CHANGED")
			try { return request(auth) }
			catch (e: VkWebException) { if (e.code != "LOGIN_REQUIRED" || attempt > 0) throw e }
		}
		throw VkWebException("LOGIN_REQUIRED")
	}

	override suspend fun ajax(account: String, action: String, parameters: Map<String, String>): JSONArray =
		authenticated(account, false) { auth ->
			require(action in setOf("load_section", "owner_playlists"))
			// The mobile VK page can confirm login, but it doesn't serve al_audio.php.
			val origin = desktopVkAjaxOrigin(auth.origin)
			parseAjaxResponse(post(auth, "$origin/al_audio.php", parameters + mapOf("act" to action, "al" to "1"), origin))
		}

	override suspend fun api(account: String, method: String, parameters: Map<String, String>): Any {
		require(method in setOf("users.get", "catalog.getVideoSearchWeb2", "catalog.getSection"))
		val video = method.startsWith("catalog.")
		if (!video && credentials(false).account != account) throw VkWebException("ACCOUNT_CHANGED")
		val operation = generation
		try {
			val auth = credentials(true, video = video)
			if (auth.account != account && !(video && auth.account == "0")) throw VkWebException("ACCOUNT_CHANGED")
			if (auth.token.isNotBlank()) {
				val endpoint = "https://${auth.apiDomain}/method/$method".toHttpUrl().newBuilder()
					.addQueryParameter("v", "5.289")
					.apply { auth.clientId?.let { addQueryParameter("client_id", it) } }.build()
				return parseWebsiteApiResponse(post(auth, endpoint.toString(), parameters + ("access_token" to auth.token)))
			}
		} catch (e: VkWebException) {
			// The site can switch API hosts/authorization modes by feature flag.
			if (e.code !in setOf("LOGIN_REQUIRED", "API_SESSION_UNAVAILABLE", "SESSION_UNAVAILABLE", "API_3",
					"API_7", "API_15", "API_27", "API_28", "API_1051", "HTTP_403")) throw e
		}
		// Let the website client handle its login and JSON request variants. It
		// also handles anonymous VK Video on sessions without shared sign-in.
		return browserApi(account, method, parameters, video, operation)
	}

	private suspend fun browserApi(account: String, method: String, parameters: Map<String, String>, video: Boolean,
		operation: Int): Any {
		val session = if (video) videoBootstrap else bootstrap
		val url = if (video) "https://vkvideo.ru/" else accountPage()
		return session.use(url) { view ->
			repeat(120) {
				val ready = VkWebSession.evaluate(view, "typeof window.vk?.id !== 'undefined' && typeof window.vkApi?.api === 'function'")
				if (ready == "true") {
					val result = session.promise(view, """(async function() {
						const origin = location.origin;
						const allowed = ${JSONArray(if (video) VIDEO_ORIGINS else VK_ACCOUNT_HOSTS)};
						const expected = ${JSONObject.quote(account)};
						const current = String(Number(window.vk.id));
						if (!allowed.includes(new URL(origin).hostname)) throw Error('SESSION_UNAVAILABLE');
						if (current !== expected && !($video && current === '0')) throw Error('ACCOUNT_CHANGED');
						try {
							const response = await window.vkApi.api(${JSONObject.quote(method)}, ${JSONObject(parameters)});
							if (current !== String(Number(window.vk.id))) throw Error('ACCOUNT_CHANGED');
							return {response:response};
						} catch (error) {
							const code = Number(error?.error?.error_code || error?.error_code);
							if (!Number.isSafeInteger(code)) throw Error(error?.message === 'ACCOUNT_CHANGED' ? 'ACCOUNT_CHANGED' : 'API_SESSION_UNAVAILABLE');
							return {error:{error_code:code}};
						}
					})()""")
					if (operation != generation) throw VkWebException("ACCOUNT_CHANGED")
					return@use parseWebsiteApiResponse(result)
				}
				delay(150)
			}
			throw VkWebException("SESSION_UNAVAILABLE")
		}
	}

	private suspend fun post(auth: Credentials, url: String, parameters: Map<String, String>, origin: String = auth.origin): String {
		val cookies = withContext(Dispatchers.Main.immediate) { CookieManager.getInstance().getCookie(url).orEmpty() }
		val request = Request.Builder().url(url).header("User-Agent", auth.agent)
			.header("Origin", origin).header("Referer", "$origin/")
			.header("X-Requested-With", "XMLHttpRequest").header("Cookie", cookies)
			.post(FormBody.Builder().apply { parameters.forEach { (key, value) -> add(key, value) } }.build()).build()
		val result = withContext(Dispatchers.IO) {
			client.newCall(request).awaitResponse().use { response ->
				if (response.code == 429) throw VkWebException("RATE_LIMITED")
				if (response.code in listOf(301, 302, 303, 307, 308, 401)) throw VkWebException("LOGIN_REQUIRED")
				if (!response.isSuccessful) throw VkWebException("HTTP_${response.code}")
				val body = response.body ?: throw VkWebException("INVALID_RESPONSE")
				if (body.contentLength() > MAX_RESPONSE) throw VkWebException("RESPONSE_TOO_LARGE")
				val bytes = body.source().readByteArrayBounded(MAX_RESPONSE)
				String(bytes, body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8) to response.headers.values("Set-Cookie")
			}
		}
		if (auth.generation != generation) throw VkWebException("ACCOUNT_CHANGED")
		withContext(Dispatchers.Main.immediate) {
			if (auth.generation != generation) throw VkWebException("ACCOUNT_CHANGED")
			result.second.forEach { CookieManager.getInstance().setCookie(url, it) }
		}
		return result.first
	}

	companion object {
		private const val MAX_RESPONSE = 16L * 1024 * 1024
		private val VIDEO_ORIGINS = setOf("vkvideo.ru", "www.vkvideo.ru", "m.vkvideo.ru")
		private val VK_API_DOMAINS = setOf("api.vk.com", "api.vk.ru")
		private val VIDEO_API_DOMAINS = setOf("api.vkvideo.ru")
	}
}

internal fun desktopVkAjaxOrigin(origin: String): String = when (origin) {
	"https://m.vk.com" -> "https://vk.com"
	"https://m.vk.ru" -> "https://vk.ru"
	else -> origin
}

internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
	continuation.invokeOnCancellation { cancel() }
	enqueue(object : Callback {
		override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(e) }
		override fun onResponse(call: Call, response: Response) {
			continuation.resume(response) { _, value, _ -> value.close() }
		}
	})
}

internal fun okio.BufferedSource.readByteArrayBounded(maximum: Long): ByteArray {
	if (request(maximum + 1)) throw VkWebException("RESPONSE_TOO_LARGE")
	return readByteArray()
}

/** The site's AJAX envelope is data, never executable templates/execInline. */
fun parseAjaxResponse(raw: String): JSONArray {
	val data = parseWebsiteJson(raw)
	val payload = data.optJSONArray("payload") ?: throw VkWebException("INVALID_RESPONSE")
	when (payload.optInt(0, -1)) {
		-3, -2, -1, 0 -> return payload.optJSONArray(1) ?: throw VkWebException("INVALID_RESPONSE")
		3 -> throw VkWebException("LOGIN_REQUIRED")
		1, 2, 6, 11, 12, 14, 15 -> throw VkWebException("VERIFICATION_REQUIRED")
		else -> throw VkWebException("AJAX_REJECTED")
	}
}

fun parseWebsiteApiResponse(raw: String): Any = parseWebsiteApiResponse(parseWebsiteJson(raw))

private fun parseWebsiteApiResponse(data: JSONObject): Any {
	data.optJSONObject("error")?.let { error ->
		throw VkWebException(when (val code = error.optInt("error_code")) {
			5 -> "LOGIN_REQUIRED"
			6, 9, 29 -> "RATE_LIMITED"
			14, 17 -> "VERIFICATION_REQUIRED"
			else -> "API_$code"
		})
	}
	return data.opt("response")?.takeUnless { it == JSONObject.NULL } ?: throw VkWebException("INVALID_RESPONSE")
}

private fun parseWebsiteJson(raw: String): JSONObject {
	val clean = raw.trim().removePrefix("<!--").trim()
	if (clean.startsWith("<!DOCTYPE", true) || clean.startsWith("<html", true)) throw VkWebException("SESSION_UNAVAILABLE")
	return try { JSONObject(clean) } catch (_: org.json.JSONException) { throw VkWebException("INVALID_RESPONSE") }
}
