package com.alliance.shieldpet.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.alliance.shieldpet.domain.PanicExitRequest
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.alliance.shieldpet.domain.DestinationRules
import com.alliance.shieldpet.domain.SocialApp
import com.alliance.shieldpet.domain.SupportedFeed
import com.alliance.shieldpet.platform.ShieldStore
import com.alliance.shieldpet.platform.hours
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun ShieldScreen(model: PlannerViewModel, state: PlannerUiState, padding: PaddingValues) {
    val store = model.shield
    val rules by store.rules.collectAsState()
    val connected by store.connected.collectAsState()
    val context = LocalContext.current
    val uninstallBlocked by store.uninstallBlocked.collectAsState()
    var exitRequest by remember(rules.panicUntil) { mutableStateOf<PanicExitRequest?>(null) }
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(rules.panicUntil) {
        while (true) {
            now = Instant.now()
            delay(if (now.toEpochMilli() < rules.panicUntil) 1000L else 15_000L)
        }
    }
    val guarded = rules.changesPaused(now.toEpochMilli())
    val left = (rules.panicUntil - now.toEpochMilli() + 999) / 1000
    val hours = state.bedtimePlan?.hours(rules.releaseTime)
    val night = hours?.activeNight(now)
    val nextStart = hours?.nextReminder(now, 0, rules.skippedNight)?.atZone(hours.zone)
    val nextLabel = nextStart?.format(DateTimeFormatter.ofPattern("EEE, HH:mm"))
    val nightOn = rules.bedtimeEnabled && night != null && night.toString() != rules.skippedNight
    val selected = rules.selected.joinToString { it.label }
    val prefs = state.preferences

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(color = Color(0xFF193C33), contentColor = Color.White, shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Shield, null)
                        Text(when {
                            !connected -> "App access needed"
                            left > 0 -> "Panic active"
                            nightOn -> "Bedtime active"
                            else -> "Shield connected"
                        }, fontWeight = FontWeight.SemiBold)
                    }
                    if (left > 0) {
                        Text(String.format(Locale.ROOT, "%02d:%02d", left / 60, left % 60),
                            style = MaterialTheme.typography.displayMedium)
                        Text(if (connected) "Paused · $selected" else "Timer only · app access is off")
                        val pending = exitRequest
                        if (guarded && pending != null) {
                            val wait = pending.secondsLeft(SystemClock.elapsedRealtime())
                            Text("Take a moment. Your timer will keep running unless you confirm.")
                            Button(onClick = { store.endPanic(pending) }, enabled = wait == 0L,
                                modifier = Modifier.fillMaxWidth()) {
                                Text(if (wait > 0L) "Confirm in ${wait}s" else "Confirm end Panic")
                            }
                            OutlinedButton(onClick = { exitRequest = null }, modifier = Modifier.fillMaxWidth()) {
                                Text("Keep Panic on", color = Color.White)
                            }
                        } else {
                            Button(onClick = {
                                if (guarded) exitRequest = PanicExitRequest(rules.panicUntil, SystemClock.elapsedRealtime())
                                else store.endPanic(null)
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text(if (guarded) "End Panic early · 30s wait" else "End Panic")
                            }
                        }
                    } else {
                        Text(if (selected.isEmpty()) "Choose apps below to use Panic." else "Panic pauses $selected.",
                            style = MaterialTheme.typography.bodyLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(5, 15, 30).forEach { minutes ->
                                OutlinedButton(
                                    onClick = { store.update { it.copy(panicMinutes = minutes) } },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    contentPadding = PaddingValues(6.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (minutes == rules.panicMinutes) Color(0xFFD8EBDD) else Color.Transparent,
                                        contentColor = if (minutes == rules.panicMinutes) Color(0xFF15332C) else Color.White
                                    )
                                ) { Text("$minutes min") }
                            }
                        }
                        Button(
                            onClick = { store.startPanic(rules.panicMinutes) },
                            enabled = connected && rules.selected.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFFDAA3), contentColor = Color(0xFF382408),
                                disabledContainerColor = Color(0xFF405F55), disabledContentColor = Color.White
                            )
                        ) { Text("Start Panic · ${rules.panicMinutes} min", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
        if (!connected) item {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Shield uses Android Accessibility to recognize selected apps and feed controls and show your reminders. Optional Chrome rules check visible addresses locally. Your messages and addresses stay out of logs.")
                OutlinedButton(onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        .onFailure { model.reportActionMessage("Open Android Settings → Accessibility → Alliance Shield", true) }
                }) { Text("Open accessibility settings") }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (guarded) {
                        Text("Protect Panic is on", fontWeight = FontWeight.SemiBold)
                        Text("Rule edits, backup imports and data deletion are paused until Panic ends.")
                    } else {
                        RuleSwitch("Protect Panic", rules.protectPanic) { enabled ->
                            store.update { it.copy(protectPanic = enabled) }
                        }
                        Text("During Panic, pause rule edits, backup imports and data deletion. Ending early takes 30 seconds and a confirmation.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider()
                    Text(when (uninstallBlocked) {
                        true -> "Uninstall blocked by Android device policy"
                        false -> "No Android uninstall restriction detected"
                        null -> "Android uninstall status unknown"
                    }, fontWeight = FontWeight.Medium)
                    Text("Accessibility cannot prevent uninstalling Shield or clearing its data in Android Settings.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (guarded) return@LazyColumn
        item {
            RuleSection(Icons.Default.HourglassTop, "Reels & Shorts", when {
                prefs?.enabledFeedsCsv?.isBlank() == true -> "No feeds selected"
                prefs?.shadowFeedMode == true -> "Observation only · reminders hidden"
                rules.everyday -> "Everyday · shared 2 min per visit"
                else -> "Only in enabled Focus presets"
            }) {
                RuleSwitch("Also limit outside Focus", rules.everyday) { enabled ->
                    store.update { it.copy(everyday = enabled) }
                }
                Text("Time carries across feeds. Leave both for 15 minutes to reset your visit. Focus presets use their own allowance.", style = MaterialTheme.typography.bodySmall)
                if (prefs != null) {
                    val feeds = prefs.enabledFeedsCsv.split(",")
                    val reels = SupportedFeed.INSTAGRAM_REELS.name in feeds
                    val shorts = SupportedFeed.YOUTUBE_SHORTS.name in feeds
                    RuleSwitch("Instagram Reels", reels) {
                        model.updateFeedSettings(it, shorts, prefs.shadowFeedMode, prefs.feedCoverFeatureFlagEnabled)
                    }
                    RuleSwitch("YouTube Shorts", shorts) {
                        model.updateFeedSettings(reels, it, prefs.shadowFeedMode, prefs.feedCoverFeatureFlagEnabled)
                    }
                    RuleSwitch("Cover feed at zero", prefs.feedCoverFeatureFlagEnabled) {
                        model.updateFeedSettings(reels, shorts, prefs.shadowFeedMode, it)
                    }
                    Text("Try the countdown in your apps before turning on the cover. Check that messages and normal videos stay open.", style = MaterialTheme.typography.bodySmall)
                    RuleSwitch("Observe feeds without reminders", prefs.shadowFeedMode) {
                        model.updateFeedSettings(reels, shorts, it, prefs.feedCoverFeatureFlagEnabled)
                    }
                }
            }
        }
        item {
            RuleSection(Icons.Default.Apps, "Whole apps", "${rules.selected.size} for Panic and bedtime · ${rules.alwaysBlocked.size} always paused") {
                Text("Whole-app rules also cover messages and longer videos inside that app.")
                Text("For one-tap Panic, edit Android Quick Settings and add Shield Panic. It uses your selected duration.",
                    style = MaterialTheme.typography.bodySmall)
                SocialApp.values().forEach { app ->
                    Column {
                        Text(app.label, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = app in rules.selected, onClick = {
                                store.update {
                                    val targets = if (app in it.selected) it.selected - app else it.selected + app
                                    it.copy(
                                        selected = targets,
                                        panicUntil = if (targets.isEmpty()) 0L else it.panicUntil,
                                        autoPanic = it.autoPanic && targets.isNotEmpty(),
                                        bedtimeEnabled = it.bedtimeEnabled && targets.isNotEmpty()
                                    )
                                }
                            }, label = { Text("Panic & bedtime") })
                            FilterChip(selected = app in rules.alwaysBlocked, onClick = {
                                store.update {
                                    it.copy(alwaysBlocked = if (app in it.alwaysBlocked) it.alwaysBlocked - app else it.alwaysBlocked + app)
                                }
                            }, label = { Text("Always pause") })
                        }
                    }
                }
            }
        }
        item {
            RuleSection(Icons.Default.Language, "Chrome & Auto Panic",
                if (rules.chromeEnabled) "${rules.domains.size} sites · ${rules.phrases.size} phrases" else "Off · private rules on this phone"
            ) { ChromeEditor(store) }
        }
        item {
            val plan = state.bedtimePlan
            RuleSection(Icons.Default.Bedtime, "Bedtime", when {
                nightOn -> "Active until ${rules.releaseTime}"
                night != null && night.toString() == rules.skippedNight -> "Skipped tonight"
                rules.bedtimeEnabled && nextLabel != null -> "Next pause $nextLabel – ${rules.releaseTime}"
                plan?.reminderEnabled == true -> "Reminder only"
                else -> "App limits off"
            }) {
                if (plan != null) BedtimeEditor(model, state)
                else Text("Loading bedtime settings…")
            }
        }
        if (hours != null && (rules.bedtimeEnabled || state.bedtimePlan.reminderEnabled)) item {
            val today = now.atZone(hours.zone).toLocalDate()
            val occurrence = night ?: hours.nextReminder(now, 0, null)?.atZone(hours.zone)
                ?.toLocalDate()?.takeIf { it == today }
            if (occurrence != null) {
                val skipped = rules.skippedNight == occurrence.toString()
                OutlinedButton(onClick = {
                    store.update { it.copy(skippedNight = if (skipped) null else occurrence.toString()) }
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (skipped) "Restore tonight’s schedule" else "Skip tonight’s schedule")
                }
            }
        }
    }
}

@Composable
private fun RuleSection(icon: ImageVector, title: String, summary: String, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth()) {
            TextButton(onClick = { open = !open }, shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(16.dp)) {
                Icon(icon, null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    if (open) "Collapse $title" else "Expand $title")
            }
            if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

@Composable
private fun RuleSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = change)
    }
}

