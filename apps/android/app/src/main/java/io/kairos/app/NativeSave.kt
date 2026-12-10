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

/**
 * Deletes private downloads left in [cacheDir] by an earlier run (e.g. the app was closed while a preview was open),
 * except [keep] (the download restored for a save location still being chosen) and files changed in the last
 * [minAgeMillis] (one still being written). Returns how many were deleted.
 */
internal fun nativeSweepStaleDownloads(cacheDir: File, keep: File?, minAgeMillis: Long, now: Long = System.currentTimeMillis()): Int {
    val kept = try { keep?.canonicalFile } catch (_: Exception) { null }
    return (cacheDir.listFiles() ?: return 0).count { file ->
        nativeIsPendingSaveFile(file, cacheDir) &&
            (kept == null || try { file.canonicalFile != kept } catch (_: Exception) { false }) &&
            now - file.lastModified() >= minAgeMillis && file.delete()
    }
}

/** What to do with the save location the person picked for a private download. */
internal enum class NativeSaveOutcome {
    /** Copy the download there. */
    SAVE,
    /** Cancelled: nothing was created, only the private copy goes. */
    CANCELLED,
    /** Refused (no download waiting any more, or another server or sign-in is connected): remove the empty file created. */
    REFUSED,
}

internal fun nativeSaveOutcome(resultOk: Boolean, hasUri: Boolean, hasPending: Boolean, savedFor: String, current: String): NativeSaveOutcome =
    when {
        !resultOk || !hasUri -> NativeSaveOutcome.CANCELLED
        !hasPending || savedFor.isEmpty() || savedFor != current -> NativeSaveOutcome.REFUSED
        else -> NativeSaveOutcome.SAVE
    }
