package com.alliance.shieldpet.domain

import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

// Whole-app choices are intentionally restricted to social apps. Calls, Android
// settings and our own recovery controls can never become targets.
enum class SocialApp(val label: String, val packageId: String, val hosts: Set<String>) {
    INSTAGRAM("Instagram", "com.instagram.android", setOf("instagram.com")),
    YOUTUBE("YouTube", "com.google.android.youtube", setOf("youtube.com", "youtu.be")),
    FACEBOOK("Facebook", "com.facebook.katana", setOf("facebook.com", "fb.watch")),
    SNAPCHAT("Snapchat", "com.snapchat.android", setOf("snapchat.com")),
    PINTEREST("Pinterest", "com.pinterest", setOf("pinterest.com")),
    X("X", "com.twitter.android", setOf("x.com", "twitter.com"))
}

data class QuietHours(
    val start: LocalTime,
    val end: LocalTime,
    val weekdays: Set<Int>,
    val zone: ZoneId
) {
    init {
        require(start != end && weekdays.isNotEmpty() && weekdays.all { it in 0..6 })
    }

    fun activeNight(now: Instant): LocalDate? {
        val local = now.atZone(zone)
        val date = local.toLocalDate()
        val time = local.toLocalTime()
        val night = when {
            start < end && time >= start && time < end -> date
            start > end && time >= start -> date
            start > end && time < end -> date.minusDays(1)
            else -> return null
        }
        return night.takeIf { it.dayOfWeek.value % 7 in weekdays }
    }

    fun nextReminder(now: Instant, leadMinutes: Long, skip: String?): Instant? {
        val today = now.atZone(zone).toLocalDate()
        return (0L..8L).asSequence()
            .map { today.plusDays(it) }
            .filter { it.dayOfWeek.value % 7 in weekdays && it.toString() != skip }
            .map { it.atTime(start).atZone(zone).minusMinutes(leadMinutes).toInstant() }
            .firstOrNull { it > now }
    }
}

data class ShieldRules(
    val everyday: Boolean = false,
    val selected: Set<SocialApp> = setOf(SocialApp.INSTAGRAM, SocialApp.YOUTUBE),
    val alwaysBlocked: Set<SocialApp> = emptySet(),
    val panicUntil: Long = 0L,
    val panicMinutes: Int = 15,
    val protectPanic: Boolean = false,
    val bedtimeEnabled: Boolean = false,
    val releaseTime: LocalTime = LocalTime.of(7, 0),
    val skippedNight: String? = null,
    val chromeEnabled: Boolean = false,
    val domains: Set<String> = emptySet(),
    val phrases: Set<String> = emptySet(),
    val autoPanic: Boolean = false
) {
    fun changesPaused(now: Long) = protectPanic && now < panicUntil

    fun mayEndPanic(now: Long, elapsed: Long, request: PanicExitRequest?): Boolean =
        !changesPaused(now) || (request != null && request.deadline == panicUntil &&
            request.secondsLeft(elapsed) == 0L)

    fun startPanic(now: Long, minutes: Int = panicMinutes): ShieldRules {
        require(minutes in setOf(5, 15, 30))
        if (selected.isEmpty() || panicUntil > now) return this
        return copy(panicMinutes = minutes, panicUntil = now + minutes * 60_000L)
    }

    fun appBlock(app: SocialApp?, now: Instant, hours: QuietHours?): BlockReason? {
        if (app == null) return null
        if (app in selected && now.toEpochMilli() < panicUntil) return BlockReason.PANIC
        if (app in alwaysBlocked) return BlockReason.ALWAYS
        if (bedtimeEnabled && app in selected) {
            val night = hours?.activeNight(now)
            if (night != null && night.toString() != skippedNight) return BlockReason.BEDTIME
        }
        return null
    }
}

/** A deliberate in-app exit. Leaving the screen discards the pending request. */
data class PanicExitRequest(val deadline: Long, val startedElapsed: Long) {
    fun secondsLeft(elapsed: Long): Long {
        val waited = (elapsed - startedElapsed).coerceAtLeast(0L)
        return ((30_000L - waited).coerceAtLeast(0L) + 999L) / 1_000L
    }
}

