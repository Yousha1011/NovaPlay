package io.github.novatv.play.sports

import io.github.novatv.play.data.Programme
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Only the live broadcast counts as a channel showing a game: not "coming up" cards, replays, or late listings. */
class LiveListingTest {
    private val league = League("eng.1", Sport.FOOTBALL, "Premier League")
    private val kickOff = 1_000_000_000_000L
    private val game = SportEvent("eng.1:1", league, null, "Leeds United v Coventry City", kickOff, State.PRE, "", null, null, emptyList(), null)
    private fun at(minutes: Int, title: String) = Programme("ch", kickOff + minutes * 60_000L, kickOff + (minutes + 120) * 60_000L, title, null, null)
    private fun ok(p: Programme) = Matcher.liveListing(p, game)

    @Test fun theMatchAtKickOff() {
        assertTrue(ok(at(-5, "Leeds / Coventry City")))
        assertTrue(ok(at(0, "Live Premier League: Leeds v Coventry")))
        assertTrue(ok(at(25, "Leeds United v Coventry City")))
    }

    @Test fun notCardsReplaysOrLateShowings() {
        assertFalse(ok(at(-5, "A venir : Leeds / Coventry")))
        assertFalse(ok(at(110, "Terminé : Leeds / Coventry")))
        assertFalse(ok(at(55, "Leeds / Coventry City")))           // an hour in: not the live game
        assertFalse(ok(at(0, "Next: Leeds v Coventry")))
        assertFalse(ok(at(0, "Premier League Highlights: Leeds v Coventry")))
        assertFalse(ok(at(0, "Leeds v Coventry (R)")))
        assertTrue(ok(at(0, "Nextgen Cup: Leeds v Coventry")))      // "Next" only as a word of its own
    }

    @Test fun onlyGameOfItsCompetitionThen() {
        fun g(id: String, mins: Int, lg: League = league) = SportEvent(id, lg, null, id, kickOff + mins * 60_000L, State.PRE, "", null, null, emptyList(), null)
        val other = League("esp.1", Sport.FOOTBALL, "LaLiga")
        // Ipswich v Villa alone at 12:30 (a LaLiga game then doesn't count; another PL game two hours later doesn't either).
        assertTrue(Matcher.onlyGameThen(game, listOf(game, g("laliga", 0, other), g("later", 120))))
        // Two Premier League games kicking off together: a "Live: Premier League" listing could be either.
        assertFalse(Matcher.onlyGameThen(game, listOf(game, g("same time", 0))))
        assertFalse(Matcher.onlyGameThen(game, emptyList()))
    }
}
