package pl.lambada.songsync.data.remote.lyrics_providers.spotify

import android.util.Log
import dev.turingcomplete.kotlinonetimepassword.HmacAlgorithm
import dev.turingcomplete.kotlinonetimepassword.TimeBasedOneTimePasswordConfig
import dev.turingcomplete.kotlinonetimepassword.TimeBasedOneTimePasswordGenerator
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import pl.lambada.songsync.domain.model.SongInfo
import pl.lambada.songsync.domain.model.lyrics_providers.spotify.TrackSearchResult
import pl.lambada.songsync.domain.model.lyrics_providers.spotify.WebPlayerTokenResponse
import pl.lambada.songsync.util.EmptyQueryException
import pl.lambada.songsync.util.NoTrackFoundException
import pl.lambada.songsync.util.TrackCandidate
import pl.lambada.songsync.util.TrackMatcher
import pl.lambada.songsync.util.networking.Ktor.client
import pl.lambada.songsync.util.networking.Ktor.json
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

@Serializable
data class SecretData(
    val secret: List<Int>,
    val version: Int
)

class SpotifyAPI {
    private val webPlayerURL = "https://open.spotify.com/"
    private val baseURL = "https://api-partner.spotify.com/pathfinder/v1/query"

    // TOTP variables
    private var totpSecret: ByteArray? = null
    private var totpVer: Int = 0
    private var totpGenerator: TimeBasedOneTimePasswordGenerator? = null

    // Request headers
    private val reqHeaders = mapOf(
        "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/127.0.0.0 Safari/537.36",
        "Origin" to "https://open.spotify.com",
        "Referer" to "https://open.spotify.com/",
    )

    // Token data (guarded by tokenLock)
    private val tokenLock = Mutex()
    private var spotifyToken = ""
    private var tokenExpiryTime: Long = 0

    /**
     * Fetches secret data from GitHub and initializes TOTP. A failed fetch leaves the generator unset so the
     * next call retries instead of caching a broken state.
     */
    private suspend fun initializeTOTP() {
        if (totpGenerator != null) return

        val response = client.get("https://raw.githubusercontent.com/xyloflake/spot-secrets-go/refs/heads/main/secrets/secretBytes.json")
        if (response.status.value !in 200..299) {
            throw IOException("Spotify secrets request failed (HTTP ${response.status.value})")
        }
        val secretDataList = json.decodeFromString<List<SecretData>>(response.bodyAsText(Charsets.UTF_8))
        val lastSecretData = secretDataList.lastOrNull()
            ?: throw IOException("Spotify secrets response was empty")

        totpSecret = toSecret(lastSecretData.secret)
        totpVer = lastSecretData.version

        totpGenerator = TimeBasedOneTimePasswordGenerator(
            totpSecret!!,
            TimeBasedOneTimePasswordConfig(
                30L,
                TimeUnit.SECONDS,
                6,
                HmacAlgorithm.SHA1
            )
        )

        Log.d("SpotifyAPI", "TOTP initialized with version: $totpVer")
    }

    /**
     * Converts secret data to ByteArray
     */
    private fun toSecret(data: List<Int>): ByteArray {
        val mappedData = data.mapIndexed { index, value ->
            value xor ((index % 33) + 9)
        }

        val dataString = mappedData.joinToString("")
        val hexData = dataString.toByteArray(StandardCharsets.UTF_8)
            .joinToString("") { "%02x".format(it) }

        return hexData.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    /**
     * Gets the server time from the Spotify API, in milliseconds. Falls back to local time if the endpoint
     * answers with an unexpected shape so a schema change does not break token refresh.
     */
    private suspend fun getServerTime(): Long {
        val response = client.get(webPlayerURL + "api/server-time") {
            reqHeaders.forEach { (key, value) -> header(key, value) }
        }
        if (response.status.value !in 200..299) return System.currentTimeMillis()

        val body = response.bodyAsText(Charsets.UTF_8)
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val seconds = root["serverTime"]?.jsonPrimitive?.longOrNull
                ?: root["server_time"]?.jsonPrimitive?.longOrNull
            seconds?.let { it * 1000 }
        }.getOrNull() ?: System.currentTimeMillis()
    }

    /**
     * Generates a TOTP code using the server time.
     * @return A Pair containing the timestamp and the TOTP code.
     */
    private suspend fun getTsAndTOTP(): Pair<Long, String> {
        if (totpGenerator == null) {
            initializeTOTP()
        }

        val serverTime = getServerTime()
        return Pair(serverTime, totpGenerator!!.generate(serverTime))
    }

    private fun tokenExpired(): Boolean =
        spotifyToken.isEmpty() || System.currentTimeMillis() >= tokenExpiryTime

