package com.begenc.phonecontrol.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.ControlMode
import com.begenc.phonecontrol.data.ProfileStore

enum class Route { HOME, SETTINGS, FACE, EYES, GAZE, QUICK_FIX, EYE_TEST, HAND, HAND_TEST }

@Composable
fun AppRoot(act: MainActivity, settings: AppSettings) {
    // Ekran + sihirbazda sıradaki adımlar
    var current by rememberSaveable {
        mutableStateOf(runCatching { Route.valueOf(act.intent?.getStringExtra("route") ?: "HOME") }.getOrDefault(Route.HOME))
    }
    var queue by rememberSaveable { mutableStateOf(listOf<Route>()) }
    var flowTotal by rememberSaveable { mutableIntStateOf(0) }
    val step = flowTotal - queue.size

    fun go(r: Route) { current = r }
    fun home() { queue = emptyList(); current = Route.HOME }
    fun next() {
        if (queue.isEmpty()) home() else { current = queue.first(); queue = queue.drop(1) }
    }
    fun startFlow(steps: List<Route>) { if (steps.isEmpty()) return; flowTotal = steps.size; current = steps.first(); queue = steps.drop(1) }

    fun setupFlow(mode: ControlMode, full: Boolean) {
        val face = full || ProfileStore.loadFace(act) == null
        val steps = buildList {
            if (face) add(Route.FACE)
            if (mode == ControlMode.EYE) { add(Route.EYES); add(Route.GAZE); add(Route.EYE_TEST) } else { add(Route.HAND); add(Route.HAND_TEST) }
        }
        startFlow(steps)
    }

    BackHandler(enabled = current != Route.HOME) { home() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        AnimatedContent(current, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "nav") { r ->
            when (r) {
                Route.HOME -> HomeScreen(
                    act, settings,
                    onSettings = { go(Route.SETTINGS) },
                    onSetup = { mode, full -> setupFlow(mode, full) },
                    onQuickFix = { startFlow(listOf(Route.QUICK_FIX)) },
                    onTest = { startFlow(listOf(if (settings.mode == ControlMode.EYE) Route.EYE_TEST else Route.HAND_TEST)) },
                    onEnrollFace = { startFlow(listOf(Route.FACE)) },
                )
                Route.SETTINGS -> SettingsScreen(act, settings, onBack = { home() }, onEnrollFace = { startFlow(listOf(Route.FACE)) })
                Route.FACE -> FaceEnrollScreen(act, step, flowTotal, onDone = { next() }, onCancel = { home() })
                Route.EYES -> EyeSetupScreen(act, step, flowTotal, onDone = { next() }, onCancel = { home() })
                Route.GAZE -> GazeCalibScreen(act, step, flowTotal, quick = false, onDone = { next() }, onCancel = { home() })
                Route.QUICK_FIX -> GazeCalibScreen(act, step, flowTotal, quick = true, onDone = { next() }, onCancel = { home() })
                Route.EYE_TEST -> PlaygroundScreen(act, ControlMode.EYE, step, flowTotal, onDone = { next() }, onRecalibrate = { startFlow(listOf(Route.GAZE, Route.EYE_TEST)) })
                Route.HAND -> HandSetupScreen(act, step, flowTotal, onDone = { next() }, onCancel = { home() })
                Route.HAND_TEST -> PlaygroundScreen(act, ControlMode.HAND, step, flowTotal, onDone = { next() }, onRecalibrate = { startFlow(listOf(Route.HAND, Route.HAND_TEST)) })
            }
        }
    }
}
