package io.ripiano.app

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Review before upload for photos received via Share or the Photos picker: filter, auto-crop, Send or Cancel.
 * The images are already copied durably (see [SharedImport.stageReview]), so a recreated activity simply reopens
 * the oldest waiting session. Image work runs on one process-wide thread, so a Send started by a destroyed
 * activity always finishes before a new activity looks at the same session.
 */
internal class NativePhotoReview(
    context: Context,
    private val shared: SharedImport,
    /** Called on the main thread after Send queued a document. */
    private val onQueued: () -> Unit,
    private val onCancelled: () -> Unit,
    /** No review is waiting (a Send interrupted by a restart may just have been completed): retry uploads. */
    private val onIdle: () -> Unit,
) {
    private val store = PhotoEnhanceStore(context)
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger(0)
    private val cancelRequested = AtomicBoolean(false)
    private var closed = false

    // Only touched on the worker thread.
    private var sources: List<Bitmap> = emptyList()
    private var quads: List<PageQuad?> = emptyList()

    var session by mutableStateOf<PhotoReviewSession?>(null)
        private set
    var filter by mutableStateOf(store.filter)
        private set
    var autoCrop by mutableStateOf(store.autoCrop)
        private set
    var previews by mutableStateOf<List<Bitmap?>>(emptyList())
        private set
    var cropFound by mutableStateOf<List<Boolean>>(emptyList())
        private set
    var selected by mutableIntStateOf(0)
    var preparing by mutableStateOf(false)
        private set
    var sending by mutableStateOf(false)
        private set
    var progress by mutableIntStateOf(0)
        private set
    var error by mutableStateOf("")
        private set

    /** Reopens the oldest waiting review, if any (start-up, recreation, or after the previous one closes). */
    fun restore() {
        val ticket = generation.get()
        work({ shared.reviewSessions() }) { result ->
            if (session != null || ticket != generation.get()) return@work
            result.onSuccess { sessions ->
                val next = sessions.firstOrNull()
                if (next != null) open(next) else onIdle()
            }
        }
    }

    /** Shows a freshly staged session, unless another review is open (it then waits its turn). */
    fun offer(staged: PhotoReviewSession) {
        if (session == null) open(staged)
    }

    fun chooseFilter(value: PhotoFilter) {
        if (sending || value == filter) return
        filter = value
        store.filter = value
        render()
    }

    fun chooseAutoCrop(value: Boolean) {
        if (sending || value == autoCrop) return
        autoCrop = value
        store.autoCrop = value
        render()
    }

    fun send() {
        val current = session ?: return
        if (sending || preparing) return
        sending = true
        progress = 0
        error = ""
        cancelRequested.set(false)
        val ticket = generation.get()
        val chosen = filter
        val crop = autoCrop
        work({
            shared.finishReview(current, chosen, crop, quads, cancelRequested::get) { done ->
                main.post { if (!closed && ticket == generation.get()) progress = done }
            }
        }) { result ->
            if (ticket != generation.get()) return@work
            sending = false
            result.onSuccess { reset(); onQueued(); restore() }
                .onFailure { failure ->
                    if (failure is CancellationException) discard(current)
                    else error = failure.message ?: ""
                }
        }
    }

    fun cancel() {
        val current = session ?: return
        if (sending) { cancelRequested.set(true); return }
        discard(current)
    }

    /** Stops callbacks into a destroyed activity. Work already running (e.g. Send) still completes on disk. */
    fun close() { closed = true }

    private fun discard(current: PhotoReviewSession) {
        reset()
        work({ shared.cancelReview(current) }) { onCancelled(); restore() }
    }

    private fun reset() {
        generation.incrementAndGet()
        session = null
        previews = emptyList()
        cropFound = emptyList()
        selected = 0
        preparing = false
        sending = false
        progress = 0
        error = ""
        WORKER.execute { sources = emptyList(); quads = emptyList() }
    }

    private fun open(next: PhotoReviewSession) {
        val ticket = generation.incrementAndGet()
        session = next
        selected = 0
        error = ""
        previews = List(next.pages.size) { null }
        cropFound = List(next.pages.size) { false }
        preparing = true
        work({
            val loaded = next.pages.indices.map { shared.reviewPreview(next, it, PageDetector.DETECT_SIDE) }
            sources = loaded
            quads = loaded.map { bitmap ->
                PageDetector.detect(bitmap)?.scaled(1f / bitmap.width, 1f / bitmap.height)
            }
            quads.map { it != null }
        }) { result ->
            if (ticket != generation.get()) return@work
            result.onSuccess { found -> cropFound = found; render() }.onFailure {
                preparing = false
                error = it.message ?: ""
            }
        }
    }

    /** Recomputes the previews for the current filter and crop choice, page by page. */
    private fun render() {
        val current = session ?: return
        val ticket = generation.incrementAndGet()
        val chosen = filter
        val crop = autoCrop
        preparing = true
        work({
            sources.forEachIndexed { index, source ->
                if (ticket != generation.get()) return@work
                val preview = PhotoEnhancer.process(source, if (crop) quads.getOrNull(index) else null, chosen,
                    PageDetector.DETECT_SIDE)
                main.post {
                    if (!closed && ticket == generation.get() && session === current)
                        previews = previews.toMutableList().also { if (index < it.size) it[index] = preview }
                }
            }
        }) { result ->
            if (ticket != generation.get()) return@work
            preparing = false
            result.onFailure { error = it.message ?: "" }
        }
    }

    private fun <T> work(block: () -> T, done: (Result<T>) -> Unit) {
        WORKER.execute {
            val result = runCatching(block)
            main.post { if (!closed) done(result) }
        }
    }

    private companion object {
        val WORKER = Executors.newSingleThreadExecutor()
    }
}

