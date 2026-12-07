package io.ripiano.app

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.min

/** Durable, private intake of Android share-sheet files. It does not depend on WebView state. */
internal class SharedImport(private val context: Context) {
    private val resolver = context.contentResolver
    private val maxBytes = 25L * 1024 * 1024
    private val maxItems = 20

    /** Files choose separate documents; selected photos form one document in selection order. */
    fun receiveSelected(uris: List<Uri>, mime: String, origin: String, username: String): List<File> {
        if (uris.isEmpty()) return emptyList()
        if (uris.size > maxItems) throw IllegalArgumentException(context.getString(R.string.share_too_many))
        val intents = when (mime) {
            "application/pdf" -> uris.map { uri ->
                Intent(Intent.ACTION_SEND).apply { type = mime; putExtra(Intent.EXTRA_STREAM, uri) }
            }
            "image/*" -> listOf(Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
                type = mime
                if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.single())
                else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            })
            else -> throw IllegalArgumentException(context.getString(R.string.share_unsupported))
        }
        val created = mutableListOf<File>()
        try {
            intents.forEach { created += receive(it, origin, username) }
            return created
        } catch (error: Exception) {
            created.forEach(File::delete)
            throw error
        }
    }

    fun receive(intent: Intent, origin: String, username: String): File {
        val uris = incomingUris(intent)
        if (uris.isEmpty()) throw IllegalArgumentException(context.getString(R.string.share_unsupported))
        if (uris.size > maxItems) throw IllegalArgumentException(context.getString(R.string.share_too_many))
        val types = uris.map { typeOf(it, intent.type) }
        if (uris.size > 1 && types.any { !it.startsWith("image/") })
            throw IllegalArgumentException(context.getString(R.string.share_unsupported))
        if (types.any { it != "application/pdf" && !it.startsWith("image/") })
            throw IllegalArgumentException(context.getString(R.string.share_unsupported))

        val directType = if (uris.size == 1) types.single() else ""
        val extension = when (directType) { "application/pdf" -> "pdf"; "image/png" -> "png";
            "image/jpeg", "image/jpg" -> "jpg"; else -> "pdf" }
        val originalName = if (uris.size == 1) displayName(uris.single()) else null
        val safeName = safeName(originalName, extension, uris.size > 1)
        val directory = directory(origin, username)
        if (!directory.exists() && !directory.mkdirs()) throw IllegalStateException(context.getString(R.string.share_could_not_read))
        val target = File(directory, "${UUID.randomUUID()}__$safeName")
        val partial = File(directory, target.name + ".part")
        try {
            if (uris.size == 1 && directType in setOf("application/pdf", "image/png", "image/jpeg", "image/jpg")) {
                resolver.openInputStream(uris.single()).use { input ->
                    if (input == null) throw IllegalStateException(context.getString(R.string.share_could_not_read))
                    FileOutputStream(partial).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > maxBytes) throw IllegalArgumentException(context.getString(R.string.share_too_large))
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }
            } else {
                createPdf(uris, partial)
            }
            if (partial.length() == 0L) throw IllegalStateException(context.getString(R.string.share_could_not_read))
            if (partial.length() > maxBytes) throw IllegalArgumentException(context.getString(R.string.share_too_large))
            if (!partial.renameTo(target)) throw IllegalStateException(context.getString(R.string.share_could_not_read))
            return target
        } catch (error: Exception) {
            partial.delete()
            throw error
        }
    }

    fun assignServer(origin: String) {
        if (origin.isEmpty()) return
        movePending(directory("", ""), directory(origin, ""))
    }

    fun bindToAccount(origin: String, username: String) {
        require(origin.isNotEmpty() && username.isNotEmpty())
        movePending(directory(origin, ""), directory(origin, username))
    }

    private fun movePending(source: File, destination: File) {
        val files = source.listFiles { file -> file.isFile && PENDING_NAME.matches(file.name) } ?: emptyArray()
        if (files.isEmpty()) return
        if (!destination.exists() && !destination.mkdirs()) throw IllegalStateException("Cannot create pending folder")
        files.forEach { file ->
            if (!file.renameTo(File(destination, file.name))) throw IllegalStateException("Cannot move pending share")
        }
    }

    fun pending(origin: String, username: String): List<File> = directory(origin, username).listFiles { file ->
        file.isFile && PENDING_NAME.matches(file.name)
    }?.sortedBy { it.lastModified() } ?: emptyList()

    private fun directory(origin: String, username: String): File {
        if (origin.isEmpty()) return File(context.filesDir, "pending-native/unassigned")
        val server = fingerprint(origin)
        val account = if (username.isEmpty()) "unassigned" else fingerprint(username)
        return File(context.filesDir, "pending-native/$server/$account")
    }

    private fun fingerprint(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun typeOf(uri: Uri, intentType: String?): String {
        val declared = resolver.getType(uri)?.lowercase() ?: intentType?.lowercase() ?: ""
        if (declared != "image/*" && declared != "*/*" && declared != "application/octet-stream" && declared.isNotBlank()) return declared
        val name = displayName(uri)?.lowercase() ?: ""
        return when {
            name.endsWith(".pdf") -> "application/pdf"
            name.endsWith(".png") -> "image/png"
            name.endsWith(".jpg") || name.endsWith(".jpeg") -> "image/jpeg"
            name.endsWith(".heic") || name.endsWith(".heif") -> "image/heic"
            name.endsWith(".webp") -> "image/webp"
            else -> declared
        }
    }

    private fun displayName(uri: Uri): String? {
        var cursor: Cursor? = null
        return try {
            cursor = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor?.moveToFirst() == true) cursor.getString(0) else null
        } catch (_: Exception) { null } finally { cursor?.close() }
    }

    private fun safeName(original: String?, extension: String, multiple: Boolean): String {
        val fallback = if (multiple) "shared-images" else "shared-document"
        val stem = original?.substringBeforeLast('.', original)?.replace(Regex("[^A-Za-z0-9._-]"), "_")
            ?.trim('.', '_', '-')?.take(72).orEmpty().ifBlank { fallback }
        return "$stem.$extension"
    }

    private fun createPdf(uris: List<Uri>, target: File) {
        val document = PdfDocument()
        try {
            uris.forEachIndexed { index, uri ->
                val bitmap = decodePage(uri)
                try {
                    val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
                    val canvas: Canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val scale = min(547f / bitmap.width, 794f / bitmap.height)
                    val width = bitmap.width * scale
                    val height = bitmap.height * scale
                    canvas.drawBitmap(bitmap, null, RectF((595 - width) / 2, (842 - height) / 2,
                        (595 + width) / 2, (842 + height) / 2), null)
                    document.finishPage(page)
                } finally { bitmap.recycle() }
            }
            FileOutputStream(target).use { output -> document.writeTo(output); output.fd.sync() }
        } finally { document.close() }
    }

    private fun decodePage(uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri).use { input ->
            if (input == null) throw IllegalArgumentException(context.getString(R.string.share_could_not_read))
            BitmapFactory.decodeStream(input, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
            throw IllegalArgumentException(context.getString(R.string.share_unsupported))
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > 3000) inSampleSize *= 2
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = resolver.openInputStream(uri).use { input ->
            if (input == null) null else BitmapFactory.decodeStream(input, null, options)
        } ?: throw IllegalArgumentException(context.getString(R.string.share_unsupported))
        val orientation = try {
            resolver.openInputStream(uri).use { input ->
                if (input == null) ExifInterface.ORIENTATION_NORMAL else ExifInterface(input)
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        }
        if (matrix.isIdentity) return bitmap
        val corrected = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        bitmap.recycle()
        return corrected
    }

    companion object {
        private val PENDING_NAME = Regex("[0-9a-fA-F-]{36}__[A-Za-z0-9._-]+\\.(pdf|png|jpg|jpeg)")

        fun incomingUris(intent: Intent): List<Uri> {
            if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) return emptyList()
            val uris = linkedSetOf<Uri>()
            if (intent.action == Intent.ACTION_SEND) {
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(uris::add)
            } else {
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.forEach(uris::add)
            }
            intent.clipData?.let { clip ->
                for (index in 0 until clip.itemCount) clip.getItemAt(index).uri?.let(uris::add)
            }
            return uris.toList()
        }
    }
}
