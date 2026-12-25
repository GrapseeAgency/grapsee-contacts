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
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Add person").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Add person").performClick()
        ui.onNodeWithText("Name").performTextInput(name)
        ui.onNodeWithText("Organization").performTextInput("Example Studio")
        ui.onNodeWithText("Save").performClick()
        await("Add to favorites")
        ui.onNodeWithText("Add to favorites").performClick()
        await("Favorited")
        ui.onNodeWithText("People").performClick()
        ui.onNodeWithTag("filter-Favorites").performClick()
        ui.onNodeWithContentDescription("Search contacts").performTextInput(name)
        ui.onNodeWithTag("contacts-list").performScrollToNode(hasText(name) and !hasSetTextAction())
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

    @Test
    fun visibleDuplicateRowsExposeOnlyDistinctMaskedPhoneEndings() {
        val name = "তারা " + System.nanoTime()
        val firstNumber = "12025550142"
        val secondNumber = "12025550143"
        val firstCue = "$name, Paper Lab, Phone ends in 0 1 4 2"
        val secondCue = "$name, Paper Lab, Phone ends in 0 1 4 3"

        fun add(number: String) {
            ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Add person").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithContentDescription("Add person").performClick()
            ui.onNodeWithText("Name").performTextInput(name)
            ui.onNodeWithText("Organization").performTextInput("Paper Lab")
            ui.onNodeWithText("Phone").performTextInput(number)
            ui.onNodeWithText("Save").performClick()
            await(number)
            ui.onNodeWithText("People").performClick()
            ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Search contacts").fetchSemanticsNodes().isNotEmpty() }
        }

        fun removeSelected() {
            ui.onNodeWithText("Delete contact").performScrollTo().performClick()
            ui.onNodeWithText("Delete", substring = false).performClick()
            ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Search contacts").fetchSemanticsNodes().isNotEmpty() }
        }

        add(firstNumber)
        ui.onNodeWithContentDescription(firstCue).assertDoesNotExist()
        add(secondNumber)
        ui.onNodeWithTag("contacts-list").performScrollToNode(hasContentDescription(firstCue))
        ui.onNode(hasText(name) and hasContentDescription(firstCue) and hasClickAction()).assertExists()
        ui.onNodeWithText(firstNumber).assertDoesNotExist()
        ui.onNodeWithText(secondNumber).assertDoesNotExist()
        ui.onNode(hasText(name) and hasContentDescription(secondCue) and hasClickAction()).performClick()
        await(secondNumber)
        ui.onNodeWithText(firstNumber).assertDoesNotExist()
        removeSelected()
        ui.onNodeWithContentDescription(firstCue).assertDoesNotExist()
        ui.onNodeWithContentDescription(secondCue).assertDoesNotExist()
        ui.onNode(hasText(name) and hasClickAction()).performClick()
        await(firstNumber)
        removeSelected()
    }
}
