package com.binoycherian.purespeed

import android.content.Intent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.rules.ActivityScenarioRule
import org.junit.Rule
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

    @get:Rule
    val composeRule = AndroidComposeTestRule(activityRule) { rule ->
        var launchedActivity: MainActivity? = null
        rule.scenario.onActivity { launchedActivity = it }
        checkNotNull(launchedActivity) { "MainActivity did not launch" }
    }

    @Test
    fun mainScreenShowsCoreSpeedometerControls() {
        composeRule.onNodeWithText("CURRENT SPEED").assertIsDisplayed()
        composeRule.onNodeWithText("START").assertIsDisplayed()
        composeRule.onNodeWithText("RESET TRIP").assertIsDisplayed()
        composeRule.onNodeWithText("TRIP DISTANCE").assertIsDisplayed()
    }

    @Test
    fun unitToggleSwitchesBetweenKilometersAndMiles() {
        composeRule.onAllNodesWithText("KM/H")[0].performClick()
        composeRule.onAllNodesWithText("MPH").assertCountEquals(2)

        composeRule.onAllNodesWithText("MPH")[0].performClick()
        composeRule.onAllNodesWithText("KM/H").assertCountEquals(2)
    }

    @Test
    fun resetKeepsTripStatisticsAtZeroWhenAlreadyIdle() {
        composeRule.onNodeWithText("RESET TRIP").performClick()
        composeRule.onNodeWithText("0 m").assertIsDisplayed()
        composeRule.onAllNodesWithText("0 KM/H").assertCountEquals(2)
    }

    @Test
    fun debugLogsCanBeOpenedAndClosed() {
        composeRule.onNodeWithText("LOGS").performClick()
        composeRule.onNodeWithText("DEBUG LOGS").assertIsDisplayed()

        composeRule.onNodeWithText("BACK").performClick()
        composeRule.onNodeWithText("CURRENT SPEED").assertIsDisplayed()
    }

    @Test
    fun clearingLogsRecordsTheClearAction() {
        composeRule.onNodeWithText("LOGS").performClick()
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
    fun aboutScreenShowsNoAdsPrivacyAndContactDetails() {
        composeRule.onNodeWithText("PURE").performClick()
        composeRule.onNodeWithText("No Ads. Ever.").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Privacy Policy").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("binoy.cherian.pro@gmail.com").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("☕ Support PureSpeed").performScrollTo().assertIsDisplayed()
    }

}