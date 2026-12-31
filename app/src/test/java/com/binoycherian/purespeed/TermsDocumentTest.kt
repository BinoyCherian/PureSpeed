package com.binoycherian.purespeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TermsDocumentTest {
    private fun blocks(folder: String) = File("src/main/res/$folder/terms.txt").readText().trim().split("\n\n")

    @Test fun frenchHasTheSameSectionsAsEnglish() {
        assertEquals(blocks("raw").size, blocks("raw-fr").size)
    }

    @Test fun theDocsPageSaysWhatTheAppSays() {
        val page = File("../docs/terms-of-use.md").readText()
        (blocks("raw") + blocks("raw-fr")).forEach { block ->
            assertTrue(block, page.contains(block.substringAfter('\n')))
        }
    }
}