data class ShieldDecision(
    val app: SocialApp?,
    val block: BlockReason?,
    val startPanic: Boolean,
    val matchedContent: Boolean
)

fun ShieldRules.decide(
    app: SocialApp?,
    site: SiteDecision?,
    now: Instant,
    hours: QuietHours?,
    alreadyMatched: Boolean
): ShieldDecision {
    val destination = site.takeIf { chromeEnabled }
    val target = app ?: destination?.socialApp
    val matched = destination?.restricted == true
    return ShieldDecision(
        app = target,
        block = if (matched) BlockReason.CONTENT else appBlock(target, now, hours),
        startPanic = matched && !alreadyMatched && autoPanic && selected.isNotEmpty() && now.toEpochMilli() >= panicUntil,
        matchedContent = matched
    )
}

enum class BlockReason { PANIC, BEDTIME, ALWAYS, CONTENT }

data class SiteDecision(val socialApp: SocialApp?, val restricted: Boolean)

/** Evaluate one committed, visible Chrome destination in memory. The result
 * contains no URL, query, page text or matched word. */
object DestinationRules {
    private val hostname = Regex("""(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}""")
    private val separators = Regex("""[^\p{L}\p{N}]+""")

    fun validDomain(value: String) = hostname.matches(value)
    fun normalize(value: String) = value.lowercase().replace(separators, " ").trim()
    private fun String.belongsTo(domain: String) = this == domain || endsWith(".$domain")

    fun evaluate(address: String, rules: ShieldRules): SiteDecision? {
        if (!rules.chromeEnabled || address.isBlank() || address.length > 4096) return null
        val uri = runCatching {
            URI(if ("://" in address) address else "https://$address")
        }.getOrNull() ?: return null
        if (uri.scheme !in setOf("https", "http") || uri.userInfo != null) return null
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
        val app = SocialApp.values().find { site -> site.hosts.any { host.belongsTo(it) } }
        if (rules.domains.any { host.belongsTo(it) }) return SiteDecision(app, true)
        val query = if ((host.belongsTo("google.com") || host.belongsTo("google.co.in")) && uri.path == "/search") {
            val encoded = uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("q=") }?.drop(2)
            encoded?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
        } else null
        val words = " " + normalize(host + " " + uri.path.orEmpty() + " " + query.orEmpty()) + " "
        return SiteDecision(app, rules.phrases.any { term -> term.isNotBlank() && " $term " in words })
    }
}

data class VisitCheckpoint(val remaining: Long, val extended: Boolean, val lastSeen: Long)

/** An everyday visit survives app switches and restarts. Only confirmed feed
 * time consumes it. Fifteen consecutive minutes away start a new visit. */
class EverydayVisit(private var saved: VisitCheckpoint? = null) {
    companion object { const val RESET_AFTER = 15 * 60_000L }

    private fun engine() = FeedBudgetEngine(
        sessionUuid = "everyday",
        initialAllowanceMs = saved?.remaining ?: FeedBudgetEngine.DEFAULT_ALLOWANCE_MS,
        initialExtensionUsed = saved?.extended ?: false
    )

    private var budget = engine()
    private var inside = false

    fun observe(classification: SurfaceClassification, pkg: String, elapsed: Long, now: Long): FeedAllowanceSnapshot {
        if (!inside && classification is SurfaceClassification.FeedActive) {
            val last = saved?.lastSeen
            if (last != null && now - last >= RESET_AFTER) {
                saved = null
                budget = engine()
            }
        }
        val wasInside = inside
        inside = classification is SurfaceClassification.FeedActive
        val snapshot = budget.onObservation(classification, pkg, elapsed)
        if (inside || wasInside) save(snapshot, now)
        return snapshot
    }

    fun extend(elapsed: Long, now: Long) {
        if (inside && budget.snapshot().shouldShowCover) {
            budget.grantSingleExtension(elapsed)
            save(budget.snapshot(), now)
        }
    }

    fun checkpoint() = saved
    private fun save(snapshot: FeedAllowanceSnapshot, now: Long) {
        saved = VisitCheckpoint(snapshot.remainingAllowanceMs, snapshot.extensionUsed, now)
    }
}
