package io.github.novatv.play.data

import kotlin.test.Test
import kotlin.test.assertEquals

class ChannelLanguageTest {
    private fun of(name: String, group: String? = null) = ChannelLanguage.of(name, group)

    @Test fun namedOutright() {
        assertEquals("Hindi", of("IN: Star Sports 1 Hindi"))
        assertEquals("Tamil", of("Sony Ten 3 TAMIL HD"))
        assertEquals("Arabic", of("beIN Sports 1 (Arabic)"))
        assertEquals("English", of("IN: Star Sports 1 English", "India Sports"))
    }

    @Test fun fromCountry() {
        assertEquals("English", of("UK: Sky Sports Main Event"))
        assertEquals("Arabic", of("AR | beIN Sports 2"))
        assertEquals("French", of("FR - Canal+ Sport"))
        assertEquals("Urdu", of("PTV Sports", "PK: Pakistan"))
        assertEquals("English", of("Fox Cricket", "Australia Sports"))
    }

    @Test fun noGuess() {
        assertEquals(null, of("IN: Sony Sports 1"))
        assertEquals(null, of("Willow HD"))
        assertEquals(null, of("ESPN"))
    }
}
