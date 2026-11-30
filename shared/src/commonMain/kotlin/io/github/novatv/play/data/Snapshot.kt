package io.github.novatv.play.data

import io.github.novatv.play.platform.dataDir
import io.github.novatv.play.platform.logW

/**
 * The start-up snapshot: a small library with only what the first screens show — your favourite and recent channels,
 * the top of the channel list, Continue watching and the newest films and series, and every category — read in a
 * fraction of a second when the app opens (the full library, hundreds of thousands of entries, takes seconds on a
 * Fire TV and replaces it once read). Written whenever the full library is in. Same format as [LibraryCache].
 */
object Snapshot {
    /** Channels from the top of the list (Live TV's "All channels" opens there). */
    private const val TOP_CHANNELS = 400
    private const val NEW_ITEMS = 40

    fun file(sourceId: String) = dataDir() / "snap_${sourceId.filter { it.isLetterOrDigit() }}.bin"

    fun read(sourceId: String): Library? = runCatching { LibraryCache.read(file(sourceId))?.first }.getOrNull()

    /** [lib]'s snapshot, saved for the next start. Blocking (sorting a big library takes a moment). */
    fun write(sourceId: String, lib: Library, store: Store) {
        if (lib.channels.isEmpty()) return
        runCatching { LibraryCache.write(file(sourceId), of(sourceId, lib, store)) }.onFailure { logW("snapshot", it) }
    }

    internal fun of(sourceId: String, lib: Library, store: Store): Library {
        // The app's keys for this playlist: "ch:<source>:<id>", "mv:…", "se:…", "ep:<source>:<series>:<episode>".
        fun ids(prefix: String, keys: Collection<String>) = keys.filter { it.startsWith("$prefix:$sourceId:") }
            .map { it.removePrefix("$prefix:$sourceId:") }.toSet()
        val mine = ids("ch", store.favourites) + ids("ch", store.recentChannels)
        val channels = (lib.channels.sortedBy { it.number }.take(TOP_CHANNELS) + lib.channels.filter { it.id in mine }).distinctBy { it.id }
        val resume = store.continueWatching.map { it.key }
        val films = ids("mv", store.favourites) + ids("mv", resume)
        val movies = (lib.movies.filter { it.id in films } + lib.movies.sortedByDescending { it.added }.take(NEW_ITEMS)).distinctBy { it.id }
        val shows = ids("se", store.favourites) + resume.filter { it.startsWith("ep:$sourceId:") }.map { it.split(':').getOrElse(2) { "" } }
        val series = (lib.series.filter { it.id in shows } + lib.series.sortedByDescending { it.added }.take(NEW_ITEMS)).distinctBy { it.id }
        return Library(lib.liveCategories, channels, lib.movieCategories, movies, lib.seriesCategories, series, lib.epgUrl)
    }
}
