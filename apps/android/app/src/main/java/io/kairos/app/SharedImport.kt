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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.CancellationException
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

    private fun decodePage(uri: Uri): Bitmap = decodeOriented({ resolver.openInputStream(uri) }, 3000)

    /**
     * Decodes with a power-of-two inSampleSize so the long side is at most [maxSide] (bounding memory on 12–50 MP
     * photos) and applies the EXIF orientation.
     */
    private fun decodeOriented(open: () -> InputStream?, maxSide: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { input ->
            if (input == null) throw IllegalArgumentException(context.getString(R.string.share_could_not_read))
            BitmapFactory.decodeStream(input, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
            throw IllegalArgumentException(context.getString(R.string.share_unsupported))
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > maxSide) inSampleSize *= 2
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = open().use { input ->
            if (input == null) null else BitmapFactory.decodeStream(input, null, options)
        } ?: throw IllegalArgumentException(context.getString(R.string.share_unsupported))
        val orientation = try {
            open().use { input ->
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

    // ---- Photo review ("Enhance") ----
    //
    // Images go to photo-review/<id>/ first: copied durably, but not queued and not uploaded until the person
    // presses Send. <id> becomes the pending file's UUID, which is also the upload's idempotency key, so one review
    // yields exactly one document. A "sent" marker written before the queued file appears makes Send crash-safe.

    /** Whether every shared item is an image (those go through review; a single PDF does not). */
    fun isImageShare(intent: Intent): Boolean {
        val uris = incomingUris(intent)
        return uris.isNotEmpty() && uris.all { typeOf(it, intent.type).startsWith("image/") }
    }

    /** Copies shared or picked images into a new review session. Nothing is queued yet. */
    fun stageReview(uris: List<Uri>, intentType: String?, origin: String, username: String): PhotoReviewSession {
        if (uris.isEmpty()) throw IllegalArgumentException(context.getString(R.string.share_unsupported))
        if (uris.size > maxItems) throw IllegalArgumentException(context.getString(R.string.share_too_many))
        val types = uris.map { typeOf(it, intentType) }
        if (types.any { !it.startsWith("image/") }) throw IllegalArgumentException(context.getString(R.string.share_unsupported))
        val id = UUID.randomUUID().toString()
        val root = reviewRoot()
        if (!root.exists() && !root.mkdirs()) throw IllegalStateException(context.getString(R.string.share_could_not_read))
        val staging = File(root, "$id.staging")
        val ready = File(root, id)
        try {
            if (!staging.mkdirs()) throw IllegalStateException(context.getString(R.string.share_could_not_read))
            uris.forEachIndexed { index, uri ->
                val page = File(staging, "page-%02d.img".format(index))
                resolver.openInputStream(uri).use { input ->
                    if (input == null) throw IllegalStateException(context.getString(R.string.share_could_not_read))
                    copyLimited(input, page, MAX_PHOTO_BYTES)
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(page.path, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
                    throw IllegalArgumentException(context.getString(R.string.share_unsupported))
            }
            val stem = safeName(if (uris.size == 1) displayName(uris.single()) else null, "x", uris.size > 1).removeSuffix(".x")
            val meta = org.json.JSONObject().put("origin", origin).put("account", username).put("name", stem)
                .put("type", if (uris.size == 1) types.single() else "").put("pages", uris.size)
                .put("created", System.currentTimeMillis())
            writeDurably(File(staging, META), meta.toString().toByteArray(Charsets.UTF_8))
            if (!staging.renameTo(ready)) throw IllegalStateException(context.getString(R.string.share_could_not_read))
            return readSession(ready) ?: throw IllegalStateException(context.getString(R.string.share_could_not_read))
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
    }

    /**
     * Review sessions waiting for Send or Cancel, oldest first. Sessions whose Send already passed the point of
     * no return are completed and removed; abandoned partial copies older than a day are deleted.
     */
    fun reviewSessions(): List<PhotoReviewSession> {
        val dirs = reviewRoot().listFiles { file -> file.isDirectory } ?: return emptyList()
        val sessions = mutableListOf<PhotoReviewSession>()
        dirs.forEach { dir ->
            if (dir.name.endsWith(".staging")) {
                if (System.currentTimeMillis() - dir.lastModified() > 24L * 60 * 60 * 1000) dir.deleteRecursively()
                return@forEach
            }
            val session = readSession(dir)
            if (session == null) { dir.deleteRecursively(); return@forEach }
            if (File(dir, SENT).exists()) { completeSent(session); return@forEach }
            sessions += session
        }
        return sessions.sortedBy { it.created }
    }

    fun cancelReview(session: PhotoReviewSession) {
        partialFor(session)?.delete()
        session.dir.deleteRecursively()
    }

    /** Small oriented copy of one page for preview and page detection. */
    fun reviewPreview(session: PhotoReviewSession, index: Int, maxSide: Int): Bitmap {
        val page = session.pages[index]
        val bitmap = decodeOriented({ FileInputStream(page) }, maxSide * 2)
        val fitted = PhotoEnhancer.fit(bitmap, maxSide)
        if (fitted !== bitmap) bitmap.recycle()
        return fitted
    }

    /**
     * Builds the document for [session] and queues it. [quads] are the detected page outlines (normalised), used
     * only when [autoCrop] is on. Throws [CancellationException] (leaving nothing queued) if [cancelled] turns true
     * before the document is queued.
     */
    fun finishReview(session: PhotoReviewSession, filter: PhotoFilter, autoCrop: Boolean, quads: List<PageQuad?>,
                     cancelled: () -> Boolean, progress: (Int) -> Unit): File {
        val directory = directory(session.origin, session.account)
        if (!directory.exists() && !directory.mkdirs()) throw IllegalStateException(context.getString(R.string.share_could_not_read))
        val crop = { index: Int -> if (autoCrop) quads.getOrNull(index) else null }
        val rawType = session.type.takeIf { it in setOf("image/jpeg", "image/jpg", "image/png") }
        val keepOriginal = session.pages.size == 1 && filter == PhotoFilter.ORIGINAL && crop(0) == null &&
            rawType != null && session.pages.single().length() <= maxBytes
        val extension = if (keepOriginal) (if (rawType == "image/png") "png" else "jpg") else "pdf"
        val target = File(directory, "${session.id}__${session.name}.$extension")
        val partial = File(directory, target.name + ".part")
        try {
            if (keepOriginal) {
                FileInputStream(session.pages.single()).use { copyLimited(it, partial, maxBytes) }
                progress(1)
            } else {
                FileOutputStream(partial).use { output ->
                    val writer = ImagePdfWriter(output.buffered())
                    session.pages.forEachIndexed { index, page ->
                        if (cancelled()) throw CancellationException()
                        val source = decodeOriented({ FileInputStream(page) }, 3000)
                        val processed = PhotoEnhancer.process(source, crop(index), filter, PhotoEnhancer.PAGE_MAX_SIDE)
                        if (processed !== source) source.recycle()
                        try { writer.addPage(processed, monochrome = filter == PhotoFilter.BLACK_WHITE) }
                        finally { processed.recycle() }
                        progress(index + 1)
                    }
                    writer.finish()
                    output.flush()
                    output.fd.sync()
                }
            }
            if (partial.length() == 0L) throw IllegalStateException(context.getString(R.string.share_could_not_read))
            if (partial.length() > maxBytes) throw IllegalArgumentException(context.getString(R.string.share_too_large))
            if (cancelled()) throw CancellationException()
            // Point of no return: from here a restart completes the queueing instead of reopening the review.
            writeDurably(File(session.dir, SENT), byteArrayOf())
        } catch (error: Throwable) {
            partial.delete()
            throw error
        }
        if (!partial.renameTo(target)) throw IllegalStateException(context.getString(R.string.share_could_not_read))
        session.dir.deleteRecursively()
        return target
    }

    private fun completeSent(session: PhotoReviewSession) {
        val partial = partialFor(session)
        if (partial != null && !partial.renameTo(File(partial.parentFile, partial.name.removeSuffix(".part")))) return
        session.dir.deleteRecursively()
    }

    private fun partialFor(session: PhotoReviewSession): File? = directory(session.origin, session.account)
        .listFiles { file -> file.isFile && file.name.startsWith(session.id + "__") && file.name.endsWith(".part") }
        ?.firstOrNull()

    private fun readSession(dir: File): PhotoReviewSession? = try {
        val meta = org.json.JSONObject(File(dir, META).readText(Charsets.UTF_8))
        UUID.fromString(dir.name)
        val count = meta.getInt("pages")
        val pages = (0 until count).map { File(dir, "page-%02d.img".format(it)) }
        if (count < 1 || pages.any { !it.isFile }) null
        else PhotoReviewSession(dir.name, dir, meta.optString("origin"), meta.optString("account"),
            meta.optString("name").ifBlank { "shared-images" }, meta.optString("type"), pages, meta.optLong("created"))
    } catch (_: Exception) { null }

    private fun reviewRoot() = File(context.filesDir, "photo-review")

    private fun copyLimited(input: InputStream, target: File, limit: Long) {
        FileOutputStream(target).use { output ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > limit) throw IllegalArgumentException(context.getString(R.string.share_too_large))
                output.write(buffer, 0, count)
            }
            output.fd.sync()
        }
        if (target.length() == 0L) throw IllegalStateException(context.getString(R.string.share_could_not_read))
    }

    private fun writeDurably(target: File, bytes: ByteArray) {
        val partial = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(partial).use { it.write(bytes); it.fd.sync() }
        if (!partial.renameTo(target)) throw IllegalStateException(context.getString(R.string.share_could_not_read))
    }

    companion object {
        private const val META = "meta.json"
        private const val SENT = "sent"
        private const val MAX_PHOTO_BYTES = 64L * 1024 * 1024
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

/** Images copied for review; [id] becomes the queued document's UUID and upload idempotency key. */
internal data class PhotoReviewSession(
    val id: String,
    val dir: File,
    val origin: String,
    val account: String,
    val name: String,
    val type: String,
    val pages: List<File>,
    val created: Long,
)
