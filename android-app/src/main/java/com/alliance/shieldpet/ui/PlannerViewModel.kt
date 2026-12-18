package com.alliance.shieldpet.ui

import android.app.Application
import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alliance.shieldpet.GuardianMonitorService
import com.alliance.shieldpet.data.local.BedtimeEntryEntity
import com.alliance.shieldpet.data.local.BedtimePlanEntity
import com.alliance.shieldpet.data.local.FocusPresetEntity
import com.alliance.shieldpet.data.local.FocusSessionEntity
import com.alliance.shieldpet.data.local.GoalEntity
import com.alliance.shieldpet.data.local.HabitDayCheckInEntity
import com.alliance.shieldpet.data.local.HabitEntity
import com.alliance.shieldpet.data.local.MigrationAttemptEntity
import com.alliance.shieldpet.data.local.PlannerRepository
import com.alliance.shieldpet.data.local.PrivateJournalEntity
import com.alliance.shieldpet.data.local.ProfilePreferencesEntity
import com.alliance.shieldpet.data.local.QuickCaptureEntity
import com.alliance.shieldpet.data.local.SyncConflictEntity
import com.alliance.shieldpet.data.local.TaskDayEntryEntity
import com.alliance.shieldpet.data.local.TaskEntity
import com.alliance.shieldpet.data.local.VoiceReflectionEntity
import com.alliance.shieldpet.data.sync.OutboxSyncWorker
import com.alliance.shieldpet.data.sync.PairingChallengeInfo
import com.alliance.shieldpet.data.sync.SyncRunResult
import com.alliance.shieldpet.domain.ActiveSessionSnapshot
import com.alliance.shieldpet.domain.BecomingRulesEngine
import com.alliance.shieldpet.domain.CheckInLevel
import com.alliance.shieldpet.domain.DayCalendarEngine
import com.alliance.shieldpet.domain.FocusPreset
import com.alliance.shieldpet.domain.SessionTransitionResult
import com.alliance.shieldpet.domain.TaskDayStatus
import com.alliance.shieldpet.domain.WeeklyReviewSummary
import com.alliance.shieldpet.platform.AppRuntimeGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.util.UUID

enum class MainTab {
    SHIELD,
    TODAY,
    FOCUS,
    HISTORY,
    SETTINGS
}

data class PlannerUiMessage(
    val text: String,
    val isError: Boolean = false,
    val undoActionLabel: String? = null,
    val onUndo: (suspend () -> Unit)? = null
)

data class PlannerUiState(
    val todayKey: String = "2026-12-06",
    val selectedHistoryDayKey: String = "2026-12-06",
    val preferences: ProfilePreferencesEntity? = null,
    val presets: List<FocusPreset> = FocusPreset.builtInDefaults(),
    val activeTasks: List<TaskEntity> = emptyList(),
    val todayTaskEntries: Map<String, TaskDayEntryEntity> = emptyMap(),
    val allHabits: List<HabitEntity> = emptyList(),
    val scheduledTodayHabitUuids: Set<String> = emptySet(),
    val allCheckIns: List<HabitDayCheckInEntity> = emptyList(),
    val quickCaptures: List<QuickCaptureEntity> = emptyList(),
    val focusSessions: List<FocusSessionEntity> = emptyList(),
    val bedtimePlan: BedtimePlanEntity? = null,
    val bedtimeEntries: List<BedtimeEntryEntity> = emptyList(),
    val activeGoals: List<GoalEntity> = emptyList(),
    val journals: List<PrivateJournalEntity> = emptyList(),
    val voiceReflections: List<VoiceReflectionEntity> = emptyList(),
    val pendingOutboxCount: Int = 0,
    val conflicts: List<SyncConflictEntity> = emptyList(),
    val migrationAttempts: List<MigrationAttemptEntity> = emptyList(),
    val activeSession: ActiveSessionSnapshot? = null,
    val overallStreakDays: Int = 0,
    val isFeedAccessibilityEnabled: Boolean = false,
    val weeklyReview: WeeklyReviewSummary? = null,
    val activePairingChallenge: PairingChallengeInfo? = null,
    val message: PlannerUiMessage? = null
) {
    val openInboxCount: Int
        get() = quickCaptures.count { it.status == "OPEN" }

    val useBedtimeDarkTheme: Boolean
        get() = activeSession?.isWindDown == true && (preferences?.bedtimeDarkThemeEnabled != false)
}

