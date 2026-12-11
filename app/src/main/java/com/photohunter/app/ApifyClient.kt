package com.photohunter.app

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.time.Duration

fun readApifyToken(context: Context): String = runCatching {
    val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
    val prefs = EncryptedSharedPreferences.create(context, "photohunter_secrets", key,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    prefs.getString("apify_token", "") ?: ""
}.getOrDefault("")

fun writeApifyToken(context: Context, token: String) {
    runCatching {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        val prefs = EncryptedSharedPreferences.create(context, "photohunter_secrets", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        prefs.edit().putString("apify_token", token).apply()
    }
}

suspend fun searchApifyPhotos(query: String, source: String, token: String): List<Photo> = withContext(Dispatchers.IO) {
    val pair = when (source) {
        "X" -> "first-penguin~x-search-posts-scraper" to JSONObject().put("searchTerms", JSONArray().put(query)).put("sort", "latest").put("maxItemsPerQuery", 25)
        "Instagram" -> "socialscrape~instagram-search-scraper" to JSONObject().put("endpoint", "search.popular").put("query", query)
        "VK" -> "solidrows~vk-posts-scraper" to JSONObject().put("searchQueries", JSONArray().put(query)).put("maxPostsPerSource", 25).put("includeComments", false)
        "Facebook" -> "topapi~facebook-search-posts-scraper" to JSONObject().put("searchQueries", JSONArray().put(query)).put("maxPostsPerQuery", 25)
        "OnlyFans" -> "deepmine~onlyfans-discovery-scraper" to JSONObject().put("searchMode", "query").put("keywords", JSONArray().put(query)).put("maxResults", 25).put("sortBy", "photos")
        "Fansly" -> "bovi~fansly-scraper" to JSONObject().put("action", "search-creators").put("query", query).put("maxResults", 25)
        "Fanvue" -> "automation-lab~fanvue-creator-profiles-scraper" to JSONObject().put("queries", JSONArray().put(query)).put("includeDiscovery", true).put("maxItems", 25)
        else -> error("Источник не настроен")
    }
    val client = OkHttpClient.Builder().callTimeout(Duration.ofSeconds(180)).connectTimeout(Duration.ofSeconds(20)).readTimeout(Duration.ofSeconds(180)).build()
    val body = pair.second.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
    val request = Request.Builder().url("https://api.apify.com/v2/acts/" + pair.first + "/run-sync-get-dataset-items?timeout=150&limit=50&format=json&clean=true&maxItems=30&maxTotalChargeUsd=0.25")
        .header("Authorization", "Bearer " + token).post(body).build()
    client.newCall(request).execute().use { response ->
        val responseText = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
            val message = runCatching { JSONObject(responseText).optJSONObject("error")?.optString("message") }.getOrNull()
            error(message?.takeIf { it.isNotBlank() } ?: ("Apify HTTP " + response.code))
        }
        val rows = JSONArray(responseText)
        val output = mutableListOf<Photo>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            extractImages(row, source, output)
        }
        output.distinctBy { it.thumbnail }.take(45)
    }
}

private fun extractImages(row: JSONObject, source: String, output: MutableList<Photo>) {
    val title = row.optString("text").ifBlank { row.optString("caption") }.ifBlank { row.optString("title") }.ifBlank { row.optString("name") }.ifBlank { source }
    val postUrl = row.optString("postUrl").ifBlank { row.optString("permalink") }.ifBlank { row.optString("post_url") }.ifBlank { row.optString("url") }.ifBlank { row.optString("profileUrl") }
    val urls = linkedSetOf<String>()
    fun add(s: String) {
        val value = s.trim(); val low = value.lowercase()
        if (low.startsWith("https://") && !low.contains(".mp4") && !low.contains(".mov") && !low.contains(".webm") && !low.contains("video")) urls.add(value)
    }
    fun walk(value: Any?, key: String = "") {
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val k = keys.next(); val v = value.opt(k); val n = k.lowercase()
                    if (n.contains("image") || n.contains("photo") || n.contains("picture") || n.contains("thumbnail") || n.contains("avatar") || n.contains("banner") || n.contains("cover") || n.contains("preview") || n.contains("displayurl") || n == "media" || n == "attachments" || ((n == "url" || n == "src" || n == "source") && (key.contains("media") || key.contains("photo") || key.contains("attachment")))) {
                        if (v is String) add(v) else walk(v, k)
                    } else if (v is JSONObject || v is JSONArray) walk(v, k)
                }
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i), key)
            is String -> if (key.isNotBlank()) add(value)
        }
    }
    walk(row)
    for (url in urls) {
        output.add(Photo(title.take(160), url, url, postUrl, "image/*", source, false))
        if (output.size >= 60) return
    }
}
