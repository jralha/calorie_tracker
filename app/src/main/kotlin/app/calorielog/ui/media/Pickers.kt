package app.calorielog.ui.media

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import app.calorielog.R
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PhotoPickers(val openCamera: () -> Unit, val openGallery: () -> Unit)

const val MAX_PHOTOS_PER_PICK = 4

/** Camera and gallery pickers. Every photo comes back as a downscaled JPEG. */
@Composable
fun rememberPhotoPickers(maxPhotos: Int = MAX_PHOTOS_PER_PICK, onPhotos: (List<ByteArray>) -> Unit): PhotoPickers {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(maxPhotos)) { uris ->
        if (uris.isNotEmpty()) scope.launch { deliver(context, uris, onPhotos) }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val uri = cameraUri
        if (taken && uri != null) scope.launch { deliver(context, listOf(uri), onPhotos) }
    }

    return remember(gallery, camera) {
        PhotoPickers(
            openCamera = {
                runCatching {
                    val uri = newCameraUri(context)
                    cameraUri = uri
                    camera.launch(uri)
                }
            },
            openGallery = {
                runCatching {
                    gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            },
        )
    }
}

/** Opens the system file picker for one PDF and hands back its bytes. */
@Composable
fun rememberPdfPicker(onPdf: (ByteArray) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val bytes = withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                }
                if (bytes != null) onPdf(bytes)
            }
        }
    }
    return remember(launcher) { { runCatching { launcher.launch(arrayOf("application/pdf")) } } }
}

/** Passes on the photos that could be read, and says so when any could not. */
private suspend fun deliver(context: Context, uris: List<Uri>, onPhotos: (List<ByteArray>) -> Unit) {
    val photos = prepare(context, uris)
    if (photos.size < uris.size) Toast.makeText(context, R.string.photo_unreadable, Toast.LENGTH_LONG).show()
    if (photos.isNotEmpty()) onPhotos(photos)
}

private suspend fun prepare(context: Context, uris: List<Uri>): List<ByteArray> = withContext(Dispatchers.IO) {
    uris.mapNotNull { runCatching { ImagePreparer.toJpeg(context, it) }.getOrNull() }
}

private fun newCameraUri(context: Context): Uri {
    val directory = File(context.cacheDir, "camera").apply { mkdirs() }
    directory.listFiles()?.forEach { it.delete() }
    val file = File(directory, "capture-${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}