class PlannerViewModel(application: Application) : AndroidViewModel(application) {

    private val graph = AppRuntimeGraph.get(application)
    val shield = graph.shield
    val reminder = graph.reminder
    private val repository: PlannerRepository = graph.repository

    private val _selectedTab = MutableStateFlow(MainTab.SHIELD)
    val selectedTab: StateFlow<MainTab> = _selectedTab.asStateFlow()

    private val _isAccessibilityOn = MutableStateFlow(checkAccessibilityServiceEnabled(application))
    private val _weeklyReview = MutableStateFlow<WeeklyReviewSummary?>(null)
    private val _pairingChallenge = MutableStateFlow<PairingChallengeInfo?>(null)
    private val _uiMessage = MutableStateFlow<PlannerUiMessage?>(null)

    val uiState: StateFlow<PlannerUiState> = combine(
        graph.dayTracker.todayKey,
        graph.dayTracker.selectedHistoryDayKey,
        repository.dao.observePreferences(),
        repository.dao.observeActivePresets(),
        repository.dao.observeActiveTasks()
    ) { today, histSel, prefs, presetEntities, tasks ->
        Tuple5(today, histSel ?: today, prefs, presetEntities, tasks)
    }.combine(
        combine(
            repository.dao.observeAllHabits(),
            repository.dao.observeAllHabitSchedules(),
            repository.dao.observeAllHabitCheckIns(),
            repository.dao.observeQuickCaptures(),
            repository.dao.observeAllFocusSessions()
        ) { habits, schedules, checkIns, captures, sessions ->
            Tuple5(habits, schedules, checkIns, captures, sessions)
        }
    ) { partA, partB ->
        Pair(partA, partB)
    }.combine(
        combine(
            repository.dao.observeBedtimePlan(),
            repository.dao.observeBedtimeEntries(),
            repository.dao.observeActiveGoals(),
            repository.privateDao.observeJournals(),
            repository.privateDao.observeVoiceReflections()
        ) { bPlan, bEntries, goals, journals, voices ->
            Tuple5(bPlan, bEntries, goals, journals, voices)
        }
    ) { prev, partC ->
        Triple(prev.first, prev.second, partC)
    }.combine(
        combine(
            repository.dao.observePendingOutboxCount(),
            repository.dao.observeUnresolvedConflicts(),
            repository.dao.observeMigrationAttempts(),
            graph.sessionCoordinator.session,
            combine(_isAccessibilityOn, _weeklyReview, _pairingChallenge, _uiMessage) { acc, rev, pair, msg ->
                Tuple4(acc, rev, pair, msg)
            }
        ) { outboxCount, conflicts, migrations, activeSess, extras ->
            Tuple5(outboxCount, conflicts, migrations, activeSess, extras)
        }
    ) { (partA, partB, partC), partD ->
        val today = partA.a
        val historyDay = partA.b
        val prefs = partA.c
        val presets = partA.d.map { repository.mapEntityToPreset(it) }.ifEmpty { FocusPreset.builtInDefaults() }
        val tasks = partA.e

        val habits = partB.a
        val schedulesByHabit = partB.b.groupBy { it.habitUuid }
        val checkIns = partB.c
        val domainHabits = habits.map { h ->
            com.alliance.shieldpet.domain.HabitDefinition(
                habitUuid = h.habitUuid,
                title = h.title,
                createdDayKey = h.createdDayKey,
                archivedDayKey = h.archivedDayKey,
                defaultDaysZeroSun = PlannerRepository.parseDaysCsv(h.defaultDaysCsv),
                schedules = schedulesByHabit[h.habitUuid].orEmpty().map { s ->
                    com.alliance.shieldpet.domain.HabitScheduleVersion(
                        effectiveFromDayKey = s.effectiveFromDayKey,
                        daysOfWeekZeroSun = PlannerRepository.parseDaysCsv(s.daysOfWeekCsv)
                    )
                },
                unit = h.unit,
                targetValue = h.targetValue,
                minimumStep = h.minimumStep
            )
        }
        val domainCheckIns = checkIns.map { c ->
            com.alliance.shieldpet.domain.HabitCheckInRecord(
                habitUuid = c.habitUuid,
                dayKey = c.dayKey,
                level = runCatching { CheckInLevel.valueOf(c.level) }.getOrDefault(CheckInLevel.NONE),
                numericValue = c.numericValue,
                isLegacyImported = c.isLegacyImported
            )
        }
        val scheduledTodayIds = BecomingRulesEngine.scheduledHabitsOn(domainHabits, today)
            .map { it.habitUuid }
            .toSet()

        val streak = BecomingRulesEngine.computeOverallStreak(
            habits = domainHabits,
            checkIns = domainCheckIns,
            journeyStartDayKey = prefs?.journeyStartDayKey ?: today,
            todayKey = today,
            countMinimumInNewRecords = prefs?.countMinimumInStreaks != false
        )

        val todayTaskMap = repository.dao.getTaskDayEntriesInRange(today, today).associateBy { it.taskUuid }

        PlannerUiState(
            todayKey = today,
            selectedHistoryDayKey = historyDay,
            preferences = prefs,
            presets = presets,
            activeTasks = tasks,
            todayTaskEntries = todayTaskMap,
            allHabits = habits,
            scheduledTodayHabitUuids = scheduledTodayIds,
            allCheckIns = checkIns,
            quickCaptures = partB.d,
            focusSessions = partB.e,
            bedtimePlan = partC.a,
            bedtimeEntries = partC.b,
            activeGoals = partC.c,
            journals = partC.d,
            voiceReflections = partC.e,
            pendingOutboxCount = partD.a,
            conflicts = partD.b,
            migrationAttempts = partD.c,
            activeSession = partD.d,
            overallStreakDays = streak,
            isFeedAccessibilityEnabled = partD.e.a,
            weeklyReview = partD.e.b,
            activePairingChallenge = partD.e.c,
            message = partD.e.d
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlannerUiState())

    init {
        startMidnightRolloverWatcher()
        refreshWeeklyReviewFor(graph.dayTracker.todayKey.value)
    }

    private fun startMidnightRolloverWatcher() {
        viewModelScope.launch {
            while (isActive) {
                val waitMs = graph.dayTracker.millisUntilNextMidnight()
                delay(waitMs + 150L)
                val newToday = graph.dayTracker.refreshToday()
                refreshWeeklyReviewFor(newToday)
            }
        }
    }

    fun onAppResumed() {
        val today = graph.dayTracker.refreshToday()
        _isAccessibilityOn.value = checkAccessibilityServiceEnabled(getApplication())
        graph.sessionCoordinator.onTick()
        viewModelScope.launch(Dispatchers.IO) {
            shield.refreshUninstallStatus()
            shield.plan.value?.let { reminder.refresh(it, shield.rules.value) }
        }
        refreshWeeklyReviewFor(uiState.value.selectedHistoryDayKey.ifBlank { today })
    }

    fun selectTab(tab: MainTab) {
        _selectedTab.value = tab
        if (tab == MainTab.HISTORY) {
            refreshWeeklyReviewFor(uiState.value.selectedHistoryDayKey)
        }
    }

    fun dismissMessage() {
        _uiMessage.value = null
    }

    fun triggerUndo() {
        val undoFn = _uiMessage.value?.onUndo ?: return
        _uiMessage.value = null
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { undoFn() }
            refreshWeeklyReviewFor(uiState.value.selectedHistoryDayKey)
        }
    }

