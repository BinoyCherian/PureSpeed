package com.binoycherian.purespeed

import android.location.LocationManager
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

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
    fun gpsProviderCallbacksUpdateGpsStatus() {
        composeRule.activityRule.scenario.onActivity {
            it.onProviderDisabled(LocationManager.GPS_PROVIDER)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("GPS DISABLED · ENABLE LOCATION", substring = true).assertIsDisplayed()

        composeRule.activityRule.scenario.onActivity {
            it.onProviderEnabled(LocationManager.GPS_PROVIDER)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("GPS SEARCHING", substring = true).assertIsDisplayed()
    }

    @Test
    fun selectedSpeedUnitSurvivesActivityRecreation() {
        composeRule.onAllNodesWithText("KM/H")[0].performClick()
        composeRule.onAllNodesWithText("MPH").assertCountEquals(2)

        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText("MPH").assertCountEquals(2)
    }
}
