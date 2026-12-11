package com.photohunter.app

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import android.webkit.WebView
import android.webkit.WebViewClient
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class Photo(val title: String, val thumbnail: String, val original: String, val pageUrl: String, val mime: String, val source: String)

private const val PHOTOHUNTER_UA = "PhotoHunter/0.5 (https://github.com/shlecuk/PhotoHunter)"
private val http = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
    .callTimeout(30, TimeUnit.SECONDS)
    .addInterceptor { chain ->
        val request = chain.request().newBuilder()
            .header("User-Agent", PHOTOHUNTER_UA)
            .header("Api-User-Agent", PHOTOHUNTER_UA)
            .build()
        chain.proceed(request)
    }.build()

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PhotoHunterApp(this) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoHunterApp(context: Context) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    var photos by remember { mutableStateOf<List<Photo>>(emptyList()) }
    var selected by remember { mutableStateOf<Photo?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var googleQuery by remember { mutableStateOf<String?>(null) }
    var source by remember { mutableStateOf("Все источники") }
    val sources = listOf("Все источники", "Openverse", "Wikimedia Commons", "Google Images")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val p = Photo("Фото с телефона", uri.toString(), uri.toString(), "", "image/*", "Галерея")
            photos = listOf(p); selected = p; error = null
        }
    }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty() || loading) return
        keyboard?.hide()
        if (source == "Google Images") {
            googleQuery = q
            photos = emptyList()
            selected = null
            error = null
            return
        }
        googleQuery = null
        loading = true; error = null; photos = emptyList(); selected = null
        scope.launch {
            try {
                photos = when (source) {
                    "Openverse" -> searchOpenverse(q)
                    "Wikimedia Commons" -> searchCommons(q)
                    else -> searchAll(q)
                }
                if (photos.isEmpty()) error = "Изображения не найдены. Попробуй другой запрос или источник."
            } catch (e: Exception) {
                error = if (e.message?.contains("429") == true)
                    "Сервис временно ограничил запросы. Подожди немного и повтори поиск."
                else "Ошибка поиска: ${e.message ?: "проверь интернет-соединение"}"
            } finally { loading = false }
        }
    }

    val imageLoader = remember { ImageLoader.Builder(context).okHttpClient(http).crossfade(true).build() }

    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFD0B5FF), secondary = Color(0xFFFFA726), background = Color(0xFF121116), surface = Color(0xFF1A1820))) {
        Scaffold(topBar = {
            TopAppBar(title = {
                Column {
                    Text("PhotoHunter", fontWeight = FontWeight.Bold)
                    Text("Поиск фотографий · без видео", style = MaterialTheme.typography.labelSmall)
                }
            }, actions = {
                IconButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Icon(Icons.Default.OpenInNew, contentDescription = "Открыть галерею")
                }
            })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp)) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                    singleLine = true, placeholder = { Text("Например, BMW M5 или кот") },
                    trailingIcon = { IconButton(onClick = { runSearch() }, enabled = query.isNotBlank() && !loading) { Icon(Icons.Default.Search, contentDescription = "Найти") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch() })
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sources.forEach { item ->
                        FilterChip(selected = source == item, onClick = { source = item; photos = emptyList(); selected = null; googleQuery = null; error = null }, label = { Text(item) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    when (source) {
                        "Google Images" -> "Google Images · поиск откроется в браузере"
                        "Openverse" -> "Openverse · свободно лицензированные изображения"
                        "Wikimedia Commons" -> "Wikimedia Commons · свободные изображения"
                        else -> "Объединённый поиск Openverse + Wikimedia Commons"
                    }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                when {
                    loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    googleQuery != null -> AndroidView(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.setSupportMultipleWindows(false)
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                settings.loadsImagesAutomatically = true
                                settings.blockNetworkImage = false
                                settings.userAgentString = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                                settings.domStorageEnabled = true
                                settings.loadsImagesAutomatically = true
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = false
                                }
                            }
                        },
                        update = { view ->
                            val target = "https://www.google.com/search?tbm=isch&q=" + URLEncoder.encode(googleQuery!!, "UTF-8")
                            if (view.tag != target) {
                                view.tag = target
                                view.loadUrl(target)
                            }
                        }
                    )
                    selected != null -> PhotoDetail(selected!!, imageLoader, { selected = null }, { downloadPhoto(context, selected!!) }, { openUrl(context, selected!!.pageUrl) })
                    photos.isNotEmpty() -> {
                        Text("${photos.size} фотографий", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.height(8.dp))
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3), modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(bottom = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(photos) { photo ->
                                var useOriginal by remember(photo.thumbnail) { mutableStateOf(false) }
                                SubcomposeAsyncImage(
                                    model = ImageRequest.Builder(context).data(if (useOriginal) photo.original else photo.thumbnail).addHeader("User-Agent", PHOTOHUNTER_UA).addHeader("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8").apply { if (photo.source == "Wikimedia Commons") addHeader("Referer", "https://commons.wikimedia.org/") }.crossfade(true).build(),
                                    imageLoader = imageLoader, contentDescription = photo.title,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(9.dp)).clickable { selected = photo },
                                    contentScale = ContentScale.Crop,
                                    onError = {
                                        if (!useOriginal && photo.thumbnail != photo.original) useOriginal = true
                                    },
                                    loading = { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp)) } },
                                    error = { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { Text("Нет фото", style = MaterialTheme.typography.labelSmall) } }
                                )
                            }
                        }
                    }
                    error != null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text(error!!, color = MaterialTheme.colorScheme.error) }
                    else -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text("Введи запрос и нажми поиск", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

@Composable
fun PhotoDetail(photo: Photo, imageLoader: ImageLoader, onBack: () -> Unit, onDownload: () -> Unit, onOpenSource: () -> Unit) {
    var zoom by remember(photo.original) { mutableFloatStateOf(1f) }
    var pan by remember(photo.original) { mutableStateOf(Offset.Zero) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = null); Spacer(Modifier.width(5.dp)); Text("Назад") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { zoom = 1f; pan = Offset.Zero }, enabled = zoom > 1f) { Text("Сбросить зум") }
        }
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(10.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
            AsyncImage(
                model = ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(photo.original).addHeader("User-Agent", PHOTOHUNTER_UA).apply { if (photo.source == "Wikimedia Commons") addHeader("Referer", "https://commons.wikimedia.org/") }.crossfade(true).build(),
                imageLoader = imageLoader, contentDescription = photo.title,
                modifier = Modifier.fillMaxSize().pointerInput(photo.original) {
                    detectTransformGestures { _, panChange, zoomChange, _ ->
                        zoom = (zoom * zoomChange).coerceIn(1f, 6f)
                        pan = if (zoom <= 1f) Offset.Zero else pan + panChange
                    }
                }.graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y },
                contentScale = ContentScale.Fit
            )
            if (zoom == 1f) Text("Увеличивай двумя пальцами · до 6×", Modifier.align(Alignment.BottomCenter).padding(10.dp).background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        Text(photo.title, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
        Text("Источник: ${photo.source} · ${photo.mime}", style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onDownload, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Download, contentDescription = null); Spacer(Modifier.width(5.dp)); Text("Скачать") }
            OutlinedButton(onClick = onOpenSource, modifier = Modifier.weight(1f)) { Icon(Icons.Default.OpenInNew, contentDescription = null); Spacer(Modifier.width(5.dp)); Text("Источник") }
        }
    }
}

