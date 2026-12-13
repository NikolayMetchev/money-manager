package com.moneymanager.ui.screens.reconciliation

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.snapshots.SnapshotStateMap

/** Which of the comparison's lists are showing, and how far their trees are open. */
internal class ResultViewState(
    val tabState: MutableState<ResultTab>,
    val showUnlinkedState: MutableState<Boolean>,
    val hideUnknownAssetsState: MutableState<Boolean>,
    val expanded: SnapshotStateMap<String, Boolean>,
    val highlightedLeafState: MutableState<Long?>,
)