@Composable
internal fun PhotoReviewScreen(review: NativePhotoReview, modifier: Modifier = Modifier) {
    val session = review.session ?: return
    BackHandler { review.cancel() }
    val pages = session.pages.size
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.photo_review_title), style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.photo_review_help), color = Tone.muted, style = MaterialTheme.typography.bodyMedium)
        val index = review.selected.coerceIn(0, pages - 1)
        PagePreview(review.previews.getOrNull(index), stringResource(R.string.photo_page, index + 1, pages))
        if (pages > 1) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(review.previews) { page, bitmap ->
                val label = stringResource(R.string.photo_page, page + 1, pages)
                val isSelected = page == index
                Box(Modifier.size(56.dp, 72.dp).clip(RoundedCornerShape(6.dp))
                    .border(BorderStroke(if (isSelected) 3.dp else 1.dp, if (isSelected) Tone.accent else Tone.divider),
                        RoundedCornerShape(6.dp))
                    .background(Tone.card)
                    .semantics { contentDescription = label; selected = isSelected }
                    .clickable(role = Role.Tab) { review.selected = page },
                    contentAlignment = Alignment.Center) {
                    if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize().padding(3.dp),
                        contentScale = ContentScale.Fit)
                }
            }
        }
        if (review.autoCrop && !review.preparing && review.cropFound.getOrNull(index) == false)
            Text(stringResource(R.string.photo_no_edges), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
        ReviewControls(review, pages)
    }
}

@Composable
private fun ColumnScope.PagePreview(bitmap: Bitmap?, label: String) {
    Box(Modifier.fillMaxWidth().weight(1f).heightIn(min = 160.dp).clip(RoundedCornerShape(10.dp))
        .background(Tone.selected).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        if (bitmap == null) CircularProgressIndicator(color = Tone.accent)
        else Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize().padding(8.dp), contentScale = ContentScale.Fit)
    }
}

@Composable
private fun ReviewControls(review: NativePhotoReview, pages: Int) {
    val filters = listOf(
        PhotoFilter.ORIGINAL to stringResource(R.string.photo_filter_original),
        PhotoFilter.ENHANCED to stringResource(R.string.photo_filter_enhanced),
        PhotoFilter.GRAYSCALE to stringResource(R.string.photo_filter_grayscale),
        PhotoFilter.BLACK_WHITE to stringResource(R.string.photo_filter_bw))
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        filters.forEach { (value, label) ->
            FilterChip(selected = review.filter == value, onClick = { review.chooseFilter(value) },
                label = { Text(label) }, enabled = !review.sending, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(review.autoCrop, enabled = !review.sending, role = Role.Switch) { review.chooseAutoCrop(it) },
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.photo_auto_crop), fontWeight = FontWeight.Medium)
            Text(stringResource(R.string.photo_auto_crop_help), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
        }
        Switch(review.autoCrop, null, enabled = !review.sending)
    }
    if (review.sending) {
        Text(stringResource(R.string.photo_processing, review.progress.coerceAtMost(pages), pages), color = Tone.muted)
        LinearProgressIndicator(progress = { review.progress / pages.toFloat() }, Modifier.fillMaxWidth(),
            color = Tone.accent, trackColor = Tone.divider)
    } else if (review.preparing) {
        Text(stringResource(R.string.photo_preparing), color = Tone.muted)
    }
    if (review.error.isNotBlank()) Text(review.error, color = Tone.danger)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(review::cancel, Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
        Button(review::send, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !review.sending && !review.preparing) {
            Text(stringResource(R.string.photo_send))
        }
    }
}