    fun completeFirstOpenOnboarding() {
        viewModelScope.launch(Dispatchers.IO) {
            val cur = repository.ensureInitialized()
            repository.dao.upsertPreferences(cur.copy(onboardingCompleted = true, legacyDataReviewed = true))
        }
    }

    // =========================================================================
    // Task & Routine Mutations (Committed result before feedback)
    // =========================================================================

    fun saveTask(
        taskUuid: String?,
        title: String,
        minimumStep: String?,
        resumeNote: String,
        resourceUri: String?,
        resourceLabel: String?,
        preferredPresetId: String,
        makePriority: Boolean
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                repository.saveTask(
                    taskUuid = taskUuid,
                    title = title,
                    minimumStep = minimumStep,
                    resumeNote = resumeNote,
                    resourceUri = resourceUri,
                    resourceLabel = resourceLabel,
                    preferredPresetId = preferredPresetId,
                    makePriority = makePriority,
                    dayKey = graph.dayTracker.todayKey.value
                )
            }.onSuccess { saved ->
                postMessage("Saved task \"${saved.title}\".")
                OutboxSyncWorker.enqueueWhenConnected(getApplication())
            }.onFailure { e ->
                postMessage(e.message ?: "Could not save task.", isError = true)
            }
        }
    }

    fun setPriorityTask(taskUuid: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.setPriorityTask(taskUuid)
            postMessage("Updated priority task.")
        }
    }

    fun archiveTask(taskUuid: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.archiveTask(taskUuid)
            postMessage("Task archived (history preserved).")
        }
    }

    fun setTaskStatus(taskUuid: String, status: TaskDayStatus, dayKey: String = graph.dayTracker.todayKey.value) {
        viewModelScope.launch(Dispatchers.IO) {
            val committed = repository.updateTaskStatusForDay(taskUuid, dayKey, status)
            if (committed != null) {
                refreshWeeklyReviewFor(dayKey)
                val label = when (status) {
                    TaskDayStatus.COMPLETED -> "Marked \"${committed.taskTitleSnapshot}\" done."
                    TaskDayStatus.MINIMUM_DONE -> "Logged minimum step for \"${committed.taskTitleSnapshot}\"."
                    TaskDayStatus.POSTPONED -> "Postponed \"${committed.taskTitleSnapshot}\"."
                    TaskDayStatus.PENDING -> "Reopened \"${committed.taskTitleSnapshot}\"."
                }
                _uiMessage.value = PlannerUiMessage(
                    text = label,
                    undoActionLabel = "Undo",
                    onUndo = { repository.undoTaskStatusForDay(taskUuid, dayKey) }
                )
                OutboxSyncWorker.enqueueWhenConnected(getApplication())
            }
        }
    }

    fun saveHabit(
        habitUuid: String?,
        title: String,
        category: String,
        unit: String?,
        targetValue: Double?,
        durationMinutes: Int?,
        minimumStep: String?,
        daysOfWeekZeroSun: Set<Int>,
        effectiveFromDayKey: String = graph.dayTracker.todayKey.value
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                repository.saveHabit(
                    habitUuid = habitUuid,
                    title = title,
                    category = category,
                    unit = unit,
                    targetValue = targetValue,
                    durationMinutes = durationMinutes,
                    minimumStep = minimumStep,
                    daysOfWeekZeroSun = daysOfWeekZeroSun,
                    effectiveFromDayKey = effectiveFromDayKey
                )
            }.onSuccess { h ->
                refreshWeeklyReviewFor(effectiveFromDayKey)
                postMessage("Saved routine \"${h.title}\".")
                OutboxSyncWorker.enqueueWhenConnected(getApplication())
            }.onFailure { e ->
                postMessage(e.message ?: "Could not save routine.", isError = true)
            }
        }
    }

    fun archiveHabit(habitUuid: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.archiveHabit(habitUuid, graph.dayTracker.todayKey.value)
            postMessage("Routine archived starting tomorrow (past completions preserved).")
        }
    }

    fun logHabitDirect(
        habit: HabitEntity,
        dayKey: String,
        level: CheckInLevel,
        numericValue: Double? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                repository.logHabitCheckIn(habit.habitUuid, dayKey, level, numericValue)
            }.onSuccess { saved ->
                refreshWeeklyReviewFor(dayKey)
                val desc = when (level) {
                    CheckInLevel.NONE -> "Cleared \"${habit.title}\"."
                    CheckInLevel.MINIMUM -> "Logged minimum for \"${habit.title}\"."
                    CheckInLevel.FULL -> {
                        if (saved.numericValue != null && !habit.unit.isNullOrBlank()) {
                            val cleanNum = if (saved.numericValue % 1.0 == 0.0) {
                                saved.numericValue.toInt().toString()
                            } else {
                                saved.numericValue.toString()
                            }
                            "Logged $cleanNum ${habit.unit} for \"${habit.title}\"."
                        } else {
                            "Logged \"${habit.title}\"."
                        }
                    }
                }
                _uiMessage.value = PlannerUiMessage(
                    text = desc,
                    undoActionLabel = "Undo",
                    onUndo = { repository.undoHabitCheckIn(habit.habitUuid, dayKey) }
                )
                OutboxSyncWorker.enqueueWhenConnected(getApplication())
            }.onFailure { e ->
                postMessage(e.message ?: "Could not log routine.", isError = true)
            }
        }
    }

    // =========================================================================
    // Quick Capture & Inbox (Works on Today & during active Focus Session)
    // =========================================================================

    fun saveQuickCapture(text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val active = graph.sessionCoordinator.session.value?.takeIf { it.isActiveOnDevice }
            runCatching {
                val saved = repository.saveQuickCapture(
                    text = text,
                    dayKey = graph.dayTracker.todayKey.value,
                    activeSessionUuid = active?.sessionUuid,
                    activeSessionTaskTitle = active?.taskTitle
                )
                if (active != null) {
                    // Keep timer running uninterrupted!
                    graph.sessionCoordinator.recordQuickCaptureKeepRunning()
                }
                saved
            }.onSuccess {
                postMessage(
                    if (active != null) "Captured to Inbox · Timer still running."
                    else "Saved to Quick Capture Inbox."
                )
            }.onFailure { e ->
                postMessage(e.message ?: "Enter a short note to capture.", isError = true)
            }
        }
    }

    fun convertCaptureToTask(capture: QuickCaptureEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val task = repository.convertQuickCaptureToTask(capture, graph.dayTracker.todayKey.value)
            postMessage("Turned \"${task.title}\" into a task.")
        }
    }

    fun markCaptureHandled(capture: QuickCaptureEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.markQuickCaptureHandled(capture)
            postMessage("Marked capture handled.")
        }
    }

    fun deleteCapture(captureUuid: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteQuickCapture(captureUuid)
            postMessage("Deleted capture.")
        }
    }

    // =========================================================================
    // Focus Sessions & Presets (Study, Work, Fitness, Personal, Wind-down, Custom)
    // =========================================================================

    fun savePreset(
        presetId: String?,
        name: String,
        defaultDurationMinutes: Int,
        feedRemindersEnabled: Boolean,
        isWindDown: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                repository.savePreset(
                    presetId = presetId,
                    name = name,
                    defaultDurationMinutes = defaultDurationMinutes,
                    feedRemindersEnabled = feedRemindersEnabled,
                    isWindDown = isWindDown
                )
            }.onSuccess { saved ->
                postMessage("Saved preset \"${saved.name}\".")
            }.onFailure { e ->
                postMessage(e.message ?: "Could not save preset.", isError = true)
            }
        }
    }

    fun startFocusSession(
        preset: FocusPreset,
        taskUuid: String?,
        taskTitle: String,
        durationMinutes: Int,
        minimumStep: String? = null,
        resumeNote: String = "",
        resourceUri: String? = null,
        resourceLabel: String? = null,
        replaceExisting: Boolean = false,
        parentSessionUuid: String? = null
    ) {
        val zone = graph.dayTracker.zone.value
        val nightKey = if (preset.isWindDown) {
            DayCalendarEngine.assignedBedtimeNightKey(graph.clock.nowEpochMs(), zone)
        } else {
            null
        }
        val shadow = uiState.value.preferences?.shadowFeedMode == true
        val res = graph.sessionCoordinator.startFocusSession(
            preset = preset,
            taskUuid = taskUuid,
            taskTitle = taskTitle,
            durationMinutes = durationMinutes,
            minimumStep = minimumStep,
            resumeNote = resumeNote,
            resourceUri = resourceUri,
            resourceLabel = resourceLabel,
            nightKey = nightKey,
            replaceExisting = replaceExisting,
            parentSessionUuid = parentSessionUuid,
            shadowFeedMode = shadow
        )
        when (res) {
            is SessionTransitionResult.Success -> {
                viewModelScope.launch(Dispatchers.IO) {
                    repository.checkpointActiveFocusSession(
                        snapshot = res.snapshot,
                        primaryDayKey = graph.dayTracker.todayKey.value
                    )
                }
                GuardianMonitorService.startIfSessionActive(getApplication())
                _selectedTab.value = MainTab.FOCUS
            }
            is SessionTransitionResult.ConflictActiveSession -> {
                postMessage(
                    "\"${res.existing.taskTitle}\" (${res.existing.presetName}) is already running. Finish or replace it first.",
                    isError = true
                )
            }
            SessionTransitionResult.IgnoredDuplicateTap -> Unit
            else -> Unit
        }
    }

    fun pauseSession() {
        val res = graph.sessionCoordinator.pauseManual()
        if (res is SessionTransitionResult.Success) {
            viewModelScope.launch(Dispatchers.IO) {
                repository.checkpointActiveFocusSession(res.snapshot, graph.dayTracker.todayKey.value)
            }
        }
    }

    fun resumeSession() {
        val res = graph.sessionCoordinator.resumeManual()
        if (res is SessionTransitionResult.Success) {
            viewModelScope.launch(Dispatchers.IO) {
                repository.checkpointActiveFocusSession(res.snapshot, graph.dayTracker.todayKey.value)
            }
        }
        GuardianMonitorService.startIfSessionActive(getApplication())
    }

    fun updateSessionResumeNote(note: String) {
        val updated = graph.sessionCoordinator.updateResumeNote(note)
        if (updated != null && updated.isActiveOnDevice) {
            viewModelScope.launch(Dispatchers.IO) {
                repository.checkpointActiveFocusSession(updated, graph.dayTracker.todayKey.value)
            }
        }
    }

    fun finishSessionToSummary() {
        val res = graph.sessionCoordinator.finishSession()
        if (res is SessionTransitionResult.Success) {
        }
    }

    fun saveSummaryAndClose(
        markTaskDone: Boolean,
        whereILeftOffNote: String,
        continueForTenMoreMinutes: Boolean = false
    ) {
        val cur = graph.sessionCoordinator.session.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val saved = repository.commitFinishedFocusSession(
                snapshot = cur,
                primaryDayKey = graph.dayTracker.todayKey.value,
                markLinkedTaskDone = markTaskDone,
                saveWhereILeftOffNote = whereILeftOffNote
            )
            refreshWeeklyReviewFor(saved.primaryDayKey)
            graph.sessionCoordinator.clearFinishedSession()

            if (continueForTenMoreMinutes) {
                val preset = uiState.value.presets.find { it.presetId == cur.presetId }
                    ?: FocusPreset.builtInDefaults().first()
                viewModelScope.launch {
                    startFocusSession(
                        preset = preset,
                        taskUuid = cur.taskUuid,
                        taskTitle = cur.taskTitle ?: preset.name,
                        durationMinutes = 10,
                        resumeNote = whereILeftOffNote,
                        resourceUri = cur.resourceUri,
                        resourceLabel = cur.resourceLabel,
                        parentSessionUuid = cur.sessionUuid
                    )
                }
            } else {
                _selectedTab.value = MainTab.TODAY
                postMessage(
                    if (markTaskDone) "Session saved & task marked done!"
                    else "Session & progress note saved."
                )
            }
            OutboxSyncWorker.enqueueWhenConnected(getApplication())
        }
    }

    fun endSessionEarlyConfirmed() {
        val res = graph.sessionCoordinator.endSessionEarly("Ended early by owner")
        if (res is SessionTransitionResult.Success) {
            viewModelScope.launch(Dispatchers.IO) {
                repository.commitFinishedFocusSession(
                    snapshot = res.snapshot,
                    primaryDayKey = graph.dayTracker.todayKey.value
                )
                refreshWeeklyReviewFor(graph.dayTracker.todayKey.value)
                graph.sessionCoordinator.clearFinishedSession()
                postMessage("Ended session (${res.snapshot.focusedElapsedMs / 60_000L} min recorded).")
            }
        }
    }

    fun logGoingToBedNow() {
        val zone = graph.dayTracker.zone.value
        val now = graph.clock.nowEpochMs()
        val cur = graph.sessionCoordinator.session.value
        val nightKey = cur?.nightKey ?: DayCalendarEngine.assignedBedtimeNightKey(now, zone)
        if (cur != null && cur.isWindDown) {
            graph.sessionCoordinator.logGoingToBed(now)
        }
        viewModelScope.launch(Dispatchers.IO) {
            val finishedSnap = graph.sessionCoordinator.session.value
            if (finishedSnap != null && !finishedSnap.isActiveOnDevice) {
                repository.commitFinishedFocusSession(finishedSnap, graph.dayTracker.todayKey.value)
                graph.sessionCoordinator.clearFinishedSession()
            } else {
                repository.logExplicitBedtime(nightKey = nightKey, loggedEpochMs = now)
            }
            postMessage("Logged bedtime for night $nightKey.")
        }
    }

    fun saveBedtimeSchedule(plannedHm: String, days: Set<Int>, reminderEnabled: Boolean, end: java.time.LocalTime, block: Boolean) {
        if (!canChangeShield()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val zoneId = graph.dayTracker.zone.value.id
                val saved = repository.saveBedtimePlan(
                    plannedLocalTimeHm = plannedHm,
                    daysOfWeekZeroSun = days,
                    timeZoneId = zoneId,
                    reminderEnabled = reminderEnabled,
                    reminderStatus = if (reminderEnabled) "Requested" else "Off"
                )
                shield.update { it.copy(releaseTime = end, bedtimeEnabled = block, skippedNight = null) }
                reminder.refresh(saved, shield.rules.value)
                postMessage("Saved bedtime schedule ($plannedHm).")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                postMessage("Couldn’t save bedtime. Check your schedule and try again.", isError = true)
            }
        }
    }

    fun correctLoggedBedtime(nightKey: String, newHour: Int, newMinute: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val zone = graph.dayTracker.zone.value
            val epoch = DayCalendarEngine.plannedBedtimeEpochMs(
                nightKey = nightKey,
                localTimeHm = String.format("%02d:%02d", newHour, newMinute),
                zoneId = zone
            )
            repository.logExplicitBedtime(
                nightKey = nightKey,
                loggedEpochMs = epoch,
                correctionReason = "Edited logged bedtime"
            )
            postMessage("Updated logged bedtime for $nightKey.")
        }
    }

    fun recordDeliberateResetReturn(reasonChip: String?) {
        graph.sessionCoordinator.recordDeliberateResetReturn()
        val msg = if (!reasonChip.isNullOrBlank()) {
            "Returned to plan ($reasonChip)."
        } else {
            "Returned to your plan."
        }
        postMessage(msg)
    }

    // =========================================================================
    // History, Journal, Weekly Review, & Settings
    // =========================================================================

    fun stepHistoryDate(deltaDays: Long) {
        val cur = uiState.value.selectedHistoryDayKey
        val next = DayCalendarEngine.addDays(cur, deltaDays)
        graph.dayTracker.selectHistoryDate(next)
        refreshWeeklyReviewFor(next)
    }

    fun jumpHistoryToToday() {
        val today = graph.dayTracker.refreshToday()
        graph.dayTracker.selectHistoryDate(today)
        refreshWeeklyReviewFor(today)
    }

    fun refreshWeeklyReviewFor(referenceDayKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val date = DayCalendarEngine.parseDayKey(referenceDayKey)
            val daysSinceMonday = (date.dayOfWeek.value - DayOfWeek.MONDAY.value + 7) % 7
            val mondayKey = date.minusDays(daysSinceMonday.toLong()).toString()
            _weeklyReview.value = repository.computeWeeklyReview(mondayKey)
        }
    }

    fun saveWeeklyNextAdjustment(weekStartDayKey: String, adjustmentText: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveNextWeekAdjustment(weekStartDayKey, adjustmentText)
            refreshWeeklyReviewFor(weekStartDayKey)
            postMessage("Saved adjustment for next week.")
        }
    }

    fun saveJournal(dayKey: String, summary: String, wentWell: String, tomorrow: String, mood: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.privateDao.upsertJournal(
                PrivateJournalEntity(
                    dayKey = dayKey,
                    journalUuid = dayKey,
                    daySummary = summary.trim(),
                    wentWell = wentWell.trim(),
                    tomorrowImprovement = tomorrow.trim(),
                    mood = mood.coerceIn(1, 5),
                    updatedAtEpochMs = graph.clock.nowEpochMs()
                )
            )
            postMessage("Saved local reflection for $dayKey.")
        }
    }

    fun deleteJournal(dayKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.privateDao.deleteJournal(dayKey)
            postMessage("Deleted reflection for $dayKey.")
        }
    }

    fun updateTimeZone(newZoneIdStr: String) {
        if (!canChangeShield()) return
        viewModelScope.launch(Dispatchers.IO) {
            val zone = DayCalendarEngine.parseZoneOrDefault(newZoneIdStr)
            val prefs = repository.ensureInitialized()
            repository.dao.upsertPreferences(prefs.copy(timeZoneId = zone.id))
            repository.dao.getBedtimePlan()?.let { plan ->
                repository.dao.upsertBedtimePlan(plan.copy(
                    timeZoneId = zone.id, updatedAtEpochMs = graph.clock.nowEpochMs()
                ))
            }
            val newToday = graph.dayTracker.updateZoneProspectively(zone)
            refreshWeeklyReviewFor(newToday)
            postMessage("Time zone set to ${zone.id} (historical dates preserved).")
        }
    }

    fun updateFeedSettings(
        reelsOn: Boolean,
        shortsOn: Boolean,
        shadowMode: Boolean,
        coverFlagOn: Boolean = uiState.value.preferences?.feedCoverFeatureFlagEnabled == true
    ) {
        if (!canChangeShield()) return
        viewModelScope.launch(Dispatchers.IO) {
            val tokens = buildList {
                if (reelsOn) add("INSTAGRAM_REELS")
                if (shortsOn) add("YOUTUBE_SHORTS")
            }.joinToString(",")
            val prefs = repository.ensureInitialized()
            repository.dao.upsertPreferences(
                prefs.copy(
                    enabledFeedsCsv = tokens,
                    shadowFeedMode = shadowMode,
                    feedCoverFeatureFlagEnabled = coverFlagOn
                )
            )
            graph.coverEnabled = coverFlagOn
            graph.shadowMode = shadowMode
            graph.refreshClassifierFromPrefs(tokens, prefs.explicitAppWidePackagesJson)
            postMessage("Updated feed reminder settings.")
        }
    }

    fun reportActionMessage(text: String, isError: Boolean = false) {
        postMessage(text, isError)
    }

    fun updateAutoJoin(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = repository.ensureInitialized()
            repository.dao.upsertPreferences(prefs.copy(autoJoinSharedSessions = enabled))
            postMessage(if (enabled) "Auto-join enabled for paired sessions." else "Auto-join turned off.")
        }
    }

    fun beginDevicePairing(deviceName: String) {
        viewModelScope.launch {
            graph.syncClient.beginPairing(deviceName)
                .onSuccess { _pairingChallenge.value = it }
                .onFailure { postMessage(it.message ?: "Could not start pairing.", isError = true) }
        }
    }

    fun confirmDevicePairing(code: String, companionName: String) {
        viewModelScope.launch {
            graph.syncClient.confirmPairing(code, companionName)
                .onSuccess { paired ->
                    _pairingChallenge.value = null
                    postMessage("Paired with $paired.")
                }
                .onFailure { postMessage(it.message ?: "Pairing failed.", isError = true) }
        }
    }

    fun removePairedDevice() {
        viewModelScope.launch {
            graph.syncClient.revokePairedDevice()
            _pairingChallenge.value = null
            postMessage("Removed paired device.")
        }
    }

    fun runManualSync() {
        viewModelScope.launch {
            when (val res = graph.syncClient.syncNow()) {
                is SyncRunResult.Success -> postMessage("Synced (${res.pushedCount} pushed, ${res.pulledCount} pulled).")
                is SyncRunResult.UnconfiguredOrOffline -> postMessage(res.reason)
                is SyncRunResult.AuthOrRevokedError -> postMessage(res.reason, isError = true)
            }
        }
    }

    suspend fun buildExportJson(): String = repository.exportBackupJson()

    fun canChangeShield(): Boolean {
        if (!shield.rules.value.changesPaused(System.currentTimeMillis())) return true
        selectTab(MainTab.SHIELD)
        postMessage("Protect Panic is on. Wait for the timer or choose End Panic early.")
        return false
    }

    fun importBackupJson(rawJson: String) {
        if (!canChangeShield()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                repository.importBackupJson(rawJson, graph.dayTracker.todayKey.value)
            }.onSuccess { count ->
                refreshWeeklyReviewFor(graph.dayTracker.todayKey.value)
                postMessage("Imported $count records successfully.")
            }.onFailure { e ->
                postMessage("Backup import failed: ${e.message}", isError = true)
            }
        }
    }

    fun deleteData(deleteLocal: Boolean, deleteSynced: Boolean) {
        if (!canChangeShield()) return
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteScopedData(deleteLocal = deleteLocal, queueRemoteSyncedDelete = deleteSynced)
            if (deleteLocal) {
                shield.clearLocalData()
                reminder.refresh(null, shield.rules.value)
            }
            refreshWeeklyReviewFor(graph.dayTracker.todayKey.value)
            postMessage("Completed requested data deletion.")
        }
    }

    private fun postMessage(text: String, isError: Boolean = false) {
        _uiMessage.value = PlannerUiMessage(text = text, isError = isError)
    }

    companion object {
        fun checkAccessibilityServiceEnabled(context: Context): Boolean {
            return runCatching {
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
                !TextUtils.isEmpty(enabled) && enabled.contains(context.packageName)
            }.getOrDefault(false)
        }
    }
}

private data class Tuple4<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
private data class Tuple5<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
