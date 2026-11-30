package com.example.goodintentions.ui.main

import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.Visibility
import androidx.test.espresso.matcher.ViewMatchers.hasFocus
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.ConfigRepository
import com.example.goodintentions.config.IntentionItem
import com.example.goodintentions.utils.PermissionManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.hamcrest.Matcher
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the Focus workflow through its visible controls and verifies saved state.
 * Emulator-only: snapshots and restores the queue and settings even when an assertion fails.
 * No permissions are granted and no completion history is written by these tests.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    private lateinit var repository: ConfigRepository
    private var savedState: SavedState? = null

    private data class SavedState(
        val intentions: List<IntentionItem>,
        val onboardingComplete: Boolean,
        val paused: Boolean
    )

    @Before
    fun prepareQueue() {
        assumeTrue("Focus workflow tests run on an emulator", PermissionManager.isEmulator)
        repository = ApplicationProvider.getApplicationContext<GoodIntentionsApplication>().configRepository
        runBlocking {
            savedState = SavedState(
                repository.intentionListFlow.first(),
                repository.isOnboardingComplete(),
                repository.areCheckInsPaused()
            )
            repository.setCheckInsPaused(true)
            repository.setOnboardingComplete(true)
            repository.updateIntentionList(emptyList())
        }
    }

    @After
    fun restoreQueue() {
        val saved = savedState ?: return
        runBlocking {
            repository.updateIntentionList(saved.intentions)
            repository.setOnboardingComplete(saved.onboardingComplete)
            repository.setCheckInsPaused(saved.paused)
        }
    }

    @Test
    fun emptyStateStartsComposerAndSavesFirstIntention() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitUi { onView(withId(R.id.tvEmpty)).check(matches(withEffectiveVisibility(Visibility.VISIBLE))) }
            onView(withId(R.id.btnEmptyAdd)).perform(scrollIntoView(), click())
            onView(withId(R.id.etNewIntention)).check(matches(hasFocus()))
                .perform(replaceText("Water the plants"), closeSoftKeyboard())
            onView(withId(R.id.btnAddIntention)).perform(click())

            awaitSavedOrder("Water the plants")
            awaitUi { onView(withId(R.id.tvSpotlightText)).check(matches(withText("Water the plants"))) }
            onView(withId(R.id.etNewIntention)).check(matches(withText("")))
            onView(withId(R.id.tvEmpty)).check(matches(withEffectiveVisibility(Visibility.GONE)))

            // The intention survives activity recreation, not just an optimistic UI update.
            scenario.recreate()
            awaitUi { onView(withId(R.id.tvSpotlightText)).check(matches(withText("Water the plants"))) }
        }
    }

    @Test
    fun promotingQueuedIntentionChangesFocusAndSavedOrder() {
        seedQueue("Read a chapter", "Call a friend")
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitUi { onView(withId(R.id.tvSpotlightText)).check(matches(withText("Read a chapter"))) }
            // The queue is a recycling list: its rows exist only once scrolled into view
            onView(withId(R.id.recyclerViewIntentions)).perform(scrollListTo(1))
            onView(withId(R.id.btnPromote)).perform(scrollIntoView(), click())

            awaitSavedOrder("Call a friend", "Read a chapter")
            awaitUi { onView(withId(R.id.tvSpotlightText)).check(matches(withText("Call a friend"))) }
            onView(withId(R.id.tvIntentionName)).check(matches(withText("Read a chapter")))
        }
    }

    @Test
    fun removingAnIntentionCanBeUndone() {
        seedQueue("Reply to Sam", "Fold laundry")
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitUi { onView(withId(R.id.tvSpotlightText)).check(matches(withText("Reply to Sam"))) }
            onView(withId(R.id.btnSpotlightRemove)).perform(scrollIntoView(), click())

            awaitSavedOrder("Fold laundry")
            onView(withId(com.google.android.material.R.id.snackbar_action)).perform(click())

            awaitSavedOrder("Reply to Sam", "Fold laundry")
            awaitUi { onView(withId(R.id.tvSpotlightText)).check(matches(withText("Reply to Sam"))) }
        }
    }

    private fun seedQueue(vararg names: String) = runBlocking {
        repository.updateIntentionList(names.map { IntentionItem(text = it) })
    }

    private fun awaitSavedOrder(vararg names: String) = runBlocking {
        withTimeout(5_000) {
            repository.intentionListFlow.first { queue -> queue.map { it.text } == names.toList() }
        }
    }

    /** DataStore and Room flows are asynchronous and are not Espresso idling resources. */
    private fun awaitUi(assertion: () -> Unit) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (true) {
            try {
                assertion()
                return
            } catch (failure: AssertionError) {
                if (SystemClock.uptimeMillis() >= deadline) throw failure
                SystemClock.sleep(50)
            }
        }
    }

    /** Scrolls the Focus list (header at 0, then the Up next rows) to [position]. */
    private fun scrollListTo(position: Int) = object : ViewAction {
        override fun getConstraints(): Matcher<View> = withEffectiveVisibility(Visibility.VISIBLE)
        override fun getDescription() = "scroll the Focus list to position $position"
        override fun perform(uiController: UiController, view: View) {
            (view as androidx.recyclerview.widget.RecyclerView).scrollToPosition(position)
            uiController.loopMainThreadUntilIdle()
        }
    }

    /** Brings a control fully on screen inside the Focus list. */
    private fun scrollIntoView() = object : ViewAction {
        override fun getConstraints(): Matcher<View> = withEffectiveVisibility(Visibility.VISIBLE)
        override fun getDescription() = "scroll the control into view"
        override fun perform(uiController: UiController, view: View) {
            view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
            uiController.loopMainThreadUntilIdle()
        }
    }
}
