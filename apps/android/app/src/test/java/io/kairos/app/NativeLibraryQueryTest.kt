package io.kairos.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeLibraryQueryTest {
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
