package com.moneymanager.database

private const val BACKSLASH = '\\'

/** Joins a stored folder location and the slash-separated path of a file in it. */
fun sourcePath(
    root: String,
    relative: String,
): String =
    if (isWindowsPath(root)) {
        "${root.trimEnd('/', BACKSLASH)}$BACKSLASH${relative.replace('/', BACKSLASH)}"
    } else {
        "${root.trimEnd('/')}/$relative"
    }

/** The leaf name used to read or export a file whose stored location may be absolute. */
fun sourceFileName(location: String): String {
    val leaf = location.substringAfterLast('/')
    return if (isWindowsPath(location)) leaf.substringAfterLast(BACKSLASH) else leaf
}

/** Only a Windows path separates with a backslash: elsewhere it can be part of a name. */
private fun isWindowsPath(path: String): Boolean = path.startsWith("""\\""") || (path.getOrNull(1) == ':' && BACKSLASH in path)
