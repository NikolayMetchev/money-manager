package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.parts.PageAction
import kotlin.test.Test
import kotlin.test.assertEquals

class LockTest {
    @Test
    fun `what writes is greyed while the database is locked and nothing else is`() =
        runComposeUiTest {
            var lock by mutableStateOf<String?>("A newer copy is in the cloud")
            var chosen = 0
            setContent {
                MoneyTheme {
                    CompositionLocalProvider(LocalWriteLock provides lock) {
                        Column {
                            TextAction(PageAction("Rename", writes = true) { chosen++ })
                            PrimaryButton(PageAction("Save", writes = true) { chosen++ })
                            TextAction(PageAction("Show more") { chosen++ })
                            TickBox("Saturday", ticked = false, onChange = { chosen++ }, writes = true)
                            Choices(listOf("Yes"), null, { chosen++ }, { it }, writes = true)
                            PickerButton("Choose", { PickerRows(emptyList()) }, writes = true)
                            Picker("Currency", "", { PickerRows(emptyList()) }, writes = true)
                            LinkRow("Remove", onClick = { chosen++ }, writes = true)
                        }
                    }
                }
            }
            val writing = listOf("Rename", "Save", "Saturday", "Yes", "Choose", "Remove")

            writing.forEach { onNodeWithText(it).assertIsNotEnabled() }
            onNodeWithContentDescription("Currency").assertIsNotEnabled()
            onNodeWithText("Rename").performClick()
            onNodeWithText("Show more").assertIsEnabled().performClick()
            assertEquals(1, chosen)

            lock = null
            waitForIdle()
            writing.forEach { onNodeWithText(it).assertIsEnabled() }
            onNodeWithContentDescription("Currency").assertIsEnabled()
        }

    @Test
    fun `a locked form is saved by neither its button nor enter`() =
        runComposeUiTest {
            var saved = 0
            setContent {
                MoneyTheme {
                    CompositionLocalProvider(LocalWriteLock provides "Locked") {
                        Form(PageAction("Save", writes = true) { saved++ }, onCancel = {}) {
                            TextInput("", {}, "Name")
                        }
                    }
                }
            }

            onNodeWithText("Save").assertIsNotEnabled()
            onNodeWithContentDescription("Name").performClick().performKeyInput { pressKey(Key.Enter) }
            assertEquals(0, saved)
        }
}
