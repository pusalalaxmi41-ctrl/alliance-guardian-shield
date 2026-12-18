package com.alliance.shieldpet

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.alliance.shieldpet.domain.*
import com.alliance.shieldpet.platform.AppRuntimeGraph
import com.alliance.shieldpet.platform.FeedOverlayController
import com.alliance.shieldpet.platform.hours
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant

class GuardianAccessibilityService : AccessibilityService() {
    private companion object {
        const val CHROME = "com.android.chrome"
        val socialByPackage = SocialApp.values().associateBy { it.packageId }
    }

    private val graph by lazy { AppRuntimeGraph.get(this) }
    private val shield get() = graph.shield
    private val coordinator get() = graph.sessionCoordinator
    private var visit = EverydayVisit()
    private val handler = Handler(Looper.getMainLooper())
    private val checkWindow = Runnable { inspect() }
    private var lastCheck = 0L
    private var lastSave = 0L
    private var lastPackage = ""
    private var dismissedPackage: String? = null
    private var matchedSite = false
    private var showingBlock = false
    private var usingFocus = false
    private var feedVisible = false

    private val overlay: FeedOverlayController by lazy {
        FeedOverlayController(
            context = this,
            onReturnToTask = { leaveForDashboard() },
            onTakeABreak = {
                if (usingFocus) coordinator.takeABreakFromFeedCover()
                leaveForDashboard()
            },
            onAllowTwoMoreMinutes = {
                if (usingFocus) coordinator.grantFeedExtension()
                else {
                    visit.extend(SystemClock.elapsedRealtime(), System.currentTimeMillis())
                    visit.checkpoint()?.let(shield::saveVisit)
                }
                inspect()
            },
            onIncorrectMatch = {
                if (showingBlock) {
                    // Only a deliberate tap on the Chrome cover navigates back.
                    if (lastPackage == CHROME) performGlobalAction(GLOBAL_ACTION_BACK)
                } else {
                    if (usingFocus) coordinator.dismissIncorrectFeedMatch()
                    else dismissedPackage = lastPackage
                    clearSurface()
                }
            },
            onEndSession = { endFocus() }
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        visit = EverydayVisit(shield.loadVisit())
        overlay.attachWindowManager(requireNotNull(getSystemService(WindowManager::class.java)))
        shield.connected.value = true
        inspect()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !shield.connected.value) return
        // Resolve the actual foreground window. Never read event text or keyboard input.
        val changed = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (!changed && SystemClock.elapsedRealtime() - lastCheck < 250L) return
        val sourcePackage = event.packageName?.toString()
        if (!changed && sourcePackage != CHROME && (sourcePackage == null || sourcePackage !in socialByPackage)) return
        inspect()
    }

