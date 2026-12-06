package com.alliance.shieldpet.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.alliance.shieldpet.data.local.HabitEntity
import com.alliance.shieldpet.data.local.TaskEntity
import com.alliance.shieldpet.domain.CheckInLevel
import com.alliance.shieldpet.domain.FocusPreset
import com.alliance.shieldpet.domain.SessionLifecycleState
import com.alliance.shieldpet.domain.TaskDayStatus
import com.alliance.shieldpet.ui.legacy.LegacyBecomingActivity
import com.alliance.shieldpet.ui.theme.PlannerTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalDashboardApp(
    viewModel: PlannerViewModel,
    onPickResourceFile: () -> Unit,
    pickedResourceUri: String?,
    pickedResourceLabel: String?,
    onClearPickedResource: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val currentTab by viewModel.selectedTab.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    var showQuickCapture by remember { mutableStateOf(false) }
    var showInbox by remember { mutableStateOf(false) }
    var showReset by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<Pair<Boolean, TaskEntity?>>(false to null) }
    var editingHabit by remember { mutableStateOf<Pair<Boolean, HabitEntity?>>(false to null) }
    var numericLogHabit by remember { mutableStateOf<Pair<HabitEntity, String>?>(null) }
    var editingPreset by remember { mutableStateOf<Pair<Boolean, FocusPreset?>>(false to null) }
    var preselectedFocusTask by remember { mutableStateOf<TaskEntity?>(null) }

    val msg = state.message
    LaunchedEffect(msg) {
        if (msg != null) {
            val res = snackbarHostState.showSnackbar(
                message = msg.text,
                actionLabel = msg.undoActionLabel,
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed && msg.onUndo != null) {
                viewModel.triggerUndo()
            } else {
                viewModel.dismissMessage()
            }
        }
    }

    PlannerTheme(darkBedtimeTheme = state.useBedtimeDarkTheme) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = when (currentTab) {
                                    MainTab.TODAY -> "Today · ${state.todayKey}"
                                    MainTab.FOCUS -> "Focus Session"
                                    MainTab.HISTORY -> "History & Review"
                                    MainTab.SETTINGS -> "Settings"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${state.preferences?.timeZoneId ?: "Asia/Kolkata"} · ${state.overallStreakDays}d streak",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    },
                    actions = {
                        if (currentTab == MainTab.TODAY || currentTab == MainTab.FOCUS) {
                            TextButton(
                                onClick = { showQuickCapture = true },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("+ Capture")
                            }
                            TextButton(
                                onClick = { showInbox = true },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Inbox (${state.openInboxCount})")
                            }
                            OutlinedButton(
                                onClick = { showReset = true },
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .heightIn(min = 48.dp)
                                    .semantics { contentDescription = "Open voluntary reset" }
                            ) {
                                Text("Reset")
                            }
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentTab == MainTab.TODAY,
                        onClick = { viewModel.selectTab(MainTab.TODAY) },
                        icon = { Icon(Icons.Default.Home, contentDescription = "Today tab") },
                        label = { Text("Today") }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.FOCUS,
                        onClick = { viewModel.selectTab(MainTab.FOCUS) },
                        icon = { Icon(Icons.Default.PlayArrow, contentDescription = "Focus tab") },
                        label = { Text("Focus") }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.HISTORY,
                        onClick = { viewModel.selectTab(MainTab.HISTORY) },
                        icon = { Icon(Icons.Default.DateRange, contentDescription = "History tab") },
                        label = { Text("History") }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.SETTINGS,
                        onClick = { viewModel.selectTab(MainTab.SETTINGS) },
                        icon = { Icon(Icons.Default.Settings, contentDescription = "Settings tab") },
                        label = { Text("Settings") }
                    )
                }
            }
        ) { innerPadding ->
            when (currentTab) {
                MainTab.TODAY -> TodayScreen(
                    state = state,
                    padding = innerPadding,
                    onAddTask = { editingTask = true to null },
                    onEditTask = { editingTask = true to it },
                    onSetPriority = { viewModel.setPriorityTask(it.taskUuid) },
                    onTaskStatus = { task, status -> viewModel.setTaskStatus(task.taskUuid, status) },
                    onStartFocusForTask = { task ->
                        preselectedFocusTask = task
                        viewModel.selectTab(MainTab.FOCUS)
                    },
                    onAddHabit = { editingHabit = true to null },
                    onEditHabit = { editingHabit = true to it },
                    onLogHabitBinary = { habit, level ->
                        viewModel.logHabitDirect(habit, state.todayKey, level)
                    },
                    onOpenNumericHabitLog = { habit ->
                        numericLogHabit = habit to state.todayKey
                    },
                    onStartOptionalRoutineTimer = { habit ->
                        val fitOrPersonal = state.presets.find {
                            it.name.equals(habit.category, ignoreCase = true)
                        } ?: state.presets.first()
                        viewModel.startFocusSession(
                            preset = fitOrPersonal,
                            taskUuid = null,
                            taskTitle = habit.title,
                            durationMinutes = habit.durationMinutes ?: fitOrPersonal.defaultDurationMinutes
                        )
                    },
                    onQuickCapture = { showQuickCapture = true },
                    onViewWeekProgress = {
                        viewModel.jumpHistoryToToday()
                        viewModel.selectTab(MainTab.HISTORY)
                    },
                    onCompleteOnboarding = { viewModel.completeFirstOpenOnboarding() }
                )

                MainTab.FOCUS -> FocusScreen(
                    state = state,
                    padding = innerPadding,
                    preselectedTask = preselectedFocusTask,
                    onClearPreselectedTask = { preselectedFocusTask = null },
                    pickedResourceUri = pickedResourceUri,
                    pickedResourceLabel = pickedResourceLabel,
                    onPickResource = onPickResourceFile,
                    onClearResource = onClearPickedResource,
                    onStartSession = { preset, task, customTitle, mins, replace ->
                        viewModel.startFocusSession(
                            preset = preset,
                            taskUuid = task?.taskUuid,
                            taskTitle = task?.title ?: customTitle,
                            durationMinutes = mins,
                            minimumStep = task?.minimumStep,
                            resumeNote = task?.resumeNote ?: "",
                            resourceUri = pickedResourceUri ?: task?.resourceUri,
                            resourceLabel = pickedResourceLabel ?: task?.resourceLabel,
                            replaceExisting = replace
                        )
                        preselectedFocusTask = null
                    },
                    onEditPreset = { preset -> editingPreset = true to preset },
                    onNewPreset = { editingPreset = true to null },
                    onQuickCapture = { showQuickCapture = true },
                    onPause = { viewModel.pauseSession() },
                    onResume = { viewModel.resumeSession() },
                    onUpdateNote = { viewModel.updateSessionResumeNote(it) },
                    onGoingToBed = { viewModel.logGoingToBedNow() },
                    onFinish = { viewModel.finishSessionToSummary() },
                    onEndEarly = { viewModel.endSessionEarlyConfirmed() },
                    onSaveSummary = { markDone, note, cont10 ->
                        viewModel.saveSummaryAndClose(markDone, note, cont10)
                    },
                    onSaveBedtimeSchedule = { hm, days, rem ->
                        viewModel.saveBedtimeSchedule(hm, days, rem)
                    },
                    onActionError = { msgText ->
                        viewModel.reportActionMessage(msgText, isError = true)
                    }
                )

                MainTab.HISTORY -> HistoryScreen(
                    state = state,
                    padding = innerPadding,
                    onStepDay = { viewModel.stepHistoryDate(it) },
                    onJumpToday = { viewModel.jumpHistoryToToday() },
                    onEditHistoricalHabit = { habit, dayKey ->
                        if (!habit.unit.isNullOrBlank()) {
                            numericLogHabit = habit to dayKey
                        } else {
                            val cur = state.allCheckIns.find { it.habitUuid == habit.habitUuid && it.dayKey == dayKey }
                            val next = if (cur?.level == "FULL") CheckInLevel.NONE else CheckInLevel.FULL
                            viewModel.logHabitDirect(habit, dayKey, next)
                        }
                    },
                    onSaveWeeklyAdjustment = { weekStart, text ->
                        viewModel.saveWeeklyNextAdjustment(weekStart, text)
                    },
                    onCorrectBedtime = { nightKey, h, m ->
                        viewModel.correctLoggedBedtime(nightKey, h, m)
                    },
                    onSaveJournal = { day, sum, well, tom, mood ->
                        viewModel.saveJournal(day, sum, well, tom, mood)
                    },
                    onDeleteJournal = { viewModel.deleteJournal(it) }
                )

                MainTab.SETTINGS -> SettingsScreen(
                    state = state,
                    padding = innerPadding,
                    onChangeZone = { viewModel.updateTimeZone(it) },
                    onUpdateFeeds = { reels, shorts, shadow, coverFlag ->
                        viewModel.updateFeedSettings(reels, shorts, shadow, coverFlag)
                    },
                    onNewPreset = { editingPreset = true to null },
                    onEditPreset = { editingPreset = true to it },
                    onBeginPair = { viewModel.beginDevicePairing(it) },
                    onConfirmPair = { code, name -> viewModel.confirmDevicePairing(code, name) },
                    onRemoveDevice = { viewModel.removePairedDevice() },
                    onToggleAutoJoin = { viewModel.updateAutoJoin(it) },
                    onSyncNow = { viewModel.runManualSync() },
                    onExport = onExportBackup,
                    onImport = onImportBackup,
                    onDeleteData = { local, synced -> viewModel.deleteData(local, synced) }
                )
            }
        }

        if (showQuickCapture) {
            QuickCaptureDialog(
                isSessionRunning = state.activeSession?.isActiveOnDevice == true,
                onDismiss = { showQuickCapture = false },
                onSave = { viewModel.saveQuickCapture(it) }
            )
        }

        if (showInbox) {
            InboxDialog(
                items = state.quickCaptures,
                onConvertToTask = { viewModel.convertCaptureToTask(it) },
                onMarkHandled = { viewModel.markCaptureHandled(it) },
                onDelete = { viewModel.deleteCapture(it) },
                onDismiss = { showInbox = false }
            )
        }

        if (showReset) {
            val priority = state.activeTasks.firstOrNull { it.isPriority } ?: state.activeTasks.firstOrNull()
            VoluntaryResetDialog(
                priorityTask = priority,
                onStartMinimumTask = { task ->
                    preselectedFocusTask = task
                    viewModel.selectTab(MainTab.FOCUS)
                },
                onReturnConfirmed = { reason -> viewModel.recordDeliberateResetReturn(reason) },
                onDismiss = { showReset = false }
            )
        }

        if (editingTask.first) {
            TaskEditorDialog(
                initial = editingTask.second,
                presets = state.presets,
                onSave = { uuid, title, minStep, note, presetId, makePrio ->
                    viewModel.saveTask(uuid, title, minStep, note, null, null, presetId, makePrio)
                },
                onArchive = { viewModel.archiveTask(it) },
                onDismiss = { editingTask = false to null }
            )
        }

        if (editingHabit.first) {
            HabitEditorDialog(
                initial = editingHabit.second,
                onSave = { uuid, title, cat, unit, target, minStep, days ->
                    viewModel.saveHabit(uuid, title, cat, unit, target, null, minStep, days)
                },
                onArchive = { viewModel.archiveHabit(it) },
                onDismiss = { editingHabit = false to null }
            )
        }

        numericLogHabit?.let { (habit, dayKey) ->
            val existing = state.allCheckIns.find { it.habitUuid == habit.habitUuid && it.dayKey == dayKey }
            NumericRoutineLogDialog(
                habit = habit,
                currentValue = existing?.numericValue,
                onLogFull = { amount ->
                    viewModel.logHabitDirect(habit, dayKey, CheckInLevel.FULL, amount)
                },
                onLogMinimum = if (!habit.minimumStep.isNullOrBlank()) {
                    { viewModel.logHabitDirect(habit, dayKey, CheckInLevel.MINIMUM, null) }
                } else null,
                onClear = { viewModel.logHabitDirect(habit, dayKey, CheckInLevel.NONE, null) },
                onDismiss = { numericLogHabit = null }
            )
        }

        if (editingPreset.first) {
            PresetEditorDialog(
                initial = editingPreset.second,
                onSave = { id, name, mins, feedOn, windDown ->
                    viewModel.savePreset(id, name, mins, feedOn, windDown)
                },
                onDismiss = { editingPreset = false to null }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TodayScreen(
    state: PlannerUiState,
    padding: PaddingValues,
    onAddTask: () -> Unit,
    onEditTask: (TaskEntity) -> Unit,
    onSetPriority: (TaskEntity) -> Unit,
    onTaskStatus: (TaskEntity, TaskDayStatus) -> Unit,
    onStartFocusForTask: (TaskEntity) -> Unit,
    onAddHabit: () -> Unit,
    onEditHabit: (HabitEntity) -> Unit,
    onLogHabitBinary: (HabitEntity, CheckInLevel) -> Unit,
    onOpenNumericHabitLog: (HabitEntity) -> Unit,
    onStartOptionalRoutineTimer: (HabitEntity) -> Unit,
    onQuickCapture: () -> Unit,
    onViewWeekProgress: () -> Unit,
    onCompleteOnboarding: () -> Unit
) {
    val context = LocalContext.current
    val priorityTask = state.activeTasks.firstOrNull { it.isPriority } ?: state.activeTasks.firstOrNull()
    val otherTasks = state.activeTasks.filter { it.taskUuid != priorityTask?.taskUuid }
    val todayHabits = state.allHabits.filter { state.scheduledTodayHabitUuids.contains(it.habitUuid) }
    val checkInByHabit = state.allCheckIns.filter { it.dayKey == state.todayKey }.associateBy { it.habitUuid }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (state.preferences?.onboardingCompleted == false) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Welcome to your Personal Dashboard", fontWeight = FontWeight.Bold)
                        val mig = state.migrationAttempts.firstOrNull()
                        if (mig != null && !mig.isPrototypeSeed) {
                            Text(
                                "Preserved ${mig.habitsCount} routines & ${mig.completionsCount} check-ins from Becoming.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else {
                            Text(
                                "Works 100% offline for Study, Work, Fitness, Personal tasks, routines, and Wind-down.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onCompleteOnboarding, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Continue offline")
                            }
                            if (!state.isFeedAccessibilityEnabled) {
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Enable feed reminders")
                                }
                            }
                            TextButton(onClick = onCompleteOnboarding, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Later")
                            }
                        }
                    }
                }
            }
        }

        // Priority Task Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("TODAY'S PRIORITY TASK", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row {
                            TextButton(onClick = onQuickCapture) { Text("+ Quick Capture") }
                            TextButton(onClick = onAddTask) { Text("+ New Task") }
                        }
                    }

                    if (priorityTask == null) {
                        Text("Choose one clear priority task (e.g., Edit a reel, Work on Vitarn, Study Maths).")
                        Button(onClick = onAddTask, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Text(" Add Priority Task")
                        }
                    } else {
                        val entry = state.todayTaskEntries[priorityTask.taskUuid]
                        val status = entry?.status ?: TaskDayStatus.PENDING.name
                        Text(priorityTask.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (!priorityTask.minimumStep.isNullOrBlank()) {
                            Text("Minimum version: ${priorityTask.minimumStep}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (priorityTask.resumeNote.isNotBlank()) {
                            Text("Where I left off: ${priorityTask.resumeNote}", style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Today status: $status", style = MaterialTheme.typography.labelSmall)

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = { onStartFocusForTask(priorityTask) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Start Focus")
                            }
                            OutlinedButton(
                                onClick = { onTaskStatus(priorityTask, TaskDayStatus.COMPLETED) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Mark done")
                            }
                            if (!priorityTask.minimumStep.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = { onTaskStatus(priorityTask, TaskDayStatus.MINIMUM_DONE) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Log minimum")
                                }
                            }
                            OutlinedButton(
                                onClick = { onTaskStatus(priorityTask, TaskDayStatus.POSTPONED) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Postpone")
                            }
                            TextButton(
                                onClick = { onEditTask(priorityTask) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Edit")
                            }
                        }
                    }
                }
            }
        }

        if (otherTasks.isNotEmpty()) {
            item {
                Text("Other Tasks", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            items(otherTasks, key = { it.taskUuid }) { t ->
                val tStatus = state.todayTaskEntries[t.taskUuid]?.status ?: "PENDING"
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(t.title, fontWeight = FontWeight.SemiBold)
                                if (t.resumeNote.isNotBlank()) {
                                    Text("Left off: ${t.resumeNote}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Text(tStatus, style = MaterialTheme.typography.labelSmall)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { onStartFocusForTask(t) }) { Text("Focus") }
                            OutlinedButton(onClick = { onTaskStatus(t, TaskDayStatus.COMPLETED) }) { Text("Done") }
                            OutlinedButton(onClick = { onTaskStatus(t, TaskDayStatus.POSTPONED) }) { Text("Postpone") }
                            TextButton(onClick = { onSetPriority(t) }) { Text("Set Priority") }
                            TextButton(onClick = { onEditTask(t) }) { Text("Edit") }
                        }
                    }
                }
            }
        }

        // Scheduled Routines Section (Direct logging without starting a timer!)
        item {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Today's Routines", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row {
                    TextButton(onClick = onViewWeekProgress) { Text("View progress") }
                    TextButton(onClick = onAddHabit) { Text("+ Routine") }
                }
            }
        }

        if (todayHabits.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No routines scheduled for today yet (e.g., Take out trash, Walk 20 min, 3 gym sets).")
                        Button(onClick = onAddHabit, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("+ Add Routine")
                        }
                    }
                }
            }
        } else {
            items(todayHabits, key = { it.habitUuid }) { habit ->
                val checkIn = checkInByHabit[habit.habitUuid]
                val isDone = checkIn?.level == "FULL" || checkIn?.level == "MINIMUM"
                val isQuantified = !habit.unit.isNullOrBlank()

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(habit.title, fontWeight = FontWeight.Bold)
                                val sub = buildString {
                                    if (isQuantified && habit.targetValue != null) {
                                        val cleanT = if (habit.targetValue % 1.0 == 0.0) habit.targetValue.toInt().toString() else habit.targetValue.toString()
                                        append("Target: $cleanT ${habit.unit}")
                                    } else {
                                        append("Simple checkmark")
                                    }
                                    if (!habit.minimumStep.isNullOrBlank()) {
                                        append(" · Min: ${habit.minimumStep}")
                                    }
                                }
                                Text(sub, style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton(onClick = { onEditHabit(habit) }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit routine ${habit.title}")
                            }
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isQuantified) {
                                val loggedLabel = if (checkIn?.level == "FULL" && checkIn.numericValue != null) {
                                    val cleanV = if (checkIn.numericValue % 1.0 == 0.0) checkIn.numericValue.toInt().toString() else checkIn.numericValue.toString()
                                    "✓ Logged: $cleanV ${habit.unit}"
                                } else if (checkIn?.level == "MINIMUM") {
                                    "✓ Logged minimum"
                                } else {
                                    "Log ${habit.unit}"
                                }
                                Button(
                                    onClick = { onOpenNumericHabitLog(habit) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(loggedLabel)
                                }
                            } else {
                                Button(
                                    onClick = {
                                        val next = if (isDone) CheckInLevel.NONE else CheckInLevel.FULL
                                        onLogHabitBinary(habit, next)
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null)
                                    Text(if (isDone) " Done (${checkIn?.level})" else " Mark done")
                                }
                                if (!isDone && !habit.minimumStep.isNullOrBlank()) {
                                    OutlinedButton(
                                        onClick = { onLogHabitBinary(habit, CheckInLevel.MINIMUM) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("Log minimum")
                                    }
                                }
                            }
                            TextButton(
                                onClick = { onStartOptionalRoutineTimer(habit) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Optional timer")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FocusScreen(
    state: PlannerUiState,
    padding: PaddingValues,
    preselectedTask: TaskEntity?,
    onClearPreselectedTask: () -> Unit,
    pickedResourceUri: String?,
    pickedResourceLabel: String?,
    onPickResource: () -> Unit,
    onClearResource: () -> Unit,
    onStartSession: (FocusPreset, TaskEntity?, String, Int, Boolean) -> Unit,
    onEditPreset: (FocusPreset) -> Unit,
    onNewPreset: () -> Unit,
    onQuickCapture: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onUpdateNote: (String) -> Unit,
    onGoingToBed: () -> Unit,
    onFinish: () -> Unit,
    onEndEarly: () -> Unit,
    onSaveSummary: (markTaskDone: Boolean, whereILeftOff: String, continue10Min: Boolean) -> Unit,
    onSaveBedtimeSchedule: (String, Set<Int>, Boolean) -> Unit,
    onActionError: (String) -> Unit
) {
    val context = LocalContext.current
    val active = state.activeSession

    // 1. Finished Session Summary View
    if (active != null && active.state == SessionLifecycleState.COMPLETED) {
        var noteText by remember(active.sessionUuid) { mutableStateOf(active.resumeNote) }
        var markDoneChecked by remember(active.sessionUuid) { mutableStateOf(false) }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${active.presetName} Summary", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("Task: ${active.taskTitle ?: active.presetName}", fontWeight = FontWeight.SemiBold)
                        val focusMins = active.focusedElapsedMs / 60_000L
                        val focusSecs = (active.focusedElapsedMs % 60_000L) / 1000L
                        val pauseMins = active.pausedElapsedMs / 60_000L
                        Text("Actual time: ${focusMins}m ${focusSecs}s · Paused: ${pauseMins}m · Resets: ${active.resetsLoggedCount}")

                        OutlinedTextField(
                            value = noteText,
                            onValueChange = { noteText = it },
                            label = { Text("Save where I left off (for next time)") },
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (active.taskUuid != null && !active.isWindDown) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(checked = markDoneChecked, onCheckedChange = { markDoneChecked = it })
                                Text("  Mark task done for today")
                            }
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onSaveSummary(markDoneChecked, noteText, false) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(if (markDoneChecked) "Mark done & Save" else "Save where I left off")
                            }
                            if (!active.isWindDown) {
                                OutlinedButton(
                                    onClick = { onSaveSummary(false, noteText, true) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("+10 min more")
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    // 2. Running or Paused Focus Session View
    if (active != null && active.isActiveOnDevice) {
        var liveNote by remember(active.sessionUuid) { mutableStateOf(active.resumeNote) }
        var confirmEarlyEnd by remember { mutableStateOf(false) }

        val remSec = (active.remainingFocusMs / 1000L).coerceAtLeast(0L)
        val mins = remSec / 60L
        val secs = remSec % 60L

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "${active.presetName.uppercase()} · ${active.state.name}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = active.taskTitle ?: active.presetName,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = String.format("%02d:%02d", mins, secs),
                            style = MaterialTheme.typography.displayMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (active.feedRemindersEnabled) {
                                "2-min feed reminders: ON for ${active.presetName}"
                            } else {
                                "Feed reminders: OFF for ${active.presetName}"
                            },
                            style = MaterialTheme.typography.bodySmall
                        )

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (active.state == SessionLifecycleState.RUNNING) {
                                OutlinedButton(onClick = onPause, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("Pause / Break")
                                }
                            } else {
                                Button(onClick = onResume, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("Resume")
                                }
                            }

                            Button(onClick = onQuickCapture, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("+ Quick Capture")
                            }

                            if (active.isWindDown) {
                                Button(onClick = onGoingToBed, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("Going to bed")
                                }
                            } else {
                                Button(onClick = onFinish, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("Finish")
                                }
                            }
                        }

                        OutlinedTextField(
                            value = liveNote,
                            onValueChange = {
                                liveNote = it
                                onUpdateNote(it)
                            },
                            label = { Text("Where I left off / Resume note") },
                            modifier = Modifier.fillMaxWidth()
                        )

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!active.resourceUri.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            val i = Intent(Intent.ACTION_VIEW, Uri.parse(active.resourceUri)).apply {
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(i)
                                        }.onFailure {
                                            onActionError("Resource link could not be opened on this device; your task and timer remain intact.")
                                        }
                                    }
                                ) {
                                    Text("Open ${active.resourceLabel ?: "resource"}")
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    if (!launchAppOrWeb(context, "com.openai.chatgpt", "https://chatgpt.com")) {
                                        onActionError("No browser or ChatGPT app available; task remains active.")
                                    }
                                }
                            ) {
                                Text("Ask ChatGPT")
                            }
                            OutlinedButton(
                                onClick = {
                                    if (!launchAppOrWeb(context, "com.anthropic.claude", "https://claude.ai")) {
                                        onActionError("No browser or Claude app available; task remains active.")
                                    }
                                }
                            ) {
                                Text("Ask Claude")
                            }
                        }

                        if (!confirmEarlyEnd) {
                            TextButton(onClick = { confirmEarlyEnd = true }) {
                                Text("End session early", color = MaterialTheme.colorScheme.error)
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onEndEarly) { Text("Confirm End Session") }
                                TextButton(onClick = { confirmEarlyEnd = false }) { Text("Keep going") }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    // 3. Focus Session Setup (Reusable for Study, Work, Fitness, Personal, Wind-down, or Custom)
    var selectedTask by remember(preselectedTask) {
        mutableStateOf(preselectedTask ?: state.activeTasks.firstOrNull { it.isPriority })
    }
    var customTaskTitle by remember { mutableStateOf("") }
    val initialPreset = state.presets.find { it.presetId == selectedTask?.preferredPresetId }
        ?: state.presets.firstOrNull()
        ?: FocusPreset.builtInDefaults().first()
    var selectedPreset by remember(initialPreset.presetId, state.presets) {
        mutableStateOf(state.presets.find { it.presetId == initialPreset.presetId } ?: state.presets.first())
    }
    var durationMinutes by remember(selectedPreset.presetId) {
        mutableIntStateOf(selectedPreset.defaultDurationMinutes)
    }
    var bedtimeHm by remember(state.bedtimePlan?.plannedLocalTimeHm) {
        mutableStateOf(state.bedtimePlan?.plannedLocalTimeHm ?: "22:30")
    }
    var bedtimeReminder by remember(state.bedtimePlan?.reminderEnabled) {
        mutableStateOf(state.bedtimePlan?.reminderEnabled == true)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("START A FOCUS SESSION", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Row {
                            TextButton(onClick = { onEditPreset(selectedPreset) }) { Text("Edit preset") }
                            TextButton(onClick = onNewPreset) { Text("+ Preset") }
                        }
                    }

                    Text("1. Choose Preset:", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.presets.forEach { preset ->
                            FilterChip(
                                selected = selectedPreset.presetId == preset.presetId,
                                onClick = {
                                    selectedPreset = preset
                                    durationMinutes = preset.defaultDurationMinutes
                                },
                                label = { Text(preset.name) }
                            )
                        }
                    }

                    Text("2. Choose or Type Task:", style = MaterialTheme.typography.labelMedium)
                    if (state.activeTasks.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.activeTasks.take(6).forEach { task ->
                                FilterChip(
                                    selected = selectedTask?.taskUuid == task.taskUuid,
                                    onClick = {
                                        selectedTask = if (selectedTask?.taskUuid == task.taskUuid) null else task
                                        onClearPreselectedTask()
                                    },
                                    label = { Text(task.title) }
                                )
                            }
                        }
                    }
                    if (selectedTask == null) {
                        OutlinedTextField(
                            value = customTaskTitle,
                            onValueChange = { customTaskTitle = it },
                            label = { Text("Task name (e.g. Edit a reel, Organize my room)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Text("3. Duration:", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(15, 20, 25, 30, 45, 60).forEach { mins ->
                            FilterChip(
                                selected = durationMinutes == mins,
                                onClick = { durationMinutes = mins },
                                label = { Text("${mins}m") }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = onPickResource) {
                            Text(pickedResourceLabel ?: "Attach PDF / Lecture (optional)")
                        }
                        if (pickedResourceUri != null) {
                            TextButton(onClick = onClearResource) { Text("Clear") }
                        }
                    }

                    if (selectedPreset.feedRemindersEnabled && !state.isFeedAccessibilityEnabled) {
                        Text(
                            "Feed reminders off in Android Settings — you can enable them or start anyway.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    } else if (!selectedPreset.feedRemindersEnabled) {
                        Text(
                            "Feed reminders are turned OFF for \"${selectedPreset.name}\" (no feed cover will appear).",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Button(
                        onClick = {
                            val title = selectedTask?.title ?: customTaskTitle.ifBlank { selectedPreset.name }
                            onStartSession(selectedPreset, selectedTask, title, durationMinutes, false)
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    ) {
                        Text("Start ${selectedPreset.name} (${durationMinutes} min)")
                    }
                }
            }
        }

        // Evening Wind-down & Bedtime Schedule Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("BEDTIME & WIND-DOWN", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = bedtimeHm,
                            onValueChange = { bedtimeHm = it },
                            label = { Text("Planned bedtime (HH:mm)") },
                            modifier = Modifier.weight(1f)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = bedtimeReminder, onCheckedChange = { bedtimeReminder = it })
                            Text(" Reminder")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onSaveBedtimeSchedule(bedtimeHm, setOf(0, 1, 2, 3, 4, 5, 6), bedtimeReminder) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Save bedtime")
                        }
                        Button(
                            onClick = {
                                val windPreset = state.presets.find { it.isWindDown } ?: FocusPreset.builtInDefaults().last()
                                onStartSession(windPreset, null, "Evening Wind-down", windPreset.defaultDurationMinutes, false)
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Start Wind-down")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryScreen(
    state: PlannerUiState,
    padding: PaddingValues,
    onStepDay: (Long) -> Unit,
    onJumpToday: () -> Unit,
    onEditHistoricalHabit: (HabitEntity, String) -> Unit,
    onSaveWeeklyAdjustment: (String, String) -> Unit,
    onCorrectBedtime: (String, Int, Int) -> Unit,
    onSaveJournal: (String, String, String, String, Int) -> Unit,
    onDeleteJournal: (String) -> Unit
) {
    val context = LocalContext.current
    var section by remember { mutableIntStateOf(0) } // 0 = Day, 1 = Weekly Review, 2 = Journal & Archive
    val dayKey = state.selectedHistoryDayKey

    val dayCheckIns = state.allCheckIns.filter { it.dayKey == dayKey }
    val daySessions = state.focusSessions.filter { it.primaryDayKey == dayKey }
    val nightEntry = state.bedtimeEntries.find { it.nightKey == dayKey }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = section == 0, onClick = { section = 0 }, label = { Text("Day") })
                FilterChip(selected = section == 1, onClick = { section = 1 }, label = { Text("Weekly Review") })
                FilterChip(selected = section == 2, onClick = { section = 2 }, label = { Text("Journal & Archive") })
            }
        }

        item {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(onClick = { onStepDay(-1) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("< Prev")
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(dayKey, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (dayKey != state.todayKey) {
                        TextButton(onClick = onJumpToday) { Text("Jump to Today") }
                    }
                }
                OutlinedButton(onClick = { onStepDay(1) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Next >")
                }
            }
        }

        if (section == 0) {
            // Day View
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Focus Sessions on $dayKey", fontWeight = FontWeight.Bold)
                        if (daySessions.isEmpty()) {
                            Text("No focus sessions recorded on this date.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            daySessions.forEach { s ->
                                val presetLabel = FocusPreset.resolveDisplayLabel(s.presetNameSnapshot, s.mode)
                                val mins = s.focusedDurationMs / 60_000L
                                Text("• [$presetLabel] ${s.taskTitleSnapshot} — ${mins} min (${s.endState})")
                                if (s.resumeNoteSnapshot.isNotBlank()) {
                                    Text("   Note: ${s.resumeNoteSnapshot}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Routines on $dayKey", fontWeight = FontWeight.Bold)
                        if (state.allHabits.isEmpty()) {
                            Text("No routines configured.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            state.allHabits.forEach { h ->
                                val rec = dayCheckIns.find { it.habitUuid == h.habitUuid }
                                val valStr = when {
                                    rec == null || rec.level == "NONE" -> "Not logged"
                                    rec.level == "MINIMUM" -> "Minimum (${h.minimumStep ?: "done"})"
                                    rec.numericValue != null && !h.unit.isNullOrBlank() -> {
                                        val clean = if (rec.numericValue % 1.0 == 0.0) rec.numericValue.toInt().toString() else rec.numericValue.toString()
                                        "$clean ${h.unit}"
                                    }
                                    else -> "Completed"
                                }
                                Row(
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("${h.title}: $valStr", modifier = Modifier.weight(1f))
                                    TextButton(onClick = { onEditHistoricalHabit(h, dayKey) }) {
                                        Text("Edit")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                var editHour by remember(dayKey) { mutableStateOf("23") }
                var editMin by remember(dayKey) { mutableStateOf("00") }
                var showBedEdit by remember { mutableStateOf(false) }

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Logged Bedtime (Night $dayKey)", fontWeight = FontWeight.Bold)
                        val planned = nightEntry?.plannedLocalTimeHm ?: state.bedtimePlan?.plannedLocalTimeHm ?: "22:30"
                        val loggedStr = nightEntry?.loggedBedtimeEpochMs?.let {
                            SimpleDateFormat("HH:mm", Locale.US).format(Date(it))
                        } ?: "Not logged"
                        Text("Planned: $planned · Logged bedtime: $loggedStr")
                        if (!showBedEdit) {
                            TextButton(onClick = { showBedEdit = true }) { Text("Edit logged time") }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(value = editHour, onValueChange = { editHour = it }, label = { Text("Hour") }, modifier = Modifier.weight(1f))
                                OutlinedTextField(value = editMin, onValueChange = { editMin = it }, label = { Text("Min") }, modifier = Modifier.weight(1f))
                                Button(onClick = {
                                    onCorrectBedtime(dayKey, editHour.toIntOrNull() ?: 23, editMin.toIntOrNull() ?: 0)
                                    showBedEdit = false
                                }) { Text("Save") }
                            }
                        }
                    }
                }
            }
        } else if (section == 1) {
            // Useful Weekly Review (100% actual saved records)
            val rev = state.weeklyReview
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (rev == null) {
                            Text("Loading weekly review...")
                        } else {
                            var adjustmentInput by remember(rev.weekStartDayKey, rev.savedNextWeekAdjustment) {
                                mutableStateOf(rev.savedNextWeekAdjustment ?: "")
                            }
                            Text(
                                "Week ${rev.weekStartDayKey} → ${rev.weekEndDayKey}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text("Total focus time: ${rev.totalFocusMinutes} min")
                            if (rev.focusMinutesByPreset.isNotEmpty()) {
                                Text(
                                    rev.focusMinutesByPreset.entries.joinToString(" · ") { "${it.key}: ${it.value}m" },
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }

                            HorizontalDivider()
                            Text("Tasks Finished (${rev.finishedTasks.size})", fontWeight = FontWeight.Bold)
                            if (rev.finishedTasks.isEmpty()) {
                                Text("None marked done in this week yet.", style = MaterialTheme.typography.bodySmall)
                            } else {
                                rev.finishedTasks.forEach { t ->
                                    Text("• ${t.taskTitle} (${t.dayKey})")
                                }
                            }

                            HorizontalDivider()
                            Text("Routines Kept Up", fontWeight = FontWeight.Bold)
                            if (rev.routinesKeptUp.isEmpty()) {
                                Text("No scheduled routines in this range.", style = MaterialTheme.typography.bodySmall)
                            } else {
                                rev.routinesKeptUp.forEach { r ->
                                    val numSuffix = if (r.totalNumericValue != null && !r.unit.isNullOrBlank()) {
                                        val clean = if (r.totalNumericValue % 1.0 == 0.0) r.totalNumericValue.toInt().toString() else r.totalNumericValue.toString()
                                        " · Total: $clean ${r.unit}"
                                    } else ""
                                    Text("• ${r.title}: ${r.completedDays}/${r.scheduledDays} days$numSuffix")
                                }
                            }

                            HorizontalDivider()
                            Text("Explicitly Postponed Tasks (${rev.postponedTasks.size})", fontWeight = FontWeight.Bold)
                            if (rev.postponedTasks.isEmpty()) {
                                Text("Zero postponed tasks this week.", style = MaterialTheme.typography.bodySmall)
                            } else {
                                rev.postponedTasks.forEach { p ->
                                    Text("• ${p.taskTitle} (postponed on ${p.dayKey})")
                                }
                            }

                            HorizontalDivider()
                            Text("Pick One Adjustment for Next Week", fontWeight = FontWeight.Bold)
                            OutlinedTextField(
                                value = adjustmentInput,
                                onValueChange = { adjustmentInput = it },
                                label = { Text("e.g., Move gym sets to morning, cap Work sessions at 45m") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = { onSaveWeeklyAdjustment(rev.weekStartDayKey, adjustmentInput) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Save next week's adjustment")
                            }
                        }
                    }
                }
            }
        } else {
            // Private Local Journal & Legacy Becoming Archive
            val existingJ = state.journals.find { it.dayKey == dayKey }
            item {
                var summary by remember(dayKey, existingJ) { mutableStateOf(existingJ?.daySummary ?: "") }
                var wentWell by remember(dayKey, existingJ) { mutableStateOf(existingJ?.wentWell ?: "") }
                var tomorrow by remember(dayKey, existingJ) { mutableStateOf(existingJ?.tomorrowImprovement ?: "") }

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Private Reflection ($dayKey · Stored Locally Only)", fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = summary, onValueChange = { summary = it }, label = { Text("What happened today") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = wentWell, onValueChange = { wentWell = it }, label = { Text("What went well") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = tomorrow, onValueChange = { tomorrow = it }, label = { Text("One step for tomorrow") }, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onSaveJournal(dayKey, summary, wentWell, tomorrow, 4) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Save locally")
                            }
                            if (existingJ != null) {
                                TextButton(onClick = { onDeleteJournal(dayKey) }) { Text("Delete") }
                            }
                        }
                    }
                }
            }

            if (state.voiceReflections.isNotEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Migrated Voice Reflections", fontWeight = FontWeight.Bold)
                            state.voiceReflections.forEach { v ->
                                val status = if (v.isFileAvailable) "Available" else "Audio file unavailable on device"
                                Text("• ${v.dayKey}: ${v.note.ifBlank { "Voice note" }} ($status)")
                            }
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Becoming Read-Only Archive", fontWeight = FontWeight.Bold)
                        Text("View legacy trees, affirmations, and moments in isolated read-only mode.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = {
                                context.startActivity(Intent(context, LegacyBecomingActivity::class.java))
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Open Legacy Becoming Archive")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsScreen(
    state: PlannerUiState,
    padding: PaddingValues,
    onChangeZone: (String) -> Unit,
    onUpdateFeeds: (Boolean, Boolean, Boolean, Boolean) -> Unit,
    onNewPreset: () -> Unit,
    onEditPreset: (FocusPreset) -> Unit,
    onBeginPair: (String) -> Unit,
    onConfirmPair: (String, String) -> Unit,
    onRemoveDevice: () -> Unit,
    onToggleAutoJoin: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onDeleteData: (Boolean, Boolean) -> Unit
) {
    val context = LocalContext.current
    val enabledCsv = state.preferences?.enabledFeedsCsv ?: "INSTAGRAM_REELS,YOUTUBE_SHORTS"
    var reelsOn by remember(enabledCsv) { mutableStateOf(enabledCsv.contains("INSTAGRAM_REELS")) }
    var shortsOn by remember(enabledCsv) { mutableStateOf(enabledCsv.contains("YOUTUBE_SHORTS")) }
    var shadowMode by remember(state.preferences?.shadowFeedMode) { mutableStateOf(state.preferences?.shadowFeedMode == true) }
    var coverFlagOn by remember(state.preferences?.feedCoverFeatureFlagEnabled) {
        mutableStateOf(state.preferences?.feedCoverFeatureFlagEnabled == true)
    }

    var pairCodeInput by remember { mutableStateOf("") }
    var confirmDeleteDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Time zone
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Calendar Time Zone", fontWeight = FontWeight.Bold)
                    Text("Current: ${state.preferences?.timeZoneId ?: "Asia/Kolkata"}")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Asia/Kolkata", "UTC", "Europe/London", "America/New_York").forEach { z ->
                            FilterChip(
                                selected = state.preferences?.timeZoneId == z,
                                onClick = { onChangeZone(z) },
                                label = { Text(z) }
                            )
                        }
                    }
                }
            }
        }

        // Presets & Feed Rules
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Presets & Feed Reminders", fontWeight = FontWeight.Bold)
                        TextButton(onClick = onNewPreset) { Text("+ Custom Preset") }
                    }
                    state.presets.forEach { p ->
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("${p.name} (${p.defaultDurationMinutes}m · Feed: ${if (p.feedRemindersEnabled) "ON" else "OFF"})")
                            TextButton(onClick = { onEditPreset(p) }) { Text("Edit") }
                        }
                    }
                    HorizontalDivider()
                    Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Instagram Reels (DMs & Search kept open)")
                        Switch(checked = reelsOn, onCheckedChange = { reelsOn = it; onUpdateFeeds(reelsOn, shortsOn, shadowMode, coverFlagOn) })
                    }
                    Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("YouTube Shorts (Long-form lessons kept open)")
                        Switch(checked = shortsOn, onCheckedChange = { shortsOn = it; onUpdateFeeds(reelsOn, shortsOn, shadowMode, coverFlagOn) })
                    }
                    Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Enable full-screen Feed Cover at 0:00 (Feature flag)")
                            Text(
                                "OFF by default until verified on physical phone; non-blocking pill still shows countdown.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(checked = coverFlagOn, onCheckedChange = { coverFlagOn = it; onUpdateFeeds(reelsOn, shortsOn, shadowMode, coverFlagOn) })
                    }
                    Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Shadow mode (observe without overlay)")
                        Switch(checked = shadowMode, onCheckedChange = { shadowMode = it; onUpdateFeeds(reelsOn, shortsOn, shadowMode, coverFlagOn) })
                    }
                    OutlinedButton(
                        onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(if (state.isFeedAccessibilityEnabled) "Accessibility: Active" else "Enable Accessibility for Feed Pill")
                    }
                }
            }
        }

        // Optional Pairing & Sync
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Optional Laptop Pairing & Sync", fontWeight = FontWeight.Bold)
                    Text("Pending local changes: ${state.pendingOutboxCount}")
                    val paired = state.preferences?.pairedDeviceName
                    if (paired != null) {
                        Text("Paired with: $paired")
                        Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("Auto-join shared sessions")
                            Switch(
                                checked = state.preferences?.autoJoinSharedSessions == true,
                                onCheckedChange = onToggleAutoJoin
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onSyncNow, modifier = Modifier.heightIn(min = 48.dp)) { Text("Sync now") }
                            OutlinedButton(onClick = onRemoveDevice, modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove device") }
                        }
                    } else {
                        Button(onClick = { onBeginPair("Android Phone") }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Pair a device")
                        }
                        state.activePairingChallenge?.let { ch ->
                            Text("One-time pairing code: ${ch.challengeCode} (valid 5 min)", fontWeight = FontWeight.Bold)
                            OutlinedTextField(value = pairCodeInput, onValueChange = { pairCodeInput = it }, label = { Text("Confirm code") }, modifier = Modifier.fillMaxWidth())
                            OutlinedButton(onClick = { onConfirmPair(pairCodeInput, "Windows Laptop") }) { Text("Confirm Pairing") }
                        }
                    }
                }
            }
        }

        // Export, Import, Delete
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Backups & Data Control", fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onExport, modifier = Modifier.heightIn(min = 48.dp)) { Text("Export data") }
                        OutlinedButton(onClick = onImport, modifier = Modifier.heightIn(min = 48.dp)) { Text("Import backup") }
                        TextButton(onClick = { confirmDeleteDialog = true }) {
                            Text("Delete data", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (confirmDeleteDialog) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Choose deletion scope:")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onDeleteData(true, false); confirmDeleteDialog = false }) {
                                    Text("Delete Local Only")
                                }
                                OutlinedButton(onClick = { onDeleteData(true, true); confirmDeleteDialog = false }) {
                                    Text("Delete Local + Synced")
                                }
                                TextButton(onClick = { confirmDeleteDialog = false }) { Text("Cancel") }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun launchAppOrWeb(context: Context, packageName: String, fallbackHttpsUrl: String): Boolean {
    val pm = context.packageManager
    val launchIntent = pm.getLaunchIntentForPackage(packageName)
    if (launchIntent != null) {
        val ok = runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
        if (ok) return true
    }
    return runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackHttpsUrl)))
        true
    }.getOrDefault(false)
}
