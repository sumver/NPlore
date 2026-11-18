package com.twig.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wrap guard depends on finding the longest line without splitting/copying the whole
 * document: a 1 MB file is one pass, not a 1 MB list of substrings.
 */
class LongLineWrapTest {

    @Test
    fun `longest line is measured between newlines`() {
        assertEquals(5, TextViewerActivity.longestLineLength("ab\nabcde\nxy"))
        assertEquals(3, TextViewerActivity.longestLineLength("abc"))
        assertEquals(0, TextViewerActivity.longestLineLength(""))
        assertEquals(4, TextViewerActivity.longestLineLength("aaaa\n\nbbbb\n"))
    }

    @Test
    fun `a markdown image line is over the wrap threshold`() {
        val base64 = "A".repeat(TextViewerActivity.MAX_WRAP_LINE + 1)
        val text = "# title\n\n![img](data:image/png;base64,$base64)\n"
        assertTrue(TextViewerActivity.longestLineLength(text) > TextViewerActivity.MAX_WRAP_LINE)
    }
}