    private fun inspect() {
        handler.removeCallbacks(checkWindow)
        lastCheck = SystemClock.elapsedRealtime()
        val rules = shield.rules.value
        val session = coordinator.session.value
        val inFocus = session?.isActiveOnDevice == true && session.feedRemindersEnabled
        val now = Instant.now()
        if (!inFocus && !rules.everyday && !rules.chromeEnabled && rules.alwaysBlocked.isEmpty() &&
            !rules.bedtimeEnabled && rules.panicUntil <= now.toEpochMilli()
        ) {
            clearSurface()
            return
        }

        val audio = getSystemService(AudioManager::class.java)?.mode
        if (getSystemService(PowerManager::class.java)?.isInteractive != true ||
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false ||
            audio == AudioManager.MODE_IN_CALL || audio == AudioManager.MODE_IN_COMMUNICATION
        ) {
            clearSurface()
            return
        }

        val windowsNow = runCatching { windows }.getOrNull().orEmpty()
        val foreground = windowsNow.singleOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val root = if (foreground?.isActive == true) runCatching { foreground.root }.getOrNull() else null
        val pkg = root?.packageName?.toString().orEmpty()
        if (pkg != lastPackage) {
            dismissedPackage = null
            matchedSite = false
            lastPackage = pkg
        }
        val social = socialByPackage[pkg]
        val chrome = pkg == CHROME && rules.chromeEnabled
        val watchFeed = (inFocus || rules.everyday) &&
            (social == SocialApp.INSTAGRAM || social == SocialApp.YOUTUBE)
        val watchApp = social != null && (social in rules.alwaysBlocked ||
            (social in rules.selected && (rules.bedtimeEnabled || rules.panicUntil > now.toEpochMilli())))
        if (root == null || !(chrome || watchFeed || watchApp)) {
            clearSurface()
            return
        }

        // Check the next boundary even when a video keeps playing without UI events.
        handler.postDelayed(checkWindow, 1000)
        val site = if (chrome) {
            val location = root.findAccessibilityNodeInfosByViewId("com.android.chrome:id/url_bar")
                .firstOrNull { it.isVisibleToUser && !it.isFocused && !it.isPassword && !it.isAccessibilityFocused }
            location?.text?.let { DestinationRules.evaluate(it.toString(), rules) }
        } else null
        val hours = if (rules.bedtimeEnabled) shield.plan.value?.hours(rules.releaseTime) else null
        val decision = rules.decide(social, site, now, hours, matchedSite)
        if (decision.startPanic) shield.startPanic(rules.panicMinutes)
        matchedSite = decision.matchedContent
        val target = decision.app
        val reason = decision.block
        if (reason != null) {
            leaveFeed()
            showingBlock = true
            val title = when (reason) {
                BlockReason.CONTENT -> "This site matches a rule"
                BlockReason.BEDTIME -> "Time to wind down"
                BlockReason.PANIC -> "Panic is active"
                BlockReason.ALWAYS -> "App paused"
            }
            val detail = when (reason) {
                BlockReason.CONTENT -> "A private Chrome rule is active on this phone."
                BlockReason.BEDTIME -> "${target?.label} is paused until ${rules.releaseTime}."
                BlockReason.PANIC -> "${target?.label} · ${(rules.panicUntil - now.toEpochMilli() + 59_999) / 60_000} min left"
                BlockReason.ALWAYS -> "${target?.label} is on your blocked list."
            }
            overlay.showBlock(title, detail, reason == BlockReason.BEDTIME, chrome)
            return
        }
        showingBlock = false
        if (!watchFeed || dismissedPackage == pkg) {
            leaveFeed()
            overlay.clearAll()
            return
        }
        if (!inFocus && !feedVisible && visit.checkpoint() != null && !shield.hasVisit()) {
            visit = EverydayVisit()
        }
        val viewIds = linkedSetOf<String>()
        val tabs = linkedSetOf<String>()
        collectStructuralCuesOnly(root, viewIds, tabs, 0, intArrayOf(0))
        val observation = WindowStructureObservation(pkg, root.className?.toString(), viewIds, tabs)
        if (usingFocus != inFocus) leaveFeed()
        usingFocus = inFocus
        if (inFocus) {
            val current = coordinator.onWindowObservation(observation)
            val feed = current?.feedAllowance
            feedVisible = feed?.activeFeedLabel != null
            if (current == null || graph.shadowMode) overlay.clearAll()
            else overlay.renderFeed(feed, current.returnActionLabel, current.taskTitle ?: current.presetName,
                current.isWindDown, graph.coverEnabled)
        } else {
            val result = graph.classifier.classify(observation)
            val snapshot = visit.observe(result, pkg, lastCheck, now.toEpochMilli())
            val wasVisible = feedVisible
            feedVisible = result is SurfaceClassification.FeedActive
            if (wasVisible != feedVisible || (feedVisible && lastCheck - lastSave >= 5000L)) {
                visit.checkpoint()?.let(shield::saveVisit)
                lastSave = lastCheck
            }
            if (graph.shadowMode) overlay.clearAll()
            else overlay.renderFeed(snapshot, "Leave feed", null, false, graph.coverEnabled)
        }
    }

    private fun leaveFeed() {
        if (!feedVisible) return
        val outside = WindowStructureObservation("")
        if (usingFocus) coordinator.onWindowObservation(outside)
        else {
            visit.observe(SurfaceClassification.NotFeed(ClassifierReason.PACKAGE_NOT_SELECTED),
                "", SystemClock.elapsedRealtime(), System.currentTimeMillis())
            visit.checkpoint()?.let(shield::saveVisit)
        }
        feedVisible = false
    }

    private fun clearSurface() {
        handler.removeCallbacks(checkWindow)
        leaveFeed()
        showingBlock = false
        overlay.clearAll()
    }

    private fun leaveForDashboard() {
        val destination = if (usingFocus && !showingBlock) "focus" else "shield"
        clearSurface()
        startActivity(Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("destination", destination)
        })
    }

    private fun endFocus() {
        val result = coordinator.endSessionEarly("Ended from feed cover")
        if (result is SessionTransitionResult.Success) {
            graph.appScope.launch(Dispatchers.IO) {
                graph.repository.commitFinishedFocusSession(result.snapshot, graph.dayTracker.todayKey.value)
                if (coordinator.session.value?.sessionUuid == result.snapshot.sessionUuid) {
                    coordinator.clearFinishedSession()
                }
            }
        }
        leaveForDashboard()
    }

    private fun collectStructuralCuesOnly(
        node: AccessibilityNodeInfo?,
        viewIds: MutableSet<String>,
        selectedTabs: MutableSet<String>,
        depth: Int,
        visited: IntArray
    ) {
        if (node == null || depth > 7 || visited[0] > 60 || !node.isVisibleToUser) return
        visited[0]++

        node.viewIdResourceName?.let { id ->
            if (id.isNotBlank()) viewIds.add(id)
        }
        if (node.isSelected) {
            val desc = node.contentDescription?.toString()?.trim()?.lowercase()
            if (desc == "reels" || desc == "shorts") {
                selectedTabs.add(desc)
            }
        }

        val count = node.childCount
        for (i in 0 until count) {
            if (visited[0] > 60) break
            collectStructuralCuesOnly(node.getChild(i), viewIds, selectedTabs, depth + 1, visited)
        }
    }


    override fun onUnbind(intent: Intent?): Boolean {
        shield.connected.value = false
        clearSurface()
        return super.onUnbind(intent)
    }

    override fun onInterrupt() = clearSurface()

    override fun onDestroy() {
        shield.connected.value = false
        clearSurface()
        super.onDestroy()
    }
}
