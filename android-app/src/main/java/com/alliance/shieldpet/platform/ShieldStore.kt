package com.alliance.shieldpet.platform

import android.content.Context
import com.alliance.shieldpet.data.local.BedtimePlanEntity
import com.alliance.shieldpet.domain.QuietHours
import com.alliance.shieldpet.domain.ShieldRules
import com.alliance.shieldpet.domain.SocialApp
import com.alliance.shieldpet.domain.VisitCheckpoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalTime
import java.time.ZoneId

fun BedtimePlanEntity.hours(end: LocalTime): QuietHours? = runCatching {
    QuietHours(
        LocalTime.parse(plannedLocalTimeHm), end,
        daysOfWeekCsv.split(',').map { it.toInt() }.toSet(), ZoneId.of(timeZoneId)
    )
}.getOrNull()

// These device-specific rules and checkpoints are outside the planner sync
// tables and the database-only Android backup allowlist.
class ShieldStore(context: Context) {
    private val prefs = context.getSharedPreferences("shield_local", Context.MODE_PRIVATE)
    private fun apps(key: String, fallback: Set<SocialApp> = emptySet()): Set<SocialApp> {
        val ids = prefs.getStringSet(key, null) ?: return fallback
        return SocialApp.values().filterTo(mutableSetOf()) { it.packageId in ids }
    }

    private val mutableRules = MutableStateFlow(
        ShieldRules(
            everyday = prefs.getBoolean("everyday", false),
            selected = apps("selected", ShieldRules().selected),
            alwaysBlocked = apps("always"),
            panicUntil = prefs.getLong("panicUntil", 0L),
            panicMinutes = prefs.getInt("panicMinutes", 15),
            bedtimeEnabled = prefs.getBoolean("bedtime", false),
            releaseTime = LocalTime.ofSecondOfDay(prefs.getLong("endSec", 7 * 3600L)),
            skippedNight = prefs.getString("skip", null),
            chromeEnabled = prefs.getBoolean("chrome", false),
            domains = prefs.getStringSet("domains", null)?.toSet().orEmpty(),
            phrases = prefs.getStringSet("phrases", null)?.toSet().orEmpty(),
            autoPanic = prefs.getBoolean("auto", false)
        )
    )
    val rules = mutableRules.asStateFlow()
    val connected = MutableStateFlow(false)
    val plan = MutableStateFlow<BedtimePlanEntity?>(null)

    @Synchronized
    fun update(change: (ShieldRules) -> ShieldRules) {
        val next = change(mutableRules.value)
        if (next == mutableRules.value) return
        prefs.edit()
            .putBoolean("everyday", next.everyday)
            .putStringSet("selected", next.selected.map { it.packageId }.toSet())
            .putStringSet("always", next.alwaysBlocked.map { it.packageId }.toSet())
            .putLong("panicUntil", next.panicUntil)
            .putInt("panicMinutes", next.panicMinutes)
            .putBoolean("bedtime", next.bedtimeEnabled)
            .putLong("endSec", next.releaseTime.toSecondOfDay().toLong())
            .putString("skip", next.skippedNight)
            .putBoolean("chrome", next.chromeEnabled)
            .putStringSet("domains", next.domains)
            .putStringSet("phrases", next.phrases)
            .putBoolean("auto", next.autoPanic)
            .apply()
        mutableRules.value = next
    }

    fun startPanic(minutes: Int) = update { it.startPanic(System.currentTimeMillis(), minutes) }

    fun endPanic() = update { it.copy(panicUntil = 0) }

    @Synchronized
    fun clearLocalData() {
        prefs.edit().clear().apply()
        mutableRules.value = ShieldRules()
    }

    fun hasVisit() = prefs.contains("visitLast")
    fun loadVisit() = if (hasVisit()) VisitCheckpoint(
        prefs.getLong("visitRemaining", 0), prefs.getBoolean("extended", false), prefs.getLong("visitLast", 0)
    ) else null

    fun saveVisit(visit: VisitCheckpoint) {
        prefs.edit().putLong("visitLast", visit.lastSeen)
            .putLong("visitRemaining", visit.remaining)
            .putBoolean("extended", visit.extended).apply()
    }
}
