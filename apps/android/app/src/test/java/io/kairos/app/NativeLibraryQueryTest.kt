package io.kairos.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeLibraryQueryTest {
    @Test fun highlightPlainWordsButNotSearchOperators() {
        val result = nativeSearchHit("Enel Energia · MAV", "enel mav tag:private")
        assertEquals(listOf("Enel", "MAV"), result.spanStyles.map { result.text.substring(it.start, it.end) })
        assertEquals(0, nativeSearchHit("tag:private", "tag:private").spanStyles.size)
    }

    @Test fun refreshPreservesResultsUntilSearchIsSubmitted() {
        val state = NativeState().apply {
            appliedSearch = "tax"
            search = "rent"
            selectedIds = listOf("one", "two")
            selectionMode = true
        }
        fun clear() { state.selectedIds = emptyList(); state.selectionMode = false }
        state.prepareLibrarySearch("documents", true, ::clear)
        assertEquals("tax", state.appliedSearch)
        assertEquals("rent", state.search)
        assertEquals(listOf("one", "two"), state.selectedIds)
        assertEquals(true, state.selectionMode)
        state.prepareLibrarySearch("documents", false, ::clear)
        assertEquals("rent", state.appliedSearch)
        assertEquals(emptyList<String>(), state.selectedIds)
        assertEquals(false, state.selectionMode)
    }
}
