package com.photohunter.app

import android.app.DownloadManager
import android.content.Context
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import coil.ImageLoader
import coil.request.ImageRequest
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

data class Photo(val title: String, val thumbnail: String, val original: String, val pageUrl: String, val mime: String, val source: String = "Wikimedia Commons", val isLocal: Boolean = false)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PhotoActions.open = { url ->
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)))
        }
        setContent { PhotoHunterApp(this) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoHunterApp(context: Context) {
    var query by remember { mutableStateOf("") }
    var photos by remember { mutableStateOf<List<Photo>>(emptyList()) }
    var selected by remember { mutableStateOf<Photo?>(null) }
    var loading by remember { mutableStateOf(false) }
    var searchVersion by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedSource by remember { mutableStateOf("Wikimedia Commons") }
    var selectedMedia by remember { mutableStateOf("Фото") }
    var showSettings by remember { mutableStateOf(false) }
    var apifyToken by remember { mutableStateOf(readApifyToken(context)) }
    var tokenDraft by remember { mutableStateOf(apifyToken) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val item = Photo(if (selectedMedia == "Фото") "Фото из Google Фото" else "Видео из Google Фото", uri.toString(), uri.toString(), "", if (selectedMedia == "Фото") "image/*" else "video/*", "Google Фото", true)
            photos = listOf(item); selected = null; error = null
        }
    }
    val sources = listOf("Wikimedia Commons", "X", "VK", "Instagram", "Facebook", "Google Фото", "OnlyFans", "Fansly", "Fanvue", "ManyVids")
    val sourceNotes = mapOf(
        "X" to "Нужен X API Bearer Token на сервере.",
        "VK" to "Нужен разрешённый токен VK API.",
        "Instagram" to "Официальный API поддерживает профессиональные аккаунты, но не глобальный поиск.",
        "Facebook" to "Нужны Meta App, разрешения и доступ к конкретным страницам.",
        "OnlyFans" to "Показываются публичные профили и аватары, а не закрытые фото из подписок.",
        "Fansly" to "Поиск публичных профилей; наличие фотографий зависит от открытых данных профиля.",
        "Fanvue" to "Поиск публичных профилей и изображений из открытого каталога, не закрытых публикаций.",
        "ManyVids" to "Источник ориентирован на видео, поэтому не используется для поиска фотографий."
    )
    val imageLoader = remember {
        ImageLoader.Builder(context)
            .okHttpClient {
                OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 PhotoHunter/0.3")
                    .apply {
                        // Some photo CDNs reject image requests without the originating site's referrer.
                        val host = chain.request().url.host.lowercase()
                        when {
                            host.contains("wikimedia.org") -> header("Referer", "https://commons.wikimedia.org/")
                            host.contains("vk.com") || host.contains("vkuserphoto") || host.contains("userapi.com") ->
                                header("Referer", "https://vk.com/")
                            host.contains("instagram") || host.contains("cdninstagram") ->
                                header("Referer", "https://www.instagram.com/")
                            host.contains("fbcdn") || host.contains("facebook") ->
                                header("Referer", "https://www.facebook.com/")
                            host.contains("twimg") || host.contains("x.com") ->
                                header("Referer", "https://x.com/")
                        }
                    }
                    .build()
                    chain.proceed(request)
                }.build()
            }
            .crossfade(true)
            .build()
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(topBar = {
            TopAppBar(title = {
                Column {
                    Text("PhotoHunter", fontWeight = FontWeight.Bold)
                    Text("Поиск фотографий · без видео", style = MaterialTheme.typography.labelSmall)
                }
            }, actions = {
                IconButton(onClick = { tokenDraft = apifyToken; showSettings = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "Настройки API")
                }
            })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp)) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Что ищем? Например, BMW M5 E60") },
                    trailingIcon = {
                        IconButton(enabled = query.isNotBlank() && !loading, onClick = {
                            loading = true; error = null; photos = emptyList(); selected = null; searchVersion++
                        }) { Icon(Icons.Default.Search, contentDescription = "Search") }
                    }
                )
                LaunchedEffect(searchVersion) {
                    if (searchVersion > 0 && query.isNotBlank()) {
                        try {
                            if (selectedSource == "Wikimedia Commons") {
                                photos = searchCommons(query, selectedMedia)
                            } else if (selectedSource == "Google Фото") {
                                photos = emptyList()
                                error = "Выбери фотографии через системный пикер."
                            } else if (selectedSource == "ManyVids") {
                                photos = emptyList()
                                error = "Этот каталог возвращает видео и обложки видео, поэтому он исключён из поиска фотографий."
                            } else {
                                if (apifyToken.isBlank()) throw IllegalStateException("Добавь Apify API token в настройках (⚙).")
                                photos = searchApifyPhotos(query, selectedSource, apifyToken, selectedMedia)
                            }
                            if (photos.isEmpty() && error == null) error = "Фотографии не найдены или источник не вернул доступные изображения."
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { error = "Ошибка поиска: ${e.message ?: "проверь подключение"}" }
                        finally { loading = false }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = selectedMedia == "Фото", onClick = { selectedMedia = "Фото"; photos = emptyList(); error = null; loading = query.isNotBlank(); if (query.isNotBlank()) searchVersion++ }, label = { Text("Фото") })
                    FilterChip(selected = selectedMedia == "Видео", onClick = { selectedMedia = "Видео"; photos = emptyList(); error = null; loading = query.isNotBlank(); if (query.isNotBlank()) searchVersion++ }, label = { Text("Видео") })
                }
                Spacer(Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sources.forEach { source ->
                        FilterChip(selected = selectedSource == source, onClick = {
                            if (source == "Google Фото") {
                                selectedSource = source
                                photoPicker.launch(PickVisualMediaRequest(if (selectedMedia == "Фото") ActivityResultContracts.PickVisualMedia.ImageOnly else ActivityResultContracts.PickVisualMedia.VideoOnly))
                            } else { selectedSource = source; photos = emptyList(); error = null; loading = query.isNotBlank(); if (query.isNotBlank()) searchVersion++ }
                        }, label = { Text(source) })
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(if (selectedSource == "Wikimedia Commons") "Wikimedia Commons · ${selectedMedia.lowercase()}" else if (selectedSource == "Google Фото") "Импорт выбранных тобой файлов" else "Источник: $selectedSource · ${selectedMedia.lowercase()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                sourceNotes[selectedSource]?.let { note ->
                    Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                }
                Spacer(Modifier.height(8.dp))
                when {
                    loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    selected != null -> PhotoDetail(selected!!, imageLoader, { selected = null }, { downloadPhoto(context, selected!!) })
                    photos.isNotEmpty() -> {
                        Text("${photos.size} фотографий", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.height(8.dp))
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3), modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(bottom = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            items(photos) { photo ->
                                SubcomposeAsyncImage(
                                    model = ImageRequest.Builder(context).data(photo.thumbnail).crossfade(true).build(),
                                    imageLoader = imageLoader,
                                    contentDescription = photo.title,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { selected = photo },
                                    contentScale = ContentScale.Crop,
                                    loading = {
                                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                                        }
                                    },
                                    error = {
                                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                            Text("Нет\nфото", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                )
                            }
                        }
                    }
                    error != null -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text(error!!, color = MaterialTheme.colorScheme.error)
                    }
                    else -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Найди нужные фотографии", style = MaterialTheme.typography.titleMedium)
                            Text("Введи тему в поиске выше", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                title = { Text("Настройки Apify") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Вставь API token Apify. Он хранится зашифрованно на телефоне, а не внутри APK.")
                        OutlinedTextField(
                            value = tokenDraft, onValueChange = { tokenDraft = it.trim() },
                            label = { Text("Apify API token") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = { PhotoActions.openUrl("https://console.apify.com/settings/integrations") }) {
                            Text("Открыть Apify Integrations")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        writeApifyToken(context, tokenDraft)
                        apifyToken = tokenDraft
                        showSettings = false
                    }) { Text("Сохранить") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        tokenDraft = ""; writeApifyToken(context, "")
                        apifyToken = ""; showSettings = false
                    }) { Text("Удалить токен") }
                }
            )
        }
    }
}

