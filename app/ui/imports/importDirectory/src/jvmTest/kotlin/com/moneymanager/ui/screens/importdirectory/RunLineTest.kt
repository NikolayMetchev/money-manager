package com.moneymanager.ui.screens.importdirectory

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.imports.ReportView
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.ui.components.MoneyTheme
import kotlin.test.Test
import kotlin.test.assertEquals

class RunLineTest {
    @Test
    fun `a press that begins while a run goes on opens the report once it has ended`() =
        runComposeUiTest {
            var run by mutableStateOf<RunState>(RunState.Working("Reading 1 file", PageAction("Stop") {}))
            var opened = 0
            setContent { MoneyTheme { Column { RunLine(run) { opened++ } } } }
            onNodeWithText("What this will do").performTouchInput { down(center) }

            run =
                RunState.Shown(
                    ReportView(
                        title = "What this will do",
                        subtitle = "",
                        verdict = "One thing needs you.",
                        needs = true,
                        dismiss = PageAction("Not now") {},
                    ),
                )
            waitForIdle()
            onNodeWithText("What this will do").performTouchInput { up() }
            waitForIdle()

            assertEquals(1, opened)
        }
}