@Composable
private fun ChromeEditor(store: ShieldStore) {
    val rules by store.rules.collectAsState()
    var domain by remember { mutableStateOf("") }
    var phrase by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf("") }
    Text("Only Chrome on this phone is supported. Check the visible address after navigation in Chrome. Site rules include subdomains. Phrases match exact words in visible hosts, paths and Google search URLs. Hidden addresses and page contents are skipped.")
    RuleSwitch("Check Chrome destinations", rules.chromeEnabled) { on -> store.update { it.copy(chromeEnabled = on) } }
    if (rules.chromeEnabled) {
        Text("Selected whole-app rules also apply to their sites in Chrome.", style = MaterialTheme.typography.bodySmall)
        if (rules.selected.isNotEmpty()) {
            RuleSwitch("Start Panic on a match", rules.autoPanic) { on -> store.update { it.copy(autoPanic = on) } }
            Text("A match covers this destination. Auto Panic also pauses the selected apps for ${rules.panicMinutes} minutes.", style = MaterialTheme.typography.bodySmall)
        } else Text("Select whole apps to use Auto Panic. Site rules still cover matching destinations.")
        OutlinedTextField(value = domain, onValueChange = { domain = it.take(253) }, singleLine = true,
            label = { Text("Website · example.org") }, modifier = Modifier.fillMaxWidth())
        val host = domain.trim().lowercase()
        TextButton(onClick = { store.update { it.copy(domains = it.domains + host) }; domain = "" },
            enabled = DestinationRules.validDomain(host) && host !in rules.domains) { Text("Add site") }
        rules.domains.sorted().forEach { item ->
            RemoveRule(item) { store.update { it.copy(domains = it.domains - item) } }
        }
        OutlinedTextField(value = phrase, onValueChange = { phrase = it.take(80) }, singleLine = true,
            label = { Text("Word or phrase") }, modifier = Modifier.fillMaxWidth())
        val term = DestinationRules.normalize(phrase)
        TextButton(onClick = { store.update { it.copy(phrases = it.phrases + term) }; phrase = "" },
            enabled = term.isNotEmpty() && term !in rules.phrases) { Text("Add phrase") }
        rules.phrases.sorted().forEach { item ->
            RemoveRule(item) { store.update { it.copy(phrases = it.phrases - item) } }
        }
        OutlinedTextField(value = preview, onValueChange = { preview = it.take(512) }, singleLine = true,
            label = { Text("Test an address here") }, modifier = Modifier.fillMaxWidth())
        if (preview.isNotBlank()) Text(when (DestinationRules.evaluate(preview.trim(), rules)?.restricted) {
            true -> "Matches a content rule · preview only"
            false -> "No content rule matches"
            null -> "Use a complete web address"
        })
    }
}

