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

suspend fun searchApifyPhotos(query: String, source: String, token: String, mediaMode: String): List<Photo> = withContext(Dispatchers.IO) {
    val pair = when (source) {
        "X" -> "first-penguin~x-search-posts-scraper" to JSONObject().put("searchTerms", JSONArray().put(query)).put("sort", "latest").put("maxItemsPerQuery", 25)
        "Instagram" -> "socialscrape~instagram-search-scraper" to JSONObject().put("endpoint", "search.popular").put("query", query)
        "VK" -> "solidrows~vk-posts-scraper" to JSONObject().put("sources", JSONArray()).put("searchQueries", JSONArray().put(query)).put("maxPostsPerSource", 25).put("maxPostsToScan", 500).put("includeComments", false)
        "Facebook" -> "topapi~facebook-search-posts-scraper" to JSONObject().put("searchQueries", JSONArray().put(query)).put("maxPostsPerQuery", 25)
        "OnlyFans" -> "deepmine~onlyfans-discovery-scraper" to JSONObject().put("searchMode", "query").put("keywords", JSONArray().put(query)).put("maxResults", 25).put("sortBy", "photos")
        "Fansly" -> "bovi~fansly-scraper" to JSONObject().put("action", "search-creators").put("query", query).put("maxResults", 25)
        "Fanvue" -> "automation-lab~fanvue-creator-profiles-scraper" to JSONObject().put("queries", JSONArray().put(query)).put("includeDiscovery", true).put("maxItems", 25)
        else -> error("Источник не настроен")
    }
    val client = OkHttpClient.Builder().callTimeout(Duration.ofSeconds(180)).connectTimeout(Duration.ofSeconds(20)).readTimeout(Duration.ofSeconds(180)).build()
    val body = pair.second.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
    val request = Request.Builder().url("https://api.apify.com/v2/acts/" + pair.first + "/run-sync-get-dataset-items?timeout=150&limit=50&format=json&clean=true&maxItems=30")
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
            extractImages(row, source, mediaMode, output)
        }
        output.distinctBy { it.thumbnail }.take(45)
    }
}

