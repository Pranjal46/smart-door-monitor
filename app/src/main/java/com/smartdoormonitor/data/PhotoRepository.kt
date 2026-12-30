package com.smartdoormonitor.data

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random

/**
 * Fisher-Yates shuffle bag that visits every item in [items] exactly once per cycle
 * before reshuffling, guaranteeing the first item of a new cycle never repeats the
 * last item of the previous cycle.
 */
class ShuffleBag<T>(
    private val items: List<T>,
    private val random: Random = Random(System.currentTimeMillis())
) {
    private val queue = ArrayDeque<T>()
    private var lastShown: T? = null

    fun next(): T? {
        if (items.isEmpty()) return null
        if (items.size == 1) {
            lastShown = items[0]
            return items[0]
        }
        if (queue.isEmpty()) {
            refill()
        }
        val picked = queue.removeFirst()
        lastShown = picked
        return picked
    }

    private fun refill() {
        val shuffled = items.toMutableList()
        // Explicit Fisher-Yates shuffle across the full flattened list
        for (i in shuffled.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = shuffled[i]
            shuffled[i] = shuffled[j]
            shuffled[j] = tmp
        }
        // Prevent repeating the last photo of the previous cycle as the first of the next
        val prev = lastShown
        if (prev != null && shuffled.size > 1 && shuffled[0] == prev) {
            val swapIdx = random.nextInt(1, shuffled.size)
            val tmp = shuffled[0]
            shuffled[0] = shuffled[swapIdx]
            shuffled[swapIdx] = tmp
        }
        queue.addAll(shuffled)
    }
}

enum class SlideshowSourceType {
    CACHED_PICKER,
    LOCAL_FOLDER,
    NONE
}

data class SlideshowFolderInfo(
    val displayName: String,
    val photoUris: List<Uri>,
    val cachedPhotoCount: Int = 0,
    val localFolderName: String = "Not selected",
    val localPhotoCount: Int = 0,
    val sourceType: SlideshowSourceType = SlideshowSourceType.NONE,
    val errorMessage: String? = null
)

data class PhotoImportResult(
    val importedCount: Int,
    val skippedDuplicates: Int,
    val failedCount: Int
)

class PhotoRepository(private val context: Context) {

    private val supportedExtensions = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif")

    private val slideshowCacheDir: File
        get() = File(context.filesDir, CACHE_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    /**
     * Unified slideshow loader: prefers internally cached Google Photos / Photo Picker images
     * (`filesDir/slideshow_cache/`) if any exist, otherwise falls back to the persisted local SAF folder.
     * Returns the full flattened sorted list so IdleScreen's ShuffleBag manages Fisher-Yates cycles cleanly.
     */
    suspend fun loadSlideshowPhotos(
        treeUriString: String,
        @Suppress("UNUSED_PARAMETER") shuffle: Boolean
    ): SlideshowFolderInfo = withContext(Dispatchers.IO) {
        val cachedFiles = listCachedImageFiles()
        val localInfo = readLocalFolderInternal(treeUriString)

        if (cachedFiles.isNotEmpty()) {
            val orderedFiles = cachedFiles.sortedBy { it.name }
            SlideshowFolderInfo(
                displayName = "Google Photos Cache",
                photoUris = orderedFiles.map { Uri.fromFile(it) },
                cachedPhotoCount = cachedFiles.size,
                localFolderName = localInfo.displayName,
                localPhotoCount = localInfo.photoUris.size,
                sourceType = SlideshowSourceType.CACHED_PICKER,
                errorMessage = null
            )
        } else if (localInfo.photoUris.isNotEmpty()) {
            SlideshowFolderInfo(
                displayName = localInfo.displayName,
                photoUris = localInfo.photoUris,
                cachedPhotoCount = 0,
                localFolderName = localInfo.displayName,
                localPhotoCount = localInfo.photoUris.size,
                sourceType = SlideshowSourceType.LOCAL_FOLDER,
                errorMessage = null
            )
        } else {
            SlideshowFolderInfo(
                displayName = localInfo.displayName,
                photoUris = emptyList(),
                cachedPhotoCount = 0,
                localFolderName = localInfo.displayName,
                localPhotoCount = 0,
                sourceType = SlideshowSourceType.NONE,
                errorMessage = localInfo.errorMessage
            )
        }
    }

    /**
     * Copies images selected via Android's Photo Picker (including Google Photos cloud albums)
     * into `filesDir/slideshow_cache/` so they persist permanently offline without expiring URIs.
     */
    suspend fun importPickerPhotos(
        uris: List<Uri>,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): PhotoImportResult = withContext(Dispatchers.IO) {
        val dir = slideshowCacheDir
        val existingHashes = listCachedImageFiles()
            .mapNotNull { file -> file.nameWithoutExtension.takeIf { it.length == 64 } }
            .toMutableSet()

        var imported = 0
        var duplicates = 0
        var failed = 0

        uris.forEachIndexed { index, uri ->
            val tempFile = File(dir, "importing_${System.nanoTime()}.tmp")
            try {
                val input = context.contentResolver.openInputStream(uri)
                if (input == null) {
                    failed++
                    return@forEachIndexed
                }

                val digest = MessageDigest.getInstance("SHA-256")
                var totalBytes = 0L
                input.use { src ->
                    tempFile.outputStream().use { dst ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = src.read(buffer)
                            if (read <= 0) break
                            digest.update(buffer, 0, read)
                            dst.write(buffer, 0, read)
                            totalBytes += read
                        }
                    }
                }

                if (totalBytes == 0L) {
                    tempFile.delete()
                    failed++
                    return@forEachIndexed
                }

                val hashHex = digest.digest().joinToString("") { "%02x".format(it) }
                if (!existingHashes.add(hashHex)) {
                    tempFile.delete()
                    duplicates++
                    return@forEachIndexed
                }

                val extension = resolveImageExtension(uri)
                val targetFile = File(dir, "$hashHex.$extension")
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                imported++
            } catch (_: Exception) {
                tempFile.delete()
                failed++
            } finally {
                val done = index + 1
                withContext(Dispatchers.Main) {
                    onProgress(done, uris.size)
                }
            }
        }

        PhotoImportResult(
            importedCount = imported,
            skippedDuplicates = duplicates,
            failedCount = failed
        )
    }

