@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.apistrategy

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import com.moneymanager.domain.model.ApiSession
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.tasks.Progress
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.Test
import kotlin.time.Instant

class ApiReimportProgressTest {
    @Test
    fun sessionShowsDeterminateProgressAfterPreparation() {
        runMoneyManagerComposeUiTest {
            val progress = mutableStateOf<Progress?>(null)
            val session = ApiSession(ApiSessionId(1), DeviceId(1), Instant.fromEpochMilliseconds(0), null, null)
            setContent {
                MaterialTheme {
                    SessionRow(
                        session = session,
                        dateRange = null,
                        isImporting = true,
                        isAlreadyImported = false,
                        hasEverBeenImported = false,
                        importResult = null,
                        importError = null,
                        importProgress = progress.value,
                        onImport = {},
                        onReimport = {},
                        onOpenTraffic = {},
                        onCopyError = {},
                    )
                }
            }
            onNodeWithText("Preparing import…").assertIsDisplayed()
            runOnIdle { progress.value = Progress.counted("Resolving accounts", done = 1, total = 2) }
            onNodeWithText("Resolving accounts (50%)").assertIsDisplayed()
        }
    }

    @Test
    fun `a counted run shows its phase and how far it is`() =
        runMoneyManagerComposeUiTest {
            setContent { MaterialTheme { ApiReimportProgress(Progress.counted("Re-importing sessions", done = 2, total = 5)) } }

            onNodeWithText("Re-importing sessions…").assertIsDisplayed()
            onNodeWithText("2 of 5").assertIsDisplayed()
        }

    @Test
    fun `a run that has not counted its work shows only its phase`() =
        runMoneyManagerComposeUiTest {
            setContent { MaterialTheme { ApiReimportProgress(Progress("Starting re-import")) } }

            onNodeWithText("Starting re-import…").assertIsDisplayed()
            onNodeWithText(" of ", substring = true).assertDoesNotExist()
        }
}
