package com.moneymanager.computername

/** What this computer is called on its network, for telling a person's devices apart. */
fun computersName(): String =
    runCatching { hostName() }
        .getOrNull()
        ?.trim()
        .orEmpty()
        .ifEmpty { "This computer" }

internal expect fun hostName(): String?
