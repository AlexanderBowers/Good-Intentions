package com.example.goodintentions.ui.alert

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.Visibility
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.goodintentions.R
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.containsString
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device UI tests for the check-in screen: what the user sees for each kind of
 * check-in. Launches AlertActivity directly with the extras UsageTrackingService sends.
 *
 * Run without uninstalling the app (connectedAndroidTest would uninstall it):
 *   gradlew assembleDebug assembleDebugAndroidTest, adb install -r both APKs, then
 *   adb shell am instrument -w com.cloudydaygames.goodintentions.debug.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class AlertActivityTest {

    private fun launch(configure: Intent.() -> Unit): ActivityScenario<AlertActivity> =
        ActivityScenario.launch(
            Intent(ApplicationProvider.getApplicationContext(), AlertActivity::class.java).apply(configure)
        )

    @Test
    fun onOpenCheckInShowsAppNameRoutineAndIntention() {
        launch {
            putExtra(AlertActivity.EXTRA_TRIGGER_TYPE, AlertActivity.TRIGGER_TYPE_ON_OPEN)
            putExtra(AlertActivity.EXTRA_APP_PACKAGE, "com.android.settings")
            putExtra(AlertActivity.EXTRA_INTENTION_TEXT, "Write the tests")
            putExtra(AlertActivity.EXTRA_ROUTINE_LABEL, "🎮 Critical Count")
            putExtra(AlertActivity.EXTRA_THRESHOLD_MINUTES, 7)
        }.use {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val routineLabel = context.getString(R.string.alert_routine_pill, "🎮 Critical Count", 7)
            onView(withId(R.id.tvRoutineLabel)).check(matches(allOf(isDisplayed(), withText(routineLabel))))
            onView(withId(R.id.tvTitle)).check(matches(withText(R.string.alert_greeting_on_open)))
            // App label, not the package name
            onView(withId(R.id.tvMessage)).check(matches(withText(containsString("Settings"))))
            onView(withId(R.id.tvMessage)).check(matches(withText(org.hamcrest.Matchers.not(containsString("com.android")))))
            onView(withId(R.id.tvIntentionText)).check(matches(withText("Write the tests")))
        }
    }

    @Test
    fun thresholdCheckInShowsMinutes() {
        launch {
            putExtra(AlertActivity.EXTRA_TRIGGER_TYPE, AlertActivity.TRIGGER_TYPE_THRESHOLD)
            putExtra(AlertActivity.EXTRA_DURATION_MS, 5 * 60_000L)
            putExtra(AlertActivity.EXTRA_APP_PACKAGE, "com.android.settings")
        }.use {
            onView(withId(R.id.tvTitle)).check(matches(withText(R.string.alert_greeting_first)))
            onView(withId(R.id.tvMessage)).check(matches(withText(containsString("5 minutes"))))
        }
    }

    @Test
    fun repeatLevelUsesGentleEscalation() {
        launch {
            putExtra(AlertActivity.EXTRA_DURATION_MS, 2 * 60_000L)
            putExtra(AlertActivity.EXTRA_ALERT_LEVEL, "REPEAT")
        }.use {
            onView(withId(R.id.tvTitle)).check(matches(withText(R.string.alert_greeting_repeat)))
        }
    }

    @Test
    fun noRoutineOrIntentionHidesThoseViews() {
        launch {
            putExtra(AlertActivity.EXTRA_DURATION_MS, 5 * 60_000L)
        }.use {
            onView(withId(R.id.tvRoutineLabel)).check(matches(withEffectiveVisibility(Visibility.GONE)))
            onView(withId(R.id.cardIntention)).check(matches(withEffectiveVisibility(Visibility.GONE)))
        }
    }

    @Test
    fun oneAcknowledgementThatCloses() {
        launch {
            putExtra(AlertActivity.EXTRA_DURATION_MS, 2 * 60_000L)
            putExtra(AlertActivity.EXTRA_THRESHOLD_MINUTES, 2)
        }.use { scenario ->
            onView(withId(R.id.btnAcknowledge)).check(matches(withText(R.string.alert_btn_acknowledge)))
            // The hint names the routine's real interval
            onView(withId(R.id.tvAcknowledgeHint)).check(matches(withText(containsString("2 min"))))
            onView(withId(R.id.btnAcknowledge)).perform(click())
            // finish() is asynchronous: wait (up to 3 s) for the screen to close
            val deadline = System.currentTimeMillis() + 3_000
            while (scenario.state != androidx.lifecycle.Lifecycle.State.DESTROYED &&
                   System.currentTimeMillis() < deadline) Thread.sleep(50)
            org.junit.Assert.assertEquals(androidx.lifecycle.Lifecycle.State.DESTROYED, scenario.state)
        }
    }

    @Test
    fun alreadyDoneChecksOffItemAndShowsNext() {
        val app = ApplicationProvider.getApplicationContext<com.example.goodintentions.GoodIntentionsApplication>()
        val repo = app.configRepository
        val saved = kotlinx.coroutines.runBlocking { repo.intentionListFlow.first() }
        val startedMs = System.currentTimeMillis()
        try {
            kotlinx.coroutines.runBlocking {
                repo.updateIntentionList(listOf(
                    com.example.goodintentions.config.IntentionItem(text = "Reply to Sam"),
                    com.example.goodintentions.config.IntentionItem(text = "Fold laundry"),
                ))
            }
            launch {
                putExtra(AlertActivity.EXTRA_DURATION_MS, 5 * 60_000L)
                putExtra(AlertActivity.EXTRA_INTENTION_TEXT, "Reply to Sam")
            }.use {
                onView(withId(R.id.btnIntentionDone)).perform(click())
                Thread.sleep(800) // DataStore write + card cross-fade
                onView(withId(R.id.tvIntentionText)).check(matches(withText("Fold laundry")))
                val remaining = kotlinx.coroutines.runBlocking { repo.intentionListFlow.first() }.map { it.text }
                org.junit.Assert.assertEquals(listOf("Fold laundry"), remaining)
            }
        } finally {
            kotlinx.coroutines.runBlocking {
                repo.updateIntentionList(saved)
                // Leave the device's real history as it was
                val dao = com.example.goodintentions.data.AppDatabase.getDatabase(app).intentionCompletionDao()
                val recorded = dao.completedSince(startedMs).first().filter { it.text == "Reply to Sam" }
                org.junit.Assert.assertEquals(1, recorded.size)
                recorded.forEach { dao.delete(it.id) }
            }
        }
    }

    @Test
    fun leavingWithHomeClosesTheCheckIn() {
        launch {
            putExtra(AlertActivity.EXTRA_DURATION_MS, 5 * 60_000L)
        }.use { scenario ->
            scenario.onActivity { activity ->
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                    .callActivityOnUserLeaving(activity)
                org.junit.Assert.assertTrue(activity.isFinishing)
            }
        }
    }
}
