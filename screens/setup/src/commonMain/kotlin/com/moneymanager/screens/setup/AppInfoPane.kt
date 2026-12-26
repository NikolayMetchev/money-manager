package com.moneymanager.screens.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.pages.frame.Appearance
import com.moneymanager.pages.frame.TextSize
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows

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
