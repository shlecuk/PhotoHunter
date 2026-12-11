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
    val title = row.optString("text").ifBlank { row.optString("caption") }
        .ifBlank { row.optString("description") }.ifBlank { row.optString("title") }
        .ifBlank { row.optString("name") }.ifBlank { source }
    val postUrl = row.optString("postUrl").ifBlank { row.optString("permalink") }
        .ifBlank { row.optString("post_url") }.ifBlank { row.optString("url") }
        .ifBlank { row.optString("profileUrl") }.ifBlank { row.optString("profile_url") }

    val found = linkedMapOf<String, String>()
    // Actor datasets use different names for public image fields (including camelCase).
    val imageKeys = setOf("image", "images", "photo", "photos", "picture", "pictures",
        "photourls", "imageurls", "displayurl", "display_url", "thumbnail", "thumbnails",
        "preview", "previewurl", "cover", "coverphoto", "media", "attachments", "sizes",
        "avatar", "profilepic", "profilepicture", "profileimage", "banner", "discoveryimage")
    val videoKeys = setOf("video", "videos", "videourls", "video_url", "videourl")
    fun validUrl(value: String): Boolean {
        val u = value.trim().lowercase()
        return (u.startsWith("https://") || u.startsWith("http://")) &&
            !u.startsWith("https://www.instagram.com/p/") &&
            !u.contains("data:image") && !u.endsWith(".svg")
    }
    fun addImage(value: String) {
        val u = value.trim()
        val low = u.lowercase()
        if (validUrl(u) && !low.substringBefore('?').endsWith(".mp4") &&
            !low.substringBefore('?').endsWith(".mov") &&
            !low.substringBefore('?').endsWith(".webm") &&
            !low.substringBefore('?').endsWith(".m3u8") &&
            !low.substringBefore('?').endsWith(".m3u")) found[u] = "image/*"
    }
    fun addVideo(value: String) {
        val u = value.trim()
        if (validUrl(u) && (u.contains(".mp4") || u.contains(".m3u8") ||
                u.contains(".mov") || u.contains(".webm") || u.contains("video"))) found[u] = "video/*"
    }
    fun bestSize(obj: JSONObject): String {
        val sizes = obj.optJSONArray("sizes") ?: obj.optJSONArray("photoSizes")
        if (sizes == null) return ""
        var best = ""
        var area = -1L
        for (i in 0 until sizes.length()) {
            val item = sizes.optJSONObject(i) ?: continue
            val url = item.optString("url").ifBlank { item.optString("src") }
            val pixels = item.optLong("width") * item.optLong("height")
            if (url.isNotBlank() && pixels >= area) { best = url; area = pixels }
        }
        return best
    }
    fun walk(value: Any?, parentKey: String = "", inheritedImage: Boolean = false, inheritedVideo: Boolean = false) {
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val child = value.opt(key)
                    val k = key.lowercase()
                    val imageContext = inheritedImage || imageKeys.any { k.contains(it) }
                    val videoContext = inheritedVideo || videoKeys.any { k.contains(it) }
                    when (child) {
                        is String -> {
                            if (mediaMode == "Фото" && imageContext) addImage(child)
                            if (mediaMode == "Видео" && videoContext) addVideo(child)
                        }
                        is JSONObject -> {
                            // VK photo objects often contain sizes[]; select the largest image.
                            if (mediaMode == "Фото" && (imageContext || source == "VK" && k == "attachment")) {
                                val best = bestSize(child)
                                if (best.isNotBlank()) addImage(best)
                            }
                            walk(child, k, imageContext, videoContext)
                        }
                        is JSONArray -> walk(child, k, imageContext, videoContext)
                    }
                }
            }
            is JSONArray -> for (i in 0 until value.length()) {
                val child = value.opt(i)
                when (child) {
                    is String -> {
                        if (mediaMode == "Фото" && inheritedImage) addImage(child)
                        if (mediaMode == "Видео" && inheritedVideo) addVideo(child)
                    }
                    is JSONObject -> {
                        if (mediaMode == "Фото" && inheritedImage) {
                            val best = bestSize(child)
                            if (best.isNotBlank()) addImage(best)
                        }
                        walk(child, parentKey, inheritedImage, inheritedVideo)
                    }
                    is JSONArray -> walk(child, parentKey, inheritedImage, inheritedVideo)
                }
            }
        }
    }

    // Handle the common dataset wrappers returned by different Apify actors.
    val wrapped = row.optJSONArray("data") ?: row.optJSONArray("results")
        ?: row.optJSONArray("items") ?: row.optJSONArray("posts")
    if (wrapped != null) walk(wrapped, "data")
    else walk(row)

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