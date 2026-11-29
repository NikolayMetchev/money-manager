package com.moneymanager.bazel.kmp.resolver

import org.junit.runner.RunWith
import org.junit.runners.Suite
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(Suite::class)
@Suite.SuiteClasses(ResolveTest::class, MetadataTest::class, FetcherTest::class, NpmTest::class, JsonTest::class)
class AllTests

internal const val REPO = "http://repo"

/** Serves [files] by path, as a Maven repository does, from memory. */
internal fun transport(files: Map<String, ByteArray>): Transport = { url ->
    files[url.removePrefix(REPO)]?.let { Response(200, it) } ?: Response(404, ByteArray(0))
}

internal fun repository(files: Map<String, ByteArray>): Fetcher = Fetcher(listOf(Repository(REPO)), transport(files), retryDelayMillis = 0)

internal fun pom(
    group: String,
    artifact: String,
    version: String,
    body: String,
): Pair<String, ByteArray> =
    "/$group/$artifact/$version/$artifact-$version.pom" to
        "<project><groupId>$group</groupId><artifactId>$artifact</artifactId><version>$version</version>$body</project>".encodeToByteArray()

internal fun managed(entries: String): String = "<dependencyManagement><dependencies>$entries</dependencies></dependencyManagement>"

internal fun zip(entries: Map<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, body) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(body)
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}

internal fun variant(
    name: String,
    vararg attributes: Pair<String, Any?>,
): Variant = Variant(name, mapOf(*attributes))
