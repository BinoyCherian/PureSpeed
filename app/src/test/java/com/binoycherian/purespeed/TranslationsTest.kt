package com.binoycherian.purespeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class TranslationsTest {
    /** Every text of a language file, with the values that are filled in, such as %1$s. */
    private fun placeholders(folder: String): Map<String, List<String>> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$folder/strings.xml"))
        val nodes = document.documentElement.childNodes
        return (0 until nodes.length).map { nodes.item(it) }.filter { it.attributes != null }.associate { node ->
            node.attributes.getNamedItem("name").nodeValue to
                Regex("""%\d\$[sd]""").findAll(node.textContent).map { it.value }.distinct().sorted().toList()
        }
    }

    @Test fun everyLanguageHasEveryTextWithTheSameValues() {
        val folders = File("src/main/res").list()!!.filter { it.startsWith("values-") }
        assertTrue(folders.size >= 14)
        folders.forEach { assertEquals(it, placeholders("values"), placeholders(it)) }
    }

    @Test fun theLanguagePickerOffersExactlyTheTranslatedLanguages() {
        val translated = File("src/main/res").list()!!.filter { it.startsWith("values-") }
            .map { it.removePrefix("values-") } + "en"
        assertEquals(translated.sorted(), APP_LANGUAGES.sorted())
        val listed = Regex("android:name=\"([a-z]+)\"")
            .findAll(File("src/main/res/xml/locales_config.xml").readText()).map { it.groupValues[1] }.toList()
        assertEquals(listed.sorted(), APP_LANGUAGES.sorted())
    }
}
