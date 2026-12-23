package com.moneymanager.screens.frame

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.ledger.LedgerPages

/** The app frame opens the pages available in this slice, at [opensWith]. [onOpen] hears of each place gone to. */
@Composable
fun AppFrame(
    ledger: LedgerPages? = null,
    opensWith: Place = Place.FIRST,
    onOpen: (Place) -> Unit = {},
) {
    var open by rememberSaveable { mutableStateOf(opensWith) }
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                Column {
                    Place.entries.forEach { place ->
                        TextButton(
                            onClick = {
                                open = place
                                onOpen(place)
                            },
                            enabled = place != open,
                        ) { Text(place.title) }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (open == Place.ACCOUNTS && ledger != null) {
                        LedgerView(ledger)
                    } else {
                        Text(open.question, style = MaterialTheme.typography.headlineSmall)
                        Text("Not built yet")
                    }
                }
            }
        }
    }
}