    /**
     * Refreshes the access token by sending a request to the Spotify API.
     * @param force If true, forces a token refresh even if the current token is still valid.
     */
    suspend fun refreshToken(force: Boolean = false) {
        tokenLock.withLock {
            if (!force && !tokenExpired()) return

            val totp = getTsAndTOTP()
            val response = client.get(webPlayerURL + "api/token") {
                reqHeaders.forEach { (key, value) -> header(key, value) }
                parameter("reason", "init")
                parameter("productType", "mobile-web-player")
                parameter("ts", totp.first)
                parameter("totp", totp.second)
                parameter("totpVer", totpVer)
            }
            val responseBody = response.bodyAsText(Charsets.UTF_8)
            if (response.status.value !in 200..299) {
                throw IOException("Spotify token request failed (HTTP ${response.status.value})")
            }

            val token = runCatching {
                json.decodeFromString<WebPlayerTokenResponse>(responseBody)
            }.getOrNull() ?: throw IOException("Spotify token response could not be parsed")

            spotifyToken = token.accessToken
            tokenExpiryTime = token.accessTokenExpirationTimestampMs
                .takeIf { it > 0 }
                ?: (System.currentTimeMillis() + 30 * 60 * 1000L)
        }
    }

    /**
     * Gets song information from the Spotify API.
     * @param query The SongInfo object with songName and artistName fields filled.
     * @param offset (optional) The offset used for trying to find a better match or searching again.
     * @return The SongInfo object containing the song information, including its duration in milliseconds.
     */
    suspend fun getSongInfo(query: SongInfo, offset: Int? = 0): SongInfo {
        val searchTerm = "${query.songName.orEmpty()} ${query.artistName.orEmpty()}".trim()
        if (searchTerm.isBlank()) throw EmptyQueryException()

        if (tokenExpired()) refreshToken()

        // searchTerm goes into the GraphQL variables as plain text (it is URL-encoded once with the rest of
        // the variables). Encoding it separately double-encoded spaces and degraded Spotify's matching.
        val variables = buildJsonObject {
            put("searchTerm", searchTerm)
            put("offset", 0)
            put("limit", ((offset ?: 0) + 10).coerceAtMost(50))
            put("numberOfTopResults", 20)
            put("includeAudiobooks", false)
        }.toString()
        val extensions = """{"persistedQuery":{"version":1,"sha256Hash":"1d021289df50166c61630e02f002ec91182b518e56bcd681ac6b0640390c0245"}}"""

        val encodedVariables = URLEncoder.encode(variables, StandardCharsets.UTF_8.toString()).replace("+", "%20")
        val encodedExtensions = URLEncoder.encode(extensions, StandardCharsets.UTF_8.toString()).replace("+", "%20")

        var lastStatus = 0
        repeat(2) { attempt ->
            val response = client.get(
                "$baseURL?operationName=searchTracks&variables=$encodedVariables&extensions=$encodedExtensions"
            ) {
                reqHeaders.forEach { (key, value) -> header(key, value) }
                header("Authorization", "Bearer $spotifyToken")
                header("Accept", "application/json")
            }
            val responseBody = response.bodyAsText(Charsets.UTF_8)
            lastStatus = response.status.value

            if (lastStatus == 401 || lastStatus == 403) {
                // Token was refused before its stated expiry: refresh once and retry.
                if (attempt == 0) {
                    refreshToken(force = true)
                    return@repeat
                }
                throw IOException("Spotify search was unauthorized (HTTP $lastStatus)")
            }
            if (lastStatus !in 200..299) {
                throw IOException("Spotify search failed (HTTP $lastStatus)")
            }

            val result = runCatching { json.decodeFromString<TrackSearchResult>(responseBody) }.getOrNull()
                ?: throw IOException("Spotify search response could not be parsed")
            val items = result.data.searchV2.tracksV2.items
            if (items.isEmpty()) throw NoTrackFoundException()

            val candidates = items.map { item ->
                val track = item.item.data
                val artists = track.artists.items.joinToString(", ") { it.profile.name }
                val albumArtURL = track.albumOfTrack.coverArt.sources.firstOrNull()?.url
                val spotifyURL = "https://open.spotify.com/track/${track.id}"
                val durationMs = track.duration.totalMilliseconds.toLong()
                TrackCandidate(
                    value = SongInfo(
                        songName = track.name,
                        artistName = artists,
                        songLink = spotifyURL,
                        albumCoverLink = albumArtURL,
                        durationMs = durationMs
                    ),
                    title = track.name,
                    artist = artists,
                    durationMs = durationMs
                )
            }
            return TrackMatcher.rank(query, candidates).getOrNull(offset ?: 0)
                ?: throw NoTrackFoundException()
        }
        throw IOException("Spotify search failed (HTTP $lastStatus)")
    }
}
