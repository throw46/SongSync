package pl.lambada.songsync.util

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory health tracker for lyrics providers. Failures put a provider into a temporary
 * cooldown so batch runs and "All providers" stop hammering a rate-limited or broken service;
 * a successful (or merely reachable) lookup clears the cooldown immediately.
 */
object ProviderHealthRegistry {
    const val COOLING_DOWN_ERROR = "Cooling down"

    /** When false, cooldown state is kept for diagnostics but providers are always queried. */
    @Volatile
    var backoffEnabled: Boolean = true

    private const val BASE_COOLDOWN_MS = 30_000L
    private const val RATE_LIMIT_COOLDOWN_MS = 120_000L
    private const val MAX_COOLDOWN_MS = 300_000L

    data class Snapshot(
        val provider: Providers,
        val successes: Int,
        val notFound: Int,
        val failures: Int,
        val consecutiveFailures: Int,
        val lastError: String?,
        val lastLatencyMs: Long?,
        val cooldownRemainingMs: Long,
    )

    private data class State(
        var successes: Int = 0,
        var notFound: Int = 0,
        var failures: Int = 0,
        var consecutiveFailures: Int = 0,
        var lastError: String? = null,
        var lastLatencyMs: Long? = null,
        var cooldownUntil: Long = 0L,
    )

    private val states = ConcurrentHashMap<Providers, State>()

    fun recordSuccess(provider: Providers, latencyMs: Long) {
        val state = states.getOrPut(provider) { State() }
        synchronized(state) {
            state.successes++
            state.consecutiveFailures = 0
            state.cooldownUntil = 0L
            state.lastError = null
            state.lastLatencyMs = latencyMs
        }
    }

    /** Provider answered normally but had no matching track or timed lyrics. Still reachable. */
    fun recordNotFound(provider: Providers, latencyMs: Long) {
        val state = states.getOrPut(provider) { State() }
        synchronized(state) {
            state.notFound++
            state.consecutiveFailures = 0
            state.cooldownUntil = 0L
            state.lastError = null
            state.lastLatencyMs = latencyMs
        }
    }

    fun recordFailure(provider: Providers, error: Throwable?, latencyMs: Long) {
        recordFailure(provider, error?.message?.takeIf { it.isNotBlank() } ?: error?.javaClass?.simpleName ?: "Error", latencyMs)
    }

    fun recordFailure(provider: Providers, message: String, latencyMs: Long = 0L) {
        val state = states.getOrPut(provider) { State() }
        synchronized(state) {
            state.failures++
            state.consecutiveFailures++
            val base = if (isRateLimit(message)) RATE_LIMIT_COOLDOWN_MS else BASE_COOLDOWN_MS
            val cooldown = (base * state.consecutiveFailures).coerceAtMost(MAX_COOLDOWN_MS)
            state.cooldownUntil = if (backoffEnabled) SystemClock.elapsedRealtime() + cooldown else 0L
            state.lastError = message
            if (latencyMs > 0) state.lastLatencyMs = latencyMs
        }
    }

    fun cooldownRemainingMs(provider: Providers, now: Long = SystemClock.elapsedRealtime()): Long {
        val state = states[provider] ?: return 0L
        synchronized(state) {
            return (state.cooldownUntil - now).coerceAtLeast(0L)
        }
    }

    fun isCoolingDown(provider: Providers): Boolean =
        backoffEnabled && cooldownRemainingMs(provider) > 0L

    fun resetCooldowns() {
        states.values.forEach { state ->
            synchronized(state) { state.cooldownUntil = 0L }
        }
    }

    fun snapshot(): List<Snapshot> {
        val now = SystemClock.elapsedRealtime()
        return Providers.entries.filter { it != Providers.ALL }.map { provider ->
            val state = states[provider]
            if (state == null) {
                Snapshot(provider, 0, 0, 0, 0, null, null, 0L)
            } else synchronized(state) {
                Snapshot(
                    provider = provider,
                    successes = state.successes,
                    notFound = state.notFound,
                    failures = state.failures,
                    consecutiveFailures = state.consecutiveFailures,
                    lastError = state.lastError,
                    lastLatencyMs = state.lastLatencyMs,
                    cooldownRemainingMs = (state.cooldownUntil - now).coerceAtLeast(0L),
                )
            }
        }
    }

    private fun isRateLimit(message: String): Boolean {
        val lower = message.lowercase()
        return "429" in lower ||
            "too many requests" in lower ||
            "rate limit" in lower ||
            "ratelimit" in lower ||
            "quota" in lower
    }
}