@Composable
fun PhotoDetail(photo: Photo, imageLoader: ImageLoader, onBack: () -> Unit, onDownload: () -> Unit) {
    var zoom by remember(photo.original) { mutableFloatStateOf(1f) }
    var pan by remember(photo.original) { mutableStateOf(Offset.Zero) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Назад к результатам")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { zoom = 1f; pan = Offset.Zero }, enabled = zoom > 1f) {
                Text("Сбросить зум")
            }
        }
        Box(
            Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(10.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                    .data(if (photo.mime.startsWith("video/")) photo.thumbnail else photo.original)
                    .crossfade(true).build(),
                imageLoader = imageLoader,
                contentDescription = photo.title,
                modifier = Modifier.fillMaxSize()
                    .pointerInput(photo.original) {
                        detectTransformGestures { _, panChange, zoomChange, _ ->
                            zoom = (zoom * zoomChange).coerceIn(1f, 6f)
                            pan = if (zoom <= 1f) Offset.Zero else pan + panChange
                        }
                    }
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x
                        translationY = pan.y
                    },
                contentScale = ContentScale.Fit
            )
            if (zoom == 1f) {
                Text("Увеличивай двумя пальцами", Modifier.align(Alignment.BottomCenter)
                    .padding(12.dp).background(Color(0x99000000), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                    color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
        if (photo.mime.startsWith("video/")) {
            Button(onClick = { PhotoActions.openUrl(photo.original) }, modifier = Modifier.fillMaxWidth()) { Text("Открыть видео") }
        }
        Text(photo.title.removePrefix("File:"), maxLines = 2, style = MaterialTheme.typography.bodyMedium)
        Text("Источник: ${photo.source} · ${photo.mime}", style = MaterialTheme.typography.labelSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!photo.isLocal) {
                Button(onClick = onDownload, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Download, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Скачать")
                }
                OutlinedButton(onClick = { PhotoActions.openUrl(photo.pageUrl) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Источник")
                }
            } else {
                Text("Фото уже доступно в выбранной библиотеке Google Фото", style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

object PhotoActions {
    var open: ((String) -> Unit)? = null
    fun openUrl(url: String) { open?.invoke(url) }
}

suspend fun searchCommons(query: String, mediaMode: String): List<Photo> = withContext(Dispatchers.IO) {
    val encoded = URLEncoder.encode(query, "UTF-8")
    val url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=$encoded&gsrnamespace=6&gsrlimit=45&prop=imageinfo&iiprop=url%7Cmime&iiurlwidth=600&format=json"
    val request = Request.Builder().url(url).header("User-Agent", "PhotoHunter/0.1 (Android photo search)").build()
    OkHttpClient().newCall(request).execute().use { response ->
        if (!response.isSuccessful) error("HTTP ${response.code}")
        val body = response.body?.string() ?: error("Пустой ответ сервера")
        val pages = JSONObject(body).optJSONObject("query")?.optJSONObject("pages") ?: return@withContext emptyList()
        val result = mutableListOf<Photo>()
        val keys = pages.keys()
        while (keys.hasNext()) {
            val page = pages.getJSONObject(keys.next())
            val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
            val mime = info.optString("mime")
            if (mediaMode == "Фото" && mime !in setOf("image/jpeg", "image/png", "image/webp")) continue
            if (mediaMode == "Видео" && !mime.startsWith("video/")) continue
            val original = info.optString("url"); val thumb = info.optString("thumburl", original)
            if (original.isBlank() || thumb.isBlank()) continue
            val title = page.optString("title")
            val pageUrl = "https://commons.wikimedia.org/wiki/" + URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
            result.add(Photo(title, thumb, original, pageUrl, mime))
        }
        result
    }
}

fun downloadPhoto(context: Context, photo: Photo) {
    val filename = photo.title.substringAfter("File:").replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "photohunter-image" }
    val request = DownloadManager.Request(Uri.parse(photo.original))
        .setTitle(filename).setDescription("PhotoHunter · Wikimedia Commons")
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setDestinationInExternalPublicDir(Environment.DIRECTORY_PICTURES, "PhotoHunter/$filename")
        .setAllowedOverMetered(true).setAllowedOverRoaming(false)
    (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
}
