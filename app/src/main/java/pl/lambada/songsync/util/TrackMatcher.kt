package pl.lambada.songsync.util

import pl.lambada.songsync.domain.model.SongInfo
import kotlin.math.abs

/** One search hit before it is turned into a provider [SongInfo]. */
data class TrackCandidate<T>(
    val value: T,
    val title: String?,
    val artist: String?,
    val durationMs: Long?,
)

/**
 * Ranks provider search hits against the local query. Duration is only a soft preference (from
 * provider track metadata, never from the LRC timestamps): lyrics may end early in a track with
 * an instrumental outro, so lyric coverage is deliberately not scored here.
 */
object TrackMatcher {
    private val whitespace = Regex("\\s+")

    fun <T> rank(query: SongInfo, candidates: List<TrackCandidate<T>>): List<T> {
        return candidates
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<TrackCandidate<T>>> { score(query, it.value) }
                    .thenBy { it.index }
            )
            .map { it.value.value }
    }

    fun <T> best(query: SongInfo, candidates: List<TrackCandidate<T>>): T? =
        rank(query, candidates).firstOrNull()

    fun score(query: SongInfo, candidate: TrackCandidate<*>): Double {
        val queryTitle = normalize(query.songName)
        val queryArtist = normalize(query.artistName)
        val title = normalize(candidate.title)
        val artist = normalize(candidate.artist)

        var score = 0.0

        if (queryTitle.isNotEmpty() && title.isNotEmpty()) {
            score += when {
                title == queryTitle -> 6.0
                title.contains(queryTitle) || queryTitle.contains(title) -> 4.0
                else -> 2.0 * tokenOverlap(queryTitle, title)
            }
        }
        if (queryArtist.isNotEmpty() && artist.isNotEmpty()) {
            score += when {
                artist == queryArtist -> 2.0
                artist.contains(queryArtist) || queryArtist.contains(artist) -> 1.0
                else -> tokenOverlap(queryArtist, artist)
            }
        }

        val queryDuration = query.durationMs?.takeIf { it > 0 }
        val candidateDuration = candidate.durationMs?.takeIf { it > 0 }
        if (queryDuration != null && candidateDuration != null) {
            val diff = abs(queryDuration - candidateDuration)
            score += when {
                diff <= 5_000L -> 3.0
                diff <= 15_000L -> 1.5
                diff <= 30_000L -> 0.0
                else -> -2.5
            }
        }
        return score
    }

    private fun tokenOverlap(a: String, b: String): Double {
        val left = a.split(whitespace).filter { it.isNotBlank() }.toSet()
        val right = b.split(whitespace).filter { it.isNotBlank() }.toSet()
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val common = left.intersect(right).size
        return common.toDouble() / maxOf(left.size, right.size)
    }

    private fun normalize(value: String?): String =
        value.orEmpty().lowercase().replace(whitespace, " ").trim()
}
