package com.stash.feature.search.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class UnicodeKeyTest {
    @Test fun latinAccentsAndNonLatinVowelMarks() {
        assertEquals("joao gilberto", searchTextKey(" João   Gilbérto "))
        assertEquals("संगीत", searchTextKey("संगीत"))
    }
}
