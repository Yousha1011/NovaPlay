package io.github.novatv.play.sports

import io.github.novatv.play.data.Channel
import kotlin.test.Test
import kotlin.test.assertEquals

/** "Watch on your channels": 24/7 channels, then club and league channels, then event feeds. */
class ChannelOrderTest {
    private val league = League("ita.1", Sport.FOOTBALL, "Serie A")
    private val game = SportEvent("ita.1:1", league, null, "Lecce v Atalanta", 0L, State.PRE, "",
        Side("1", "Lecce", "Lecce", "LEC", null, null, null, null), Side("2", "Atalanta", "Atalanta", "ATA", null, null, null, null), emptyList(), null)
    private fun a(name: String, why: String) = Airing(Channel(name, name, null, "c", null, null, 1), null, why)

    @Test fun twentyFourSevenThenClubThenFeeds() {
        val list = listOf(
            a("GB: DAZN PPV 23 | Lecce vs. Atalanta", "Match feed"),
            a("UK: SERIE A - ATALANTA 4K", "In your TV guide"),
            a("UK: DAZN HD", "In your TV guide"),
            a("Mine", Matcher.PICKED),
            a("IT: SKY DAZN 1 4K", "In your TV guide"),
        )
        assertEquals(listOf("Mine", "UK: DAZN HD", "IT: SKY DAZN 1 4K", "UK: SERIE A - ATALANTA 4K", "GB: DAZN PPV 23 | Lecce vs. Atalanta"),
            Matcher.channelOrder(list, game).map { it.channel.name })
    }
}