    suspend fun clearCachedPhotos(): Int = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, CACHE_DIR_NAME)
        if (!dir.exists()) return@withContext 0
        var deleted = 0
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.delete()) {
                deleted++
            }
        }
        deleted
    }

    private fun listCachedImageFiles(): List<File> {
        val dir = File(context.filesDir, CACHE_DIR_NAME)
        if (!dir.exists()) return emptyList()
        return dir.listFiles()
            ?.filter { file ->
                file.isFile &&
                    file.length() > 0L &&
                    file.extension.lowercase() in supportedExtensions
            }
            .orEmpty()
    }

    private fun readLocalFolderInternal(treeUriString: String): SlideshowFolderInfo {
        if (treeUriString.isBlank()) {
            return SlideshowFolderInfo(
                displayName = "Not selected",
                photoUris = emptyList()
            )
        }

        return try {
            val treeUri = Uri.parse(treeUriString)
            val folder = DocumentFile.fromTreeUri(context, treeUri)
                ?: return SlideshowFolderInfo(
                    displayName = "Unavailable folder",
                    photoUris = emptyList(),
                    errorMessage = "Folder could not be accessed. Please select it again."
                )

            if (!folder.exists() || !folder.canRead()) {
                return SlideshowFolderInfo(
                    displayName = folder.name ?: "Permission needed",
                    photoUris = emptyList(),
                    errorMessage = "Read permission missing for this folder. Please re-select it."
                )
            }

            val collected = mutableListOf<Pair<String, Uri>>()
            collectImagesRecursively(folder, collected, maxDepth = 3, maxCount = 2_000)
            val sortedUris = collected.sortedBy { it.first.lowercase() }.map { it.second }

            SlideshowFolderInfo(
                displayName = folder.name ?: treeUri.lastPathSegment ?: "Selected Folder",
                photoUris = sortedUris
            )
        } catch (_: SecurityException) {
            SlideshowFolderInfo(
                displayName = "Permission revoked",
                photoUris = emptyList(),
                errorMessage = "Folder permission was revoked. Please select the folder again."
            )
        } catch (e: Exception) {
            SlideshowFolderInfo(
                displayName = "Folder error",
                photoUris = emptyList(),
                errorMessage = e.localizedMessage ?: "Failed to read photos from folder."
            )
        }
    }

    private fun collectImagesRecursively(
        directory: DocumentFile,
        output: MutableList<Pair<String, Uri>>,
        maxDepth: Int,
        maxCount: Int
    ) {
        if (output.size >= maxCount || maxDepth < 0) return

        val children = runCatching { directory.listFiles() }.getOrNull() ?: return
        for (file in children) {
            if (output.size >= maxCount) break
            if (file.isDirectory && maxDepth > 0) {
                collectImagesRecursively(file, output, maxDepth - 1, maxCount)
            } else if (file.isFile && isImage(file)) {
                output.add((file.name ?: file.uri.toString()) to file.uri)
            }
        }
    }

    private fun resolveImageExtension(uri: Uri): String {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.lowercase()
        val fromMime = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }?.lowercase()
        if (!fromMime.isNullOrBlank() && fromMime in supportedExtensions) {
            return fromMime
        }
        val fromPath = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (fromPath in supportedExtensions) {
            return fromPath
        }
        return "jpg"
    }

    private fun isImage(file: DocumentFile): Boolean {
        val mime = file.type?.lowercase()
        if (mime != null && mime.startsWith("image/") && mime != "image/svg+xml") {
            return true
        }
        val ext = file.name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return ext in supportedExtensions
    }

    companion object {
        const val CACHE_DIR_NAME = "slideshow_cache"
    }
}
