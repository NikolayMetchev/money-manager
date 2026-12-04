package com.moneymanager.tools.repo

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

private const val BYTEDECO_MAVEN = "https://repo.maven.apache.org/maven2/org/bytedeco"
private const val TESSERACT = "tesseract"
private const val LEPTONICA = "leptonica"
private val presetVersion = Regex("""\d+\.\d+\.\d+-\d+\.\d+\.\d+""")
private val pin = Regex("""(?m)^ {4}"([a-z0-9_-]+)": "[0-9a-f]{64}",$""")

/** Follows the native library pair published by Bytedeco, then re-pins the shipped archives and data. */
fun repinOcr(
    moduleFile: File,
    buildFile: File,
    download: (String) -> ByteArray = ::httpGet,
) {
    val module = moduleFile.readText()
    val build = buildFile.readText()
    val tesseract = constant(module, "TESSERACT")
    check(presetVersion.matches(tesseract)) { "Invalid Tesseract preset version: $tesseract" }
    val leptonica = leptonicaVersion(tesseract, download("${artifactStem(TESSERACT, tesseract)}.pom"))
    val runtimeNames = mutableMapOf<Pair<String, String>, String>()
    var updatedModule = module.replace(Regex("""(?m)^LEPTONICA = "[^"]+"$"""), """LEPTONICA = "$leptonica"""")
    for ([library, version] in listOf(TESSERACT to tesseract, LEPTONICA to leptonica)) {
        updatedModule = repinArchives(updatedModule, library, version, runtimeNames, download)
    }
    val tessdata = constant(updatedModule, "TESSDATA")
    val downloads =
        mapOf(
            "ocr_english" to "https://raw.githubusercontent.com/tesseract-ocr/tessdata/$tessdata/eng.traineddata",
            "ocr_tesseract_license" to
                "https://raw.githubusercontent.com/tesseract-ocr/tesseract/${tesseract.substringBefore('-')}/LICENSE",
            "ocr_leptonica_license" to
                "https://raw.githubusercontent.com/DanBloomberg/leptonica/${leptonica.substringBefore('-')}/leptonica-license.txt",
        )
    for ([name, url] in downloads) {
        val entry = Regex("""(name = "$name",\n {4}sha256 = ")[0-9a-f]{64}(")""")
        check(entry.findAll(updatedModule).count() == 1) { "Expected one checksum for $name" }
        val checksum = sha256Hex(download(url))
        updatedModule = entry.replace(updatedModule) { match -> match.groupValues[1] + checksum + match.groupValues[2] }
    }
    val updatedBuild = updateLibraryNames(build, runtimeNames)
    val moduleChanged = writeIfChanged(moduleFile, module, updatedModule)
    val buildChanged = writeIfChanged(buildFile, build, updatedBuild)
    if (moduleChanged || buildChanged) println("Re-pinned OCR presets $tesseract and $leptonica, and English data $tessdata")
}

private fun artifactStem(
    library: String,
    version: String,
): String = "$BYTEDECO_MAVEN/$library/$version/$library-$version"

private fun leptonicaVersion(
    tesseract: String,
    pom: ByteArray,
): String {
    val document =
        DocumentBuilderFactory
            .newInstance()
            .apply { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            .newDocumentBuilder()
            .parse(ByteArrayInputStream(pom))
    val dependencies = document.documentElement.children("dependencies").single()
    val leptonica =
        dependencies.children("dependency").single {
            it.childText("groupId") == "org.bytedeco" && it.childText("artifactId") == LEPTONICA
        }
    val version =
        checkNotNull(leptonica.childText("version"))
            .replace($$"${project.parent.version}", tesseract.substringAfter('-'))
    check(presetVersion.matches(version)) { "Unrecognized Leptonica version in the Tesseract POM: $version" }
    return version
}

private fun Element.children(tag: String): List<Element> =
    (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.tagName == tag }

private fun Element.childText(tag: String): String? = children(tag).singleOrNull()?.textContent?.trim()

private fun repinArchives(
    module: String,
    library: String,
    version: String,
    runtimeNames: MutableMap<Pair<String, String>, String>,
    download: (String) -> ByteArray,
): String {
    val archives = Regex("""(OCR_${library.uppercase()}_CHECKSUMS = \{\n)([^}]+)(})""")
    check(archives.findAll(module).count() == 1) { "Expected one checksum table for $library" }
    return archives.replace(module) { table ->
        val [prefix, contents, suffix] = table.destructured
        check(pin.findAll(contents).count() == contents.lineSequence().count { it.isNotBlank() }) {
            "Unrecognized pin in the $library checksum table"
        }
        val updated =
            pin.replace(contents) { match ->
                val platform = match.groupValues[1]
                val bytes = download("${artifactStem(library, version)}-$platform.jar")
                val family = platform.substringBefore('-')
                if (family != "android") {
                    val key = family to library
                    val name = runtimeLibraryName(bytes, library, platform, family)
                    val previous = runtimeNames.put(key, name)
                    check(previous == null || previous == name) { "Different $library library names across $family architectures" }
                }
                """    "$platform": "${sha256Hex(bytes)}","""
            }
        prefix + updated + suffix
    }
}

private fun runtimeLibraryPattern(
    library: String,
    family: String,
): Regex =
    when (family) {
        "linux" -> Regex("""lib$library\.so\.\d+(?:\.\d+)*""")
        "macosx" -> Regex("""lib$library\.\d+(?:\.\d+)*\.dylib""")
        "windows" -> Regex("""lib$library-?\d+(?:\.\d+)*\.dll""")
        else -> error("Unsupported OCR platform family $family")
    }

private fun runtimeLibraryName(
    bytes: ByteArray,
    library: String,
    platform: String,
    family: String,
): String {
    val pattern = runtimeLibraryPattern(library, family)
    val directory = "org/bytedeco/$library/$platform/"
    return ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        generateSequence { zip.nextEntry }
            .map { it.name }
            .filter { it.startsWith(directory) }
            .map { it.removePrefix(directory) }
            .single { pattern.matches(it) }
    }
}

private fun updateLibraryNames(
    build: String,
    runtimeNames: Map<Pair<String, String>, String>,
): String =
    runtimeNames.entries.fold(build) { text, [key, filename] ->
        val [family, library] = key
        val group = if (family == "macosx") "MAC" else family.uppercase()
        val table = Regex("""(${group}_LIBRARIES = \[\n)([^]]+)(])""")
        val entry = Regex("""\("$library", "${runtimeLibraryPattern(library, family).pattern}"\)""")
        check(table.findAll(text).count() == 1) { "Expected one $group OCR library table" }
        table.replace(text) { match ->
            val [prefix, contents, suffix] = match.destructured
            check(entry.findAll(contents).count() == 1) { "Expected one $library entry in the $group OCR library table" }
            prefix + entry.replace(contents) { """("$library", "$filename")""" } + suffix
        }
    }