@Composable
private fun RemoveRule(text: String, remove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f))
        IconButton(onClick = remove) { Icon(Icons.Default.Delete, "Remove $text") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BedtimeEditor(model: PlannerViewModel, state: PlannerUiState) {
    val plan = state.bedtimePlan ?: return
    val store = model.shield
    val rules by store.rules.collectAsState()
    val status by model.reminder.status.collectAsState()
    var start by rememberSaveable(plan.plannedLocalTimeHm) { mutableStateOf(plan.plannedLocalTimeHm) }
    var end by rememberSaveable(rules.releaseTime) { mutableStateOf(rules.releaseTime.toString()) }
    var block by rememberSaveable(rules.bedtimeEnabled) { mutableStateOf(rules.bedtimeEnabled) }
    var remind by rememberSaveable(plan.reminderEnabled) { mutableStateOf(plan.reminderEnabled) }
    var days by remember(plan.daysOfWeekCsv) { mutableStateOf(plan.daysOfWeekCsv.split(",").mapNotNull { it.toIntOrNull() }.toSet()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.onAppResumed()
    }
    val startTime = parseTime(start)
    val endTime = parseTime(end)
    Text("Select the nights when the schedule starts. Times use ${plan.timeZoneId}. Change the time zone in Settings.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat").forEachIndexed { index, day ->
            FilterChip(selected = index in days, onClick = {
                days = if (index in days) days - index else days + index
            }, label = { Text(day) })
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = start, onValueChange = { start = it.take(5) },
            label = { Text("Start") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(value = end, onValueChange = { end = it.take(5) },
            label = { Text("End") }, singleLine = true, modifier = Modifier.weight(1f))
    }
    RuleSwitch("Pause selected whole apps", block) { block = it }
    if (block) Text(rules.selected.joinToString { it.label }.ifEmpty { "Choose at least one app in Whole apps." })
    RuleSwitch("Remind me 15 minutes before", remind) {
        remind = it
        if (it && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val error = when {
        days.isEmpty() -> "Select at least one night."
        startTime == null || endTime == null -> "Use 24-hour times, for example 22:30 and 07:00."
        startTime == endTime -> "Choose different start and end times."
        block && rules.selected.isEmpty() -> "Select an app or switch off the pause."
        else -> null
    }
    if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    Button(onClick = {
        if (endTime != null) model.saveBedtimeSchedule(start, days, remind, endTime, block)
    }, enabled = error == null, modifier = Modifier.fillMaxWidth()) { Text("Save bedtime") }
    Text(status, style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = {
        val sent = model.reminder.notifyOwner(test = true)
        if (!sent && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        model.reportActionMessage(if (sent) "Test notification sent" else "Enable notifications in Android settings", !sent)
    }) { Text("Test reminder") }
}

private fun parseTime(value: String): LocalTime? =
    if (value.length != 5) null else runCatching { LocalTime.parse(value) }.getOrNull()
