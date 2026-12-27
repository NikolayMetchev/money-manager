package com.moneymanager.tools.strategycatalog

import java.io.File

/**
 * Generates the catalogue for the GitHub Pages site: the built-in strategies, the asset list (ISO 4217 currencies and crypto
 * coins) and Strata's locations, as `<webpageDir>/strategy-library/` with an index.json. Nothing is checked in; CI runs this
 * before uploading the `webpage/` directory to Pages.
 */
fun main(args: Array<String>) {
    val usage = "usage: generate <webpageDir>"
    require(args.size == 2 && args[0] == "generate") { usage }
    generateCatalogue(workspaceFile(args[1]))
}

// `bazel run` starts a tool in its runfiles tree, so a relative path names a file in the workspace.
private fun workspaceFile(path: String): File =
    File(path).takeIf { it.isAbsolute } ?: File(System.getenv("BUILD_WORKSPACE_DIRECTORY") ?: ".", path)
