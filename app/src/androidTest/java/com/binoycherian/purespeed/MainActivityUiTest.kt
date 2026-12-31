package com.binoycherian.purespeed

import android.Manifest
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.rules.ActivityScenarioRule
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityUiTest {
    // Launch with an explicit target-app context and component. This avoids Android 17
    // resolving the Activity under the instrumentation APK's .test package.
    private val targetIntent = Intent(
        InstrumentationRegistry.getInstrumentation().targetContext,
        MainActivity::class.java
    )
    private val activityRule = ActivityScenarioRule<MainActivity>(targetIntent)

    // The unit and trip are now saved, so each test starts from a clean state.
    @get:Rule(order = 0)
    val clearSavedTrip = object : ExternalResource() {
        override fun before() {
            InstrumentationRegistry.getInstrumentation().targetContext
                .getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().clear().commit()
            Terms.accept(InstrumentationRegistry.getInstrumentation().targetContext)
        }
    }

    @get:Rule(order = 1)
    val composeRule = AndroidComposeTestRule(activityRule) { rule ->
        var launchedActivity: MainActivity? = null
        rule.scenario.onActivity { launchedActivity = it }
        checkNotNull(launchedActivity) { "MainActivity did not launch" }
    }

    @Test
    fun mainScreenShowsCoreSpeedometerControls() {
        composeRule.onNodeWithContentDescription("Settings").assertIsDisplayed()
        composeRule.onNodeWithText("START").assertIsDisplayed()
        composeRule.onNodeWithText("Trips").assertIsDisplayed()
        composeRule.onNodeWithText("DISTANCE").assertDoesNotExist()
    }

    @Test
    fun unitToggleSwitchesBetweenKilometersAndMiles() {
        composeRule.onAllNodesWithText("KM/H")[0].performClick()
        composeRule.onAllNodesWithText("MPH").assertCountEquals(2)

        composeRule.onAllNodesWithText("MPH")[0].performClick()
        composeRule.onAllNodesWithText("KM/H").assertCountEquals(2)
    }

    @Test
    fun onlyStartIsOfferedBeforeATripExists() {
        composeRule.onNodeWithText("STOP").assertDoesNotExist()
        composeRule.onNodeWithText("Stop and save").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Open map").assertDoesNotExist()
    }

    private fun openDebugLogs() {
        composeRule.onNodeWithContentDescription("About").performClick()
        composeRule.onNodeWithText("Debug logs").performScrollTo().performClick()
    }

    @Test
    fun debugLogsCanBeOpenedAndClosed() {
        openDebugLogs()
        composeRule.onNodeWithText("DEBUG LOGS").assertIsDisplayed()

        composeRule.onNodeWithText("BACK").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithContentDescription("Settings").assertIsDisplayed()
    }

    @Test
    fun clearingLogsRecordsTheClearAction() {
        openDebugLogs()
        composeRule.onNodeWithText("CLEAR LOGS").performClick()
        composeRule.onNodeWithText("Log cleared by user", substring = true).assertIsDisplayed()
    }

    @Test
    fun initialLocationStatusIsVisible() {
        composeRule.onAllNodesWithText("LOCATION", substring = true).assertCountEquals(1)
    }

    @Test
    fun selectedSpeedUnitSurvivesActivityRecreation() {
        composeRule.onAllNodesWithText("KM/H")[0].performClick()
        composeRule.onAllNodesWithText("MPH").assertCountEquals(2)

        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText("MPH").assertCountEquals(2)
    }

    @Test
    fun trackingContinuesAfterActivityRecreation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        // Tracking needs Google Play services, which the "default" emulator images do not have.
        assumeTrue(runCatching {
            instrumentation.targetContext.packageManager.getPackageInfo("com.google.android.gms", 0)
        }.isSuccess)
        instrumentation.uiAutomation.grantRuntimePermission(packageName, Manifest.permission.ACCESS_COARSE_LOCATION)
        instrumentation.uiAutomation.grantRuntimePermission(packageName, Manifest.permission.ACCESS_FINE_LOCATION)
        composeRule.onNodeWithText("START").performClick()
        composeRule.onNodeWithText("STOP").assertIsDisplayed()

        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("STOP").assertIsDisplayed()
        composeRule.onNodeWithText("STOP").performClick()
    }

    @Test
    fun aboutScreenShowsNoAdsPrivacyAndContactDetails() {
        composeRule.onNodeWithContentDescription("About").performClick()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        composeRule.onNodeWithText("Version $version").assertExists()
        composeRule.onNodeWithText("No ads. Ever.").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Privacy policy").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("binoy.cherian.pro@gmail.com").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Support PureSpeed").assertDoesNotExist()
    }

    @Test
    fun mapAndPastTripsOpenAndClose() {
        composeRule.onNodeWithText("Trips").performClick()
        composeRule.onNodeWithText("No saved trips yet", substring = true).assertExists()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithContentDescription("Settings").assertIsDisplayed()
    }

    /** Reopens the app as if it had been closed during a trip that last moved [minutesAgo]. */
    private fun reopenWithOpenTrip(minutesAgo: Int): ActivityScenario<MainActivity> {
        // Close the first screen before writing: it saves the trip as it goes away.
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat("trip_distance", 1_000f)
            .putFloat("trip_max_speed", 10f)
            .putLong("trip_last_moved", System.currentTimeMillis() - minutesAgo * 60_000L)
            .commit()
        return ActivityScenario.launch(targetIntent)
    }

    private fun waitForText(text: String) {
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun closeSummaryAndDeleteTrips() {
        composeRule.onNodeWithText("DONE").performScrollTo().performClick()
        composeRule.onNodeWithText("START").assertIsDisplayed()
        composeRule.onNodeWithText("Trips").performClick()
        composeRule.onNodeWithContentDescription("More options").performClick()
        composeRule.onNodeWithText("Delete all trips").performClick()
        composeRule.onNodeWithText("DELETE ALL").performClick()
        waitForText("No saved trips yet. A trip is saved when you press Stop.")
    }

    @Test
    fun openTripCanBeContinuedOrStoppedAndSaved() {
        reopenWithOpenTrip(minutesAgo = 5).use {
            composeRule.onNodeWithText("CONTINUE").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Open map").assertExists()

            composeRule.onNodeWithText("Stop and save").performScrollTo().performClick()

            waitForText("TRIP SAVED")
            composeRule.onNodeWithText("Continue this trip").assertExists()
            closeSummaryAndDeleteTrips()
        }
    }

    @Test
    fun tripLeftIdleForThirtyMinutesIsSavedAutomatically() {
        reopenWithOpenTrip(minutesAgo = 31).use {
            waitForText("TRIP SAVED")
            composeRule.onNodeWithText("No movement was recorded", substring = true).assertExists()
            closeSummaryAndDeleteTrips()
        }
    }

    @Test
    fun screenOffRecordingIsOffByDefaultAndAsksFirst() {
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNodeWithText("Keep recording with screen off").assertIsOff().performClick()
        composeRule.onNodeWithText("Record with screen off?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("Keep recording with screen off").assertIsOff()
    }
}
