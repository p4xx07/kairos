package io.ripiano.app

import android.content.ContentResolver
import android.net.Uri
import java.io.FileInputStream

/** Copies a private authenticated download to a destination explicitly chosen by the user. */
internal object NativeSave {
    fun copyToUri(download: NativeDownload, resolver: ContentResolver, destination: Uri): Long = try {
        resolver.openOutputStream(destination, "w")?.use { output ->
            FileInputStream(download.file).use { input -> input.copyTo(output).toLong() }
        } ?: throw IllegalStateException("Could not open destination")
    } finally { download.file.delete() }
}
