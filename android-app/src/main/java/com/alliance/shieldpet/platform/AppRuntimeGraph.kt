package com.alliance.shieldpet.platform

import android.content.Context
import com.alliance.shieldpet.data.local.GuardianDatabase
import com.alliance.shieldpet.data.local.GuardianPrivateDatabase
import com.alliance.shieldpet.data.local.PlannerRepository
import com.alliance.shieldpet.data.sync.SupabaseSyncClient
import com.alliance.shieldpet.domain.DayCalendarEngine
import com.alliance.shieldpet.domain.FeedSurfaceClassifier
import com.alliance.shieldpet.domain.ObservableDayTracker
import com.alliance.shieldpet.domain.SessionCoordinator
import com.alliance.shieldpet.domain.SupportedFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

class AppRuntimeGraph private constructor(appContext: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val clock = SystemMonotonicClock
    val database = GuardianDatabase.getInstance(appContext)
    val privateDatabase = GuardianPrivateDatabase.getInstance(appContext)
    val repository = PlannerRepository(database, privateDatabase, clock)
    val syncClient = SupabaseSyncClient(appContext, repository)

    val dayTracker = ObservableDayTracker(clock, DayCalendarEngine.DEFAULT_ZONE)
    val classifier = FeedSurfaceClassifier()
    val sessionCoordinator = SessionCoordinator(
        clock = clock,
        localDeviceId = syncClient.getLocalDeviceId(),
        classifier = classifier
    )

    val shield = ShieldStore(appContext)
    val reminder = BedtimeReminder(appContext)
    @Volatile var coverEnabled = false
    @Volatile var shadowMode = false

    init {
        appScope.launch(Dispatchers.IO) {
            val schedule = shield.rules.map { it.releaseTime to it.skippedNight }.distinctUntilChanged()
            combine(repository.dao.observeBedtimePlan(), schedule) { plan, _ -> plan }.collect { plan ->
                shield.plan.value = plan
                reminder.refresh(plan, shield.rules.value)
            }
        }
        appScope.launch(Dispatchers.IO) {
            val prefs = repository.ensureInitialized()
            dayTracker.updateZoneProspectively(DayCalendarEngine.parseZoneOrDefault(prefs.timeZoneId))
            coverEnabled = prefs.feedCoverFeatureFlagEnabled
            shadowMode = prefs.shadowFeedMode
            refreshClassifierFromPrefs(prefs.enabledFeedsCsv, prefs.explicitAppWidePackagesJson)

            // Recover any active Study/Work/Wind-down session persisted prior to process death or restart
            val recoverable = repository.loadRecoverableSessionPair()
            if (recoverable != null) {
                val restored = sessionCoordinator.restorePersistedSession(recoverable.first, recoverable.second)
                if (restored.isActiveOnDevice && restored.state == com.alliance.shieldpet.domain.SessionLifecycleState.RUNNING) {
                    com.alliance.shieldpet.GuardianMonitorService.startIfSessionActive(appContext)
                }
            }

            // Run read-only legacy snapshot inspection & idempotent import on startup before user writes
            val rawLegacy = LegacySnapshotCollector.collectNativeLegacySnapshots(appContext)
            if (rawLegacy.isNotEmpty()) {
                repository.importLegacySnapshotsIdempotent(
                    snapshots = rawLegacy,
                    fallbackTodayKey = dayTracker.todayKey.value
                )
            }
        }
    }

    fun refreshClassifierFromPrefs(enabledCsv: String, appWideJson: String) {
        val feeds = enabledCsv.split(",")
            .mapNotNull { token ->
                runCatching { SupportedFeed.valueOf(token.trim()) }.getOrNull()
            }
            .toSet()
        classifier.enabledFeeds = feeds
        val appWideMap = mutableMapOf<String, String>()
        runCatching {
            val obj = JSONObject(appWideJson)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                appWideMap[k.lowercase()] = obj.optString(k, k)
            }
        }
        classifier.explicitAppWidePackages = appWideMap
    }

    companion object {
        @Volatile
        private var INSTANCE: AppRuntimeGraph? = null

        fun get(context: Context): AppRuntimeGraph {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppRuntimeGraph(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
