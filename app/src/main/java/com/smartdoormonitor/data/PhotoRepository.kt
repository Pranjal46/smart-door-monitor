package com.smartdoormonitor.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SlideshowFolderInfo(
    val displayName: String,
    val photoUris: List<Uri>,
    val errorMessage: String? = null
)

class PhotoRepository(private val context: Context) {

    private val supportedExtensions = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif")

    suspend fun loadPhotosFromTreeUri(treeUriString: String): SlideshowFolderInfo =
        withContext(Dispatchers.IO) {
            if (treeUriString.isBlank()) {
                return@withContext SlideshowFolderInfo(
                    displayName = "Not selected",
                    photoUris = emptyList()
                )
            }

            try {
                val treeUri = Uri.parse(treeUriString)
                val folder = DocumentFile.fromTreeUri(context, treeUri)
                    ?: return@withContext SlideshowFolderInfo(
                        displayName = "Unavailable folder",
                        photoUris = emptyList(),
                        errorMessage = "Folder could not be accessed. Please select it again."
                    )

                if (!folder.exists() || !folder.canRead()) {
                    return@withContext SlideshowFolderInfo(
                        displayName = folder.name ?: "Permission needed",
                        photoUris = emptyList(),
                        errorMessage = "Read permission missing for this folder. Please re-select it."
                    )
                }

                val collected = mutableListOf<Uri>()
                collectImagesRecursively(folder, collected, maxDepth = 2, maxCount = 500)

                SlideshowFolderInfo(
                    displayName = folder.name ?: treeUri.lastPathSegment ?: "Selected Folder",
                    photoUris = collected.shuffled()
                )
            } catch (e: SecurityException) {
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
        output: MutableList<Uri>,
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
                output.add(file.uri)
            }
        }
    }

    private fun isImage(file: DocumentFile): Boolean {
        val mime = file.type?.lowercase()
        if (mime != null && mime.startsWith("image/") && mime != "image/svg+xml") {
            return true
        }
        val ext = file.name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return ext in supportedExtensions
    }
}
