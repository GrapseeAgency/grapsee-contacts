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
        ui.onNodeWithText("Name").performScrollTo().performTextInput(name)
        ui.onNodeWithText("Organization").performScrollTo().performTextInput("Example Studio")
        ui.onNodeWithText("Save").performClick()
        ui.waitUntil(10_000){ui.onAllNodesWithContentDescription("Add to favorites").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("Add to favorites").performClick()
        ui.waitUntil(10_000){ui.onAllNodesWithContentDescription("Favorited").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("People").performClick()
        ui.onNodeWithTag("filter-Favorites").performClick().assertIsSelected()
        ui.onNodeWithTag("contacts-list").performScrollToNode(hasText(name) and hasClickAction())
        ui.onNode(hasText(name) and hasClickAction()).performClick()
        ui.onNodeWithContentDescription("People").performClick()
        // Back returns to the same filtered directory, rather than reconstructing All.
        ui.onNodeWithTag("contacts-list").performScrollToNode(hasTestTag("filter-Favorites"))
        ui.onNodeWithTag("filter-Favorites").assertIsSelected()
        ui.onNodeWithContentDescription("Search contacts").performClick()
        ui.onNodeWithTag("contact-search").performTextInput(name)
        ui.onNodeWithText("★ Favorites").performClick().assertIsSelected()
        ui.onNodeWithTag("contact-search-results").performScrollToNode(hasText(name) and !hasSetTextAction())
        ui.onNode(hasText(name) and !hasSetTextAction()).performClick()
        ui.onNodeWithContentDescription("People").performClick()
        ui.onNodeWithTag("contact-search").assertTextContains(name).assertIsNotFocused()
        ui.onNodeWithText("★ Favorites").assertIsSelected()
        ui.onNodeWithTag("contact-search-results").performScrollToNode(hasText(name) and !hasSetTextAction())
        ui.onNode(hasText(name) and !hasSetTextAction()).performClick()
        ui.onNodeWithContentDescription("Edit").performClick()
        ui.onNodeWithText("Organization").performScrollTo().performTextReplacement("Example Desk")
        ui.onNodeWithText("Save").performClick()
        await("Delete contact")
        ui.onNodeWithText("Example Desk").assertExists()
        ui.onNodeWithText("Delete contact").performScrollTo().performClick()
        ui.onNodeWithText("Keep contact").performClick()
        ui.onNodeWithText("Delete contact").performScrollTo().performClick()
        ui.onNodeWithText("Delete", substring = false).performClick()
        await("MATCHING CONTACTS (0)")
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
            ui.onNodeWithText("Name").performScrollTo().performTextInput(name)
            ui.onNodeWithText("Organization").performScrollTo().performTextInput("Paper Lab")
            ui.onNodeWithText("Phone").performScrollTo().performTextInput(number)
            ui.onNodeWithText("Save").performClick()
            await(number)
            ui.onNodeWithContentDescription("People").performClick()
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
    @Test
    fun selectedShareFieldsUseFullPageAndResetOnClose() {
        val name="Synthetic Share "+System.nanoTime()
        ui.waitUntil(10_000){ui.onAllNodesWithContentDescription("Add person").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("Add person").performClick()
        ui.onNodeWithText("Name").performScrollTo().performTextInput(name)
        ui.onNodeWithText("Organization").performScrollTo().performTextInput("Fixture organization")
        ui.onNodeWithText("Save").performClick()
        await("Share Contact")
        ui.onNodeWithText("Share Contact",substring=false).performScrollTo().performClick()
        ui.onNodeWithTag("contact-share-page").assertExists()
        ui.onNodeWithText("Organization",substring=false).assertIsOff().performClick().assertIsOn()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Share Contact",substring=false).performScrollTo().performClick()
        ui.onNodeWithText("Organization",substring=false).assertIsOff()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Delete contact",substring=false).performScrollTo().performClick()
        ui.onNodeWithText("Delete",substring=false).performClick()
    }

    @Test
    fun emptyHomeMakesRealDeviceSourceChoiceReachableWithoutPermissionRequest() {
        // This test runs on a fresh, synthetic review emulator. Merely opening source settings must not request contact permission.
        ui.waitUntil(10_000){ui.onAllNodesWithTag("contacts-avatar").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("connect-device-invitation").performClick()
        ui.onNodeWithTag("contacts-page-sources").assertExists()
        ui.onNode(hasText("Private Grapsee contacts") and hasClickAction()).assertIsSelected()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("contacts-list").assertExists()
        ui.onNodeWithTag("contacts-avatar").performClick()
        ui.onNodeWithTag("contacts-account-build-version").performScrollTo().assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
    }

    @Test
    fun homeFilterFullPageAndHelpExposeActualSettings() {
        ui.waitUntil(10_000){ui.onAllNodesWithContentDescription("Sort and filter").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("Sort and filter").performClick()
        ui.onNodeWithTag("home-filters-page").assertExists()
        ui.onNodeWithTag("contacts-list").assertDoesNotExist()
        ui.onNodeWithText("Sort Z–A",substring=false).performClick()
        ui.onNodeWithText("Done",substring=false).performClick()
        ui.onNodeWithTag("contacts-list").assertExists()
        ui.onNodeWithContentDescription("Sort and filter").performClick()
        ui.onNode(hasText("Sort Z–A") and hasClickAction()).assertIsSelected()
        ui.onNodeWithText("Sort A–Z",substring=false).performClick()
        ui.onNodeWithText("Done",substring=false).performClick()
        ui.onNodeWithTag("contacts-avatar").performClick()
        ui.onNodeWithContentDescription("Help & About").performClick()
        ui.onNodeWithTag("contacts-page-help").assertExists()
        ui.onNodeWithTag("contacts-build-version").performScrollTo().assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("contacts-page-account").assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("contacts-list").assertExists()
    }

    @Test
    fun managementToolsOpenFullPagesAndKeepParentState() {
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Search contacts").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Search contacts").performClick()
        ui.onNodeWithTag("contact-search").performTextInput("Synthetic query")
        ui.onNodeWithContentDescription("Search filters").performClick()
        ui.onNodeWithTag("search-filters-page").assertExists()
        ui.onNodeWithText("Email").performClick()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithTag("search-filters-page").assertDoesNotExist()
        ui.onNodeWithTag("contact-search").assertTextContains("Synthetic query")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("nav-Favorites").performClick()
        ui.onNodeWithContentDescription("Add favorites").performClick()
        ui.onNodeWithTag("favorites-add-page").assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("Manage speed dial").performClick()
        ui.onNodeWithTag("favorites-pins-page").assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Groups",substring=false).performClick()
        ui.onNodeWithContentDescription("Create label").performClick()
        ui.onNodeWithTag("label-editor-page").assertExists()
        ui.onNodeWithText("Label name").performTextInput("Unsaved synthetic label")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Discard changes").performClick()
        ui.onNodeWithTag("label-editor-page").assertDoesNotExist()
        ui.onNodeWithText("Groups & Labels").assertExists()
    }

    @Test
    fun avatarAlwaysOpensAccountAndSettingsAndNativeChildPages() {
        val name="Synthetic Card "+System.nanoTime()
        ui.waitUntil(10_000){ui.onAllNodesWithTag("contacts-avatar").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("contacts-avatar").performClick()
        ui.onNodeWithTag("contacts-page-account").assertExists()
        ui.onNodeWithText("Appearance & Accessibility").performScrollTo().performClick()
        ui.onNodeWithTag("contacts-page-appearance").assertExists()
        ui.onNodeWithText("Dark",substring=false).performClick()
        ui.onNodeWithText("Light",substring=false).performClick()
        ui.onNodeWithText("Follow device",substring=false).performClick()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("contacts-page-account").assertExists()
        ui.onNodeWithText("Contact Sources & Access").performScrollTo().performClick()
        ui.onNodeWithTag("contacts-page-sources").assertExists()
        ui.onNodeWithText("Private Grapsee contacts").assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("Add person").performClick()
        ui.onNodeWithText("Name").performScrollTo().performTextInput(name)
        ui.onNodeWithText("Save").performClick()
        ui.waitUntil(10_000){ui.onAllNodesWithContentDescription("People").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("People").performClick()
        ui.onNodeWithTag("contacts-avatar").performClick()
        ui.onNodeWithText("Set up My Card",substring=false).performClick()
        ui.onNodeWithTag("contacts-page-card-picker").assertExists()
        ui.onNodeWithTag("my-card-search").performTextInput(name)
        ui.onNodeWithText(name,substring=false).performClick()
        ui.onNodeWithText("My Card",substring=false).assertExists()
        ui.onNodeWithContentDescription("People").performClick()
        ui.onNodeWithTag("contacts-page-account").assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("contacts-avatar").performClick()
        ui.onNodeWithTag("contacts-page-account").assertExists()
        ui.onNodeWithText("View My Card",substring=false).assertExists()
        ui.onNodeWithText("Choose another My Card").performClick()
        ui.onNodeWithTag("contacts-page-card-picker").assertExists()
        ui.onNodeWithText("Clear My Card",substring=false).performClick()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("Search contacts").performClick()
        ui.onNodeWithTag("contact-search").performTextInput(name)
        ui.onNodeWithTag("contact-search-results").performScrollToNode(hasText(name) and !hasSetTextAction())
        ui.onNode(hasText(name) and !hasSetTextAction()).performClick()
        ui.onNodeWithText("Delete contact").performScrollTo().performClick()
        ui.onNodeWithText("Delete",substring=false).performClick()
    }

    @Test
    fun managementOverflowOpensRealHubAndBackReturnsToPreviousSection() {
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("nav-Fix & Manage").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("nav-Fix & Manage").performClick()
        ui.onNodeWithTag("contacts-page-manage").assertExists()
        ui.onNodeWithText("Merge & Fix Duplicates").performClick()
        ui.onNodeWithTag("management-duplicates-page").assertExists()
        ui.onNodeWithContentDescription("More management options").performClick()
        ui.onNodeWithTag("contacts-page-manage").assertExists()
        ui.onNodeWithTag("management-duplicates-page").assertDoesNotExist()
        ui.onNodeWithText("Import, Export & Backup").performClick()
        ui.onNodeWithTag("management-import-page").assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("contacts-page-manage").assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("management-duplicates-page").assertExists()
    }

}
