package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.core.Appearance
import com.moneymanager.presenter.core.TextSize
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.foundation.PaneScope

private val Appearance.label: String
    get() =
        when (this) {
            Appearance.SYSTEM -> "As the system"
            Appearance.LIGHT -> "Light"
            Appearance.DARK -> "Dark"
        }

private val TextSize.label: String
    get() =
        when (this) {
            TextSize.NORMAL -> "Normal"
            TextSize.LARGE -> "Large"
            TextSize.LARGER -> "Larger"
            TextSize.LARGEST -> "Largest"
        }

@Composable
internal fun PaneScope.AppInfoPane(pages: SetupPages) {
    // What the device remembers isn't in the database, so a change to it is read here.
    var app by remember { mutableStateOf(pages.app()) }
    var naming by remember { mutableStateOf(false) }
    PageColumn {
        PageHeading("The app", back = back)
        LinkRow(
            "This device is called ${app.deviceName.ifEmpty { app.computersName }}",
            onClick = { naming = true },
            says = "Change",
        )
        PickerButton(
            "Looks: ${app.appearance.label}",
            {
                PickerRows(
                    Appearance.entries.map { look ->
                        PickerRow(look.label, marked = look == app.appearance) {
                            pages.look(look)
                            app = pages.app()
                        }
                    },
                )
            },
        )
        PickerButton(
            "Text size: ${app.textSize.label}",
            {
                PickerRows(
                    TextSize.entries.map { size ->
                        PickerRow(size.label, marked = size == app.textSize) {
                            pages.textSize(size)
                            app = pages.app()
                        }
                    },
                )
            },
        )
    }
    if (naming) {
        TextDialog("What is this device called?", "Name", "Save", { naming = false }, app.deviceName.ifEmpty { app.computersName }) {
            pages.nameDevice(it)
            app = pages.app()
        }
    }
}
