package com.eyalm.adns.ui.screens.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

class LanguageScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun languageScreenOffersTranslationContributions() {
        composeRule.setContent {
            MaterialTheme {
                LanguageScreen(onBack = {})
            }
        }

        // The list is long, so scroll to the entry before checking it.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Help translate ADNS"))
        composeRule
            .onNodeWithText("Help translate ADNS")
            .assertIsDisplayed()
    }
}
