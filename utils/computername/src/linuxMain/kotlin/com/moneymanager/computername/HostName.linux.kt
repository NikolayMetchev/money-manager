package com.moneymanager.computername

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.posix.gethostname

private const val LONGEST_NAME = 256

@OptIn(ExperimentalForeignApi::class)
internal actual fun hostName(): String? =
    memScoped {
        val name = allocArray<ByteVar>(LONGEST_NAME)
        if (gethostname(name, LONGEST_NAME.toULong()) == 0) name.toKString() else null
    }
