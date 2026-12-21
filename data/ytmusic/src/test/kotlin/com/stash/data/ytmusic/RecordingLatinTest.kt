package com.stash.data.ytmusic

import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingLatinTest {
    @Test fun matchingKeepsLatinAccentFolding() {
        assertTrue(RecordingEquivalence.sameTitle("Águas de Março", "Aguas de Marco"))
    }
}
