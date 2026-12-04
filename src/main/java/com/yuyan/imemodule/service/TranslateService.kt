package com.yuyan.imemodule.service

import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.behavior.TranslateTargetLang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * 轻量在线翻译服务：微软 Edge 翻译首选，失败时静默降级至百度翻译。
 */
object TranslateService {
    private const val EDGE_TRANSLATE_URL = "https://edge.microsoft.com/translate/translatetext"
    private const val BAIDU_TRANSLATE_URL = "https://fanyi-api.baidu.com/api/trans/vip/translate"
    private const val EDGE_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36 Edg/120.0.0.0"

    private const val CONNECT_TIMEOUT_MS = 4000
    private const val EDGE_READ_TIMEOUT_MS = 4000
    private const val BAIDU_READ_TIMEOUT_MS = 6000
    private const val MAX_CACHE_ENTRIES = 32

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<Pair<String, TranslateTargetLang>, String>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, TranslateTargetLang>, String>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    suspend fun translate(text: String, target: TranslateTargetLang): Result<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Result.success("")
        val cacheKey = trimmed to target
        synchronized(cacheLock) {
            cache[cacheKey]?.let { return Result.success(it) }
        }
        return withContext(Dispatchers.IO) {
            val edgeResult = runCatching { translateWithEdge(trimmed, target) }
            edgeResult.onFailure { if (it is CancellationException) throw it }
            val resultText = edgeResult.getOrElse { edgeErr ->
                val baiduResult = runCatching { translateWithBaidu(trimmed, target) }
                baiduResult.onFailure { baiduErr ->
                    if (baiduErr is CancellationException) throw baiduErr
                    val finalErr = if (baiduErr is CredentialsNotConfiguredException) edgeErr else baiduErr
                    return@withContext Result.failure(finalErr)
                }
                baiduResult.getOrThrow()
            }
            if (resultText.isBlank()) {
                return@withContext Result.failure(IOException("Empty translation result"))
            }
            synchronized(cacheLock) {
                cache[cacheKey] = resultText
            }
            Result.success(resultText)
        }
    }

    private fun translateWithEdge(text: String, target: TranslateTargetLang): String {
        val url = "$EDGE_TRANSLATE_URL?from=&to=${URLEncoder.encode(target.edgeCode, "UTF-8")}&isEnterpriseClient=false"
        val payload = buildJsonArray { add(text) }.toString()
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = EDGE_READ_TIMEOUT_MS
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("User-Agent", EDGE_USER_AGENT)
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val body = readBody(conn, code)
            if (code !in 200..299) {
                throw IOException("Edge translate HTTP $code")
            }
            val root = Json.parseToJsonElement(body)
            val obj = if (root is JsonArray) root[0].jsonObject else root.jsonObject
            val translations = obj["translations"]?.jsonArray
                ?: throw IOException("Edge translate missing translations")
            return translations[0].jsonObject["text"]?.jsonPrimitive?.content.orEmpty().trim()
        } finally {
            conn.disconnect()
        }
    }

    private fun translateWithBaidu(text: String, target: TranslateTargetLang): String {
        val inputPrefs = AppPrefs.getInstance().input
        val appId = inputPrefs.translateBaiduAppId.getValue().trim()
        val secretKey = inputPrefs.translateBaiduSecretKey.getValue().trim()
        if (appId.isEmpty() || secretKey.isEmpty()) {
            throw CredentialsNotConfiguredException()
        }
        val salt = "${System.currentTimeMillis()}${(1000..9999).random()}"
        val sign = md5Hex("$appId$text$salt$secretKey")
        val form = buildString {
            append("q=").append(URLEncoder.encode(text, "UTF-8"))
            append("&from=auto")
            append("&to=").append(URLEncoder.encode(target.baiduCode, "UTF-8"))
            append("&appid=").append(URLEncoder.encode(appId, "UTF-8"))
            append("&salt=").append(salt)
            append("&sign=").append(sign)
        }
        val conn = (URL(BAIDU_TRANSLATE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = BAIDU_READ_TIMEOUT_MS
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        }
        try {
            conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val body = readBody(conn, code)
            if (code !in 200..299) {
                throw IOException("Baidu translate HTTP $code")
            }
            val obj = Json.parseToJsonElement(body).jsonObject
            val errorCode = obj["error_code"]?.jsonPrimitive?.content
            if (!errorCode.isNullOrBlank()) {
                val errorMsg = obj["error_msg"]?.jsonPrimitive?.content.orEmpty()
                throw IOException("Baidu translate error $errorCode: $errorMsg")
            }
            val results = obj["trans_result"]?.jsonArray
                ?: throw IOException("Baidu translate missing trans_result")
            return results.joinToString("\n") { item ->
                item.jsonObject["dst"]?.jsonPrimitive?.content.orEmpty()
            }.trim()
        } finally {
            conn.disconnect()
        }
    }

    private fun readBody(conn: HttpURLConnection, code: Int): String {
        val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
    }

    private fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val v = b.toInt() and 0xFF
                if (v < 0x10) append('0')
                append(v.toString(16))
            }
        }
    }

    private class CredentialsNotConfiguredException : IOException("Baidu translate credentials not configured")
}
