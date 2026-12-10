package io.ripiano.app

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.FileInputStream

/** Copies a private authenticated download to a destination explicitly chosen by the user. */
internal object NativeSave {
    fun copyToUri(download: NativeDownload, resolver: ContentResolver, destination: Uri): Long = try {
        resolver.openOutputStream(destination, "w")?.use { output ->
            FileInputStream(download.file).use { input -> input.copyTo(output).toLong() }
        } ?: throw IllegalStateException("Could not open destination")
    } finally { download.file.delete() }
}

/** True for a private download (from [NativeApi.download]) directly inside [cacheDir], e.g. one kept across a restart. */
internal fun nativeIsPendingSaveFile(file: File, cacheDir: File): Boolean = try {
    file.isFile && file.name.startsWith("native-download-") &&
        file.canonicalFile.parentFile == cacheDir.canonicalFile
} catch (_: Exception) { false }
