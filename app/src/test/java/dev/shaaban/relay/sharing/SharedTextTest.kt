package dev.shaaban.relay.sharing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedTextTest {
    @Test
    fun plainLinkIsReturnedUnchanged() {
        listOf(
            "https://example.com",
            "http://example.com/path",
            "HTTPS://Example.com/Path",
            "https://example.com:8080/a?b=c&d=e#section",
            "https://en.wikipedia.org/wiki/Mercury_(planet)",
            "https://example.com/search?q=what?",
            "https://example.com/redirect?to=https://other.com/page",
            "https://example.com/page#:~:text=hello",
        ).forEach { assertEquals(it, linkOrNull(it)) }
    }

    @Test
    fun surroundingWhitespaceIsIgnored() {
        assertEquals("https://example.com/a_(b)", linkOrNull(" \n https://example.com/a_(b) \n"))
    }

    @Test
    fun linkWithOtherTextReturnsNull() {
        listOf(
            "Page title https://example.com/a",
            "Page title\nhttps://example.com/a",
            "https://example.com/a Page title",
            "https://example.com/a\nPage title",
            "See https://example.com/a for more",
            "(https://example.com/a)",
            "https://first.com https://second.com",
        ).forEach { assertNull(it, linkOrNull(it)) }
    }

    @Test
    fun textWithoutWebLinkReturnsNull() {
        listOf(
            "",
            "   ",
            "just some text",
            "example.com",
            "www.example.com",
            "https://",
            "ftp://example.com/file",
            "javascript:alert(1)",
            "mailto:someone@example.com",
        ).forEach { assertNull(it, linkOrNull(it)) }
    }

    @Test
    fun linkThatCannotBeOpenedReturnsNull() {
        assertNull(linkOrNull("https://user@example.com"))
        assertNull(linkOrNull("https://example.com/" + "a".repeat(100_000)))
    }

    @Test
    fun chromeSelectionKeepsOnlySelectedText() {
        val shared = "\"first line\nsecond \"quoted\" line\"\n https://example.com/page#:~:text=first,line"
        val text = withoutChromePageLink(shared)
        assertEquals("first line\nsecond \"quoted\" line", text)
        assertNull(linkOrNull(text))
    }

    @Test
    fun linkSelectedInChromeIsReturned() {
        val shared = "\"https://selected.com/a\"\n https://example.com/page#:~:text=selected"
        assertEquals("https://selected.com/a", linkOrNull(withoutChromePageLink(shared)))
    }

    @Test
    fun otherSharedTextIsOnlyTrimmed() {
        listOf(
            "just some text",
            "\"quoted text\"",
            "\"A quote\" https://example.com/a",
            "https://example.com/page#:~:text=hello",
        ).forEach { assertEquals(it, withoutChromePageLink(" $it\n")) }
    }
}