private suspend fun searchAll(query: String): List<Photo> = withContext(Dispatchers.IO) {
    val openverse = runCatching { searchOpenverseBlocking(query) }.getOrDefault(emptyList())
    val commons = runCatching { searchCommonsBlocking(query) }.getOrDefault(emptyList())
    (openverse + commons).distinctBy { it.original }.take(60)
}
private suspend fun searchOpenverse(query: String): List<Photo> = withContext(Dispatchers.IO) {
    try {
        searchOpenverseBlocking(query)
    } catch (e: Exception) {
        // Openverse may reject anonymous requests; keep search usable via Commons.
        if (e.message?.contains("401") == true || e.message?.contains("403") == true || e.message?.contains("429") == true || e.message?.contains("Unauthorized", true) == true) {
            searchCommonsBlocking(query)
        } else throw e
    }
}
private fun searchOpenverseBlocking(query: String): List<Photo> {
    val url = "https://api.openverse.org/v1/images/?q=${URLEncoder.encode(query, "UTF-8")}&page_size=30"
    val array = getJson(url).optJSONArray("results") ?: return emptyList()
    val out = mutableListOf<Photo>()
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val mime = item.optString("mimetype", "image/*")
        if (!mime.startsWith("image/")) continue
        val original = item.optString("url")
        val thumb = item.optString("thumbnail", original)
        if (original.isBlank() || thumb.isBlank()) continue
        val title = item.optString("title").ifBlank { "Изображение Openverse" }
        val page = item.optString("foreign_landing_url").ifBlank { original }
        out.add(Photo(title, thumb, original, page, mime, "Openverse"))
    }
    return out
}
private suspend fun searchCommons(query: String) = withContext(Dispatchers.IO) { searchCommonsBlocking(query) }
private fun searchCommonsBlocking(query: String): List<Photo> {
    val url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=${URLEncoder.encode(query, "UTF-8")}&gsrnamespace=6&gsrlimit=30&prop=imageinfo&iiprop=url%7Cmime&iiurlwidth=640&format=json"
    val pages = getJson(url, "https://commons.wikimedia.org/").optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
    val out = mutableListOf<Photo>()
    val keys = pages.keys()
    while (keys.hasNext()) {
        val page = pages.optJSONObject(keys.next()) ?: continue
        val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
        val mime = info.optString("mime")
        if (!mime.startsWith("image/")) continue
        val original = info.optString("url")
        val thumb = info.optString("thumburl", original)
        if (original.isBlank() || thumb.isBlank()) continue
        val title = page.optString("title")
        val pageUrl = "https://commons.wikimedia.org/wiki/" + URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
        out.add(Photo(title.removePrefix("File:"), thumb, original, pageUrl, mime, "Wikimedia Commons"))
    }
    return out
}
private fun getJson(url: String, referer: String? = null): JSONObject {
    val builder = Request.Builder().url(url).header("User-Agent", PHOTOHUNTER_UA).header("Api-User-Agent", PHOTOHUNTER_UA).header("Accept", "application/json")
    if (referer != null) builder.header("Referer", referer)
    http.newCall(builder.build()).execute().use { response ->
        if (!response.isSuccessful) error("HTTP ${response.code}: ${response.message}")
        return JSONObject(response.body?.string() ?: error("Пустой ответ"))
    }
}
private fun downloadPhoto(context: Context, photo: Photo) {
    val ext = when (photo.mime.lowercase()) { "image/png" -> ".png"; "image/webp" -> ".webp"; "image/gif" -> ".gif"; else -> ".jpg" }
    val safe = photo.title.replace(Regex("[^A-Za-zА-Яа-я0-9._-]"), "_").take(70).ifBlank { "photo" }
    val request = DownloadManager.Request(Uri.parse(photo.original)).setTitle("$safe$ext")
        .setDescription("PhotoHunter · ${photo.source}")
        .addRequestHeader("User-Agent", PHOTOHUNTER_UA)
        .apply { if (photo.source == "Wikimedia Commons") addRequestHeader("Referer", "https://commons.wikimedia.org/") }
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setDestinationInExternalPublicDir(Environment.DIRECTORY_PICTURES, "PhotoHunter/$safe$ext")
        .setAllowedOverMetered(true).setAllowedOverRoaming(false)
    (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
}
private fun openUrl(context: Context, url: String) {
    if (url.isNotBlank()) context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}
