package com.grapsee.contacts

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

/**
 * Launch only on a clean review emulator. Does not access system contacts or activate any
 * dial/email link. Creates and removes its own invented row.
 */
class PeopleJourneyTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun await(text: String) =
        ui.waitUntil(10_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun createFavoriteFindEditThenDelete() {
        val name = "Fixture Rowan " + System.nanoTime()
        await("Add person")
        ui.onNodeWithText("Add person").performClick()
        ui.onNodeWithText("Name").performTextInput(name)
        ui.onNodeWithText("Organization").performTextInput("Example Studio")
        ui.onNodeWithText("Save").performClick()
        await("Add to favorites")
        ui.onNodeWithText("Add to favorites").performClick()
        await("Favorited")
        ui.onNodeWithText("People").performClick()
        ui.onNodeWithText("Favorites").performClick()
        ui.onNodeWithText("Search contacts").performTextInput(name)
        ui.onNode(hasText(name) and !hasSetTextAction()).performClick()
        ui.onNodeWithText("Edit").performClick()
        ui.onNodeWithText("Organization").performTextReplacement("Example Desk")
        ui.onNodeWithText("Save").performClick()
        await("Delete contact")
        ui.onNodeWithText("Example Desk").assertExists()
        ui.onNodeWithText("Delete contact").performScrollTo().performClick()
        ui.onNodeWithText("Keep contact").performClick()
        ui.onNodeWithText("Delete contact").performScrollTo().performClick()
        ui.onNodeWithText("Delete", substring = false).performClick()
        await("No matches")
    }
}
