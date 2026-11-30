package io.github.novatv.play.sports

import io.github.novatv.play.json.JSONArray
import io.github.novatv.play.json.JSONObject

/**
 * The Sports list as last read, kept on the device: shown the moment the app opens (with the scores as they were),
 * while ESPN is asked for fresh ones, instead of an empty Sports tab for the few seconds that takes.
 */
object SavedGames {
    fun toJson(events: List<SportEvent>): String = JSONArray(events.map { e ->
        JSONObject().put("id", e.id).put("lg", league(e.league)).put("sub", e.subtitle).put("t", e.title).put("st", e.start)
            .put("s", e.state.name).put("d", e.detail).put("h", e.home?.let(::side)).put("a", e.away?.let(::side))
            .put("b", JSONArray(e.broadcasts)).put("v", e.venue).put("sum", e.summary).put("el", e.espnLeague)
    }).toString()

    fun fromJson(text: String): List<SportEvent> {
        val a = JSONArray(text)
        return (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                SportEvent(o.getString("id"), league(o.getJSONObject("lg")), o.str("sub"), o.optString("t"), o.optLong("st"),
                    State.valueOf(o.optString("s", "PRE")), o.optString("d"), o.optJSONObject("h")?.let(::side), o.optJSONObject("a")?.let(::side),
                    o.optJSONArray("b")?.let { b -> (0 until b.length()).map { b.getString(it) } }.orEmpty(), o.str("v"), o.str("sum"), o.str("el"))
            }.getOrNull()
        }
    }

    private fun JSONObject.str(k: String): String? = if (opt(k) != null) optString(k).ifEmpty { null } else null

    private fun league(l: League) = JSONObject().put("id", l.id).put("sp", l.sport.name).put("n", l.name).put("p", l.path)
        .put("h", l.header).put("c", l.country)

    private fun league(o: JSONObject): League = Catalog.league(o.getString("id"))
        ?: League(o.getString("id"), Sport.valueOf(o.getString("sp")), o.optString("n"), o.str("p"), o.str("h"), o.optString("c"))

    private fun side(s: Side) = JSONObject().put("id", s.id).put("n", s.name).put("s", s.short).put("a", s.abbr).put("l", s.logo)
        .put("sc", s.score).put("c", s.color).put("w", s.winner)

    private fun side(o: JSONObject) = Side(o.optString("id"), o.optString("n"), o.optString("s"), o.optString("a"), o.str("l"),
        o.str("sc"), o.str("c"), if (o.opt("w") != null) o.optBoolean("w") else null)
}
