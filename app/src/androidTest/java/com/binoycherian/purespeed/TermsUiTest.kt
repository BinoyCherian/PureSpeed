package com.binoycherian.purespeed

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TermsUiTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun forgetAcceptance() = Terms.forget(context)

    private fun launch() = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))

    @Test
    fun theAppOpensOnlyAfterAcceptingAndAsksOnce() {
        launch().use {
            compose.onNodeWithText("START").assertDoesNotExist()
            compose.onNodeWithText("I accept").performScrollTo().performClick()
            compose.onNodeWithText("START").assertIsDisplayed()
        }
        launch().use {
            compose.onNodeWithText("I accept").assertDoesNotExist()
            compose.onNodeWithText("START").assertIsDisplayed()
        }
    }

    @Test
    fun theTermsCanBeReadBeforeAccepting() {
        launch().use {
            compose.onNodeWithText("Terms of Use").performScrollTo().performClick()
            compose.onNodeWithText("Liability").performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithText("I accept").performScrollTo().assertIsDisplayed()
        }
    }
}