private fun extractImages(row: JSONObject, source: String, mediaMode: String, output: MutableList<Photo>) {
    val title = row.optString("text").ifBlank { row.optString("caption") }.ifBlank { row.optString("title") }.ifBlank { row.optString("name") }.ifBlank { source }
    val postUrl = row.optString("postUrl").ifBlank { row.optString("permalink") }.ifBlank { row.optString("post_url") }.ifBlank { row.optString("url") }.ifBlank { row.optString("profileUrl") }
    if (source == "VK") {
        fun addUrl(url: String, mime: String = "image/jpeg") {
            val clean = url.trim()
            if (clean.startsWith("https://") && !clean.contains(" ")) {
                output.add(Photo(title.take(160), clean, clean, postUrl, mime, source, false))
            }
        }
        fun addPhotoObject(photo: JSONObject) {
            // The actor may return a direct URL or VK's original sizes[] structure.
            val direct = photo.optString("url")
                .ifBlank { photo.optString("src") }
                .ifBlank { photo.optString("photoUrl") }
            if (direct.isNotBlank()) {
                addUrl(direct)
                return
            }
            val sizes = photo.optJSONArray("sizes") ?: photo.optJSONArray("photoSizes")
            if (sizes != null) {
                var bestUrl = ""
                var bestArea = -1L
                for (j in 0 until sizes.length()) {
                    val size = sizes.optJSONObject(j) ?: continue
                    val candidate = size.optString("url").ifBlank { size.optString("src") }
                    val area = size.optLong("width") * size.optLong("height")
                    if (candidate.isNotBlank() && area >= bestArea) {
                        bestArea = area
                        bestUrl = candidate
                    }
                }
                addUrl(bestUrl)
            }
        }

        val photoUrls = row.optJSONArray("photoUrls") ?: row.optJSONArray("images")
        if (mediaMode == "Фото" && photoUrls != null) {
            for (i in 0 until photoUrls.length()) {
                when (val value = photoUrls.opt(i)) {
                    is String -> addUrl(value)
                    is JSONObject -> addPhotoObject(value)
                }
            }
        }

        val attachments = row.optJSONArray("attachments")
        if (attachments != null) {
            for (i in 0 until attachments.length()) {
                val attachment = attachments.optJSONObject(i) ?: continue
                val type = attachment.optString("type").lowercase()
                if (mediaMode == "Фото" && type in setOf("photo", "image")) {
                    val photo = attachment.optJSONObject("photo") ?: attachment
                    addPhotoObject(photo)
                } else if (mediaMode == "Видео" && type in setOf("video", "clip")) {
                    val video = attachment.optJSONObject("video") ?: attachment
                    val videoUrl = video.optString("url")
                        .ifBlank { video.optString("player") }
                        .ifBlank { video.optString("link") }
                    val preview = video.optJSONObject("preview")?.let { findFirstUrl(it) }
                        .orEmpty()
                        .ifBlank { video.optString("previewUrl") }
                    if (videoUrl.startsWith("https://")) {
                        output.add(Photo(
                            video.optString("title").ifBlank { title }.take(160),
                            preview.ifBlank { videoUrl },
                            videoUrl,
                            postUrl.ifBlank { videoUrl },
                            "video/*",
                            source,
                            false
                        ))
                    }
                }
            }
        }

        // Some actor versions put media under copyHistory or repost.original.
        if (mediaMode == "Фото" && output.none { it.source == source && it.pageUrl == postUrl }) {
            val imageUrl = row.optString("imageUrl").ifBlank { row.optString("photo") }
            addUrl(imageUrl)
        }
        return
    }
    val found = linkedMapOf<String, String>()
    fun walk(value: Any?, parentKey: String = "") {
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = value.opt(k)
                    if (v is String) {
                        val low = v.lowercase()
                        val videoContext = parentKey.contains("video") || k.lowercase().contains("video")
                        val imageContext = parentKey.contains("image") || parentKey.contains("photo") || k.lowercase().contains("image") || k.lowercase().contains("photo") || k.lowercase().contains("thumbnail") || k.lowercase().contains("preview")
                        val isVideoUrl = low.contains(".mp4") || low.contains(".mov") || low.contains(".m3u8") || low.contains(".webm")
                        if (mediaMode == "Видео" && (videoContext || isVideoUrl) && v.startsWith("https://") && !low.contains("thumbnail") && !low.contains("preview")) found[v] = "video/*"
                        if (mediaMode == "Фото" && imageContext && !isVideoUrl && v.startsWith("https://")) found[v] = "image/*"
                    } else if (v is JSONObject || v is JSONArray) walk(v, k.lowercase())
                }
            }
            is JSONArray -> for (i in 0 until value.length()) {
                val v = value.opt(i)
                if (v is String && mediaMode == "Фото" && (parentKey.contains("image") || parentKey.contains("photo")) && v.startsWith("https://")) found[v] = "image/*"
                else walk(v, parentKey)
            }
        }
    }
    walk(row)
    for ((url, mime) in found) {
        output.add(Photo(title.take(160), url, url, postUrl, mime, source, false))
        if (output.size >= 60) return
    }
}

private fun findFirstUrl(obj: JSONObject): String {
    val keys = obj.keys()
    while (keys.hasNext()) {
        val value = obj.opt(keys.next())
        if (value is String && value.startsWith("https://")) return value
        if (value is JSONObject) { val nested = findFirstUrl(value); if (nested.isNotBlank()) return nested }
        if (value is JSONArray) for (i in 0 until value.length()) {
            val item = value.opt(i)
            if (item is String && item.startsWith("https://")) return item
            if (item is JSONObject) { val nested = findFirstUrl(item); if (nested.isNotBlank()) return nested }
        }
    }
    return ""
}