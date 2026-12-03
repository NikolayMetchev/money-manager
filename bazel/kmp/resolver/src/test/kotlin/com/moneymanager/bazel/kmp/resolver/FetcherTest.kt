package com.moneymanager.bazel.kmp.resolver

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FetcherTest {
    @Test
    fun importedBomManagesVersions() {
        val files =
            mapOf(
                pom(
                    "g",
                    "parent",
                    "1",
                    managed(
                        "<dependency><groupId>g</groupId><artifactId>api</artifactId><version>0.1</version></dependency>" +
                            "<dependency><groupId>g</groupId><artifactId>core</artifactId><version>0.1</version></dependency>",
                    ),
                ),
                pom(
                    "g",
                    "bom",
                    "2",
                    managed(
                        "<dependency><groupId>g</groupId><artifactId>api</artifactId><version>2.0</version></dependency>" +
                            "<dependency><groupId>g</groupId><artifactId>own</artifactId><version>2.0</version></dependency>",
                    ),
                ),
                pom(
                    "g",
                    "lib",
                    "3",
                    "<parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>" +
                        managed(
                            "<dependency><groupId>g</groupId><artifactId>bom</artifactId><version>2</version>" +
                                "<type>pom</type><scope>import</scope></dependency>" +
                                "<dependency><groupId>g</groupId><artifactId>own</artifactId><version>3.0</version></dependency>",
                        ),
                ),
            )

        val e = repository(files).effectivePom(Coordinate("g", "lib", "3"))

        // The BOM over the parent; only the parent manages core; the POM's own entry over the BOM, whatever their order.
        assertEquals(mapOf("g:api" to "2.0", "g:core" to "0.1", "g:own" to "3.0"), e.managed.toMap())
    }

    @Test
    fun pomPropertiesExpandThroughTheParent() {
        val files =
            mapOf(
                pom("g", "parent", "1", "<properties><dep.version>4.2</dep.version></properties>"),
                pom(
                    "g",
                    "lib",
                    "1",
                    "<parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>" +
                        "<dependencies><dependency><groupId>g</groupId><artifactId>dep</artifactId>" +
                        $$"<version>${dep.version}</version></dependency></dependencies>",
                ),
            )

        val e = repository(files).effectivePom(Coordinate("g", "lib", "1"))

        assertEquals(
            "4.2",
            e.expand(
                e.pom.dependencies
                    .single()
                    .version,
            ),
        )
        assertEquals("1", e.expand($$"${project.version}"))
    }

    @Test
    fun cinteropEnclosingPackagesAreDropped() {
        val klib =
            zip(
                mapOf(
                    "default/linkdata/package_dev/0_dev.knm" to ByteArray(13),
                    "default/linkdata/package_dev.whyoleg/0_whyoleg.knm" to ByteArray(21),
                    "default/linkdata/package_dev.whyoleg.ssl.cinterop/0.knm" to ByteArray(4096),
                    "default/linkdata/package_lone/0_lone.knm" to ByteArray(13),
                ),
            )
        val f = repository(mapOf("/a.klib" to klib))

        // An empty package that encloses nothing else is still the klib's own (a package with only typealiases).
        assertEquals(listOf("dev.whyoleg.ssl.cinterop", "lone"), f.packagesOf(LibraryFile("a.klib", "$REPO/a.klib", "")))
    }

    @Test
    fun aarPackagesAreItsJarsClasses() {
        val classes = zip(mapOf("a/b/C.class" to ByteArray(1), "META-INF/x/D.class" to ByteArray(1), "Top.class" to ByteArray(1)))
        val lib = zip(mapOf("e/F.class" to ByteArray(1)))
        val f = repository(mapOf("/x.aar" to zip(mapOf("classes.jar" to classes, "libs/lib.jar" to lib, "res/values.xml" to ByteArray(1)))))

        assertEquals(listOf("a.b", "e"), f.packagesOf(LibraryFile("x.aar", "$REPO/x.aar", "")))
    }

    @Test
    fun aMissingFileIsNotFoundAndAServerErrorIsRetriedThenReported() {
        val calls = mutableMapOf<String, Int>()
        val f =
            Fetcher(
                listOf(Repository(REPO)),
                { url ->
                    calls[url] = (calls[url] ?: 0) + 1
                    if (url.endsWith("/missing")) Response(404, ByteArray(0)) else Response(503, ByteArray(0))
                },
                retryDelayMillis = 0,
            )

        assertFailsWith<NotFoundException> { f.get("$REPO/missing") }
        assertFailsWith<FetchException> { f.get("$REPO/broken") }
        assertEquals(mapOf("$REPO/missing" to 1, "$REPO/broken" to 6), calls, "a 404 is asked once, a 503 six times")
    }

    @Test
    fun aBomImportingItsImporterIsACycle() {
        val bom =
            "<dependency><groupId>g</groupId><artifactId>%s</artifactId><version>1</version>" +
                "<type>pom</type><scope>import</scope></dependency>"
        val files = mapOf(pom("g", "a", "1", managed(bom.format("b"))), pom("g", "b", "1", managed(bom.format("a"))))

        val e = assertFailsWith<Wrapped> { repository(files).effectivePom(Coordinate("g", "a", "1")) }

        assertTrue("cycle (g:a:1 -> g:b:1 -> g:a:1)" in e.message.orEmpty(), e.message)
    }

    @Test
    fun repositoriesServeOnlyTheirGroups() {
        val repos = repositories(listOf("""https://google=androidx\..*,com\.google\..*""", "https://central"))

        assertEquals(listOf(true, false), listOf("androidx.core", "org.jetbrains").map { repos[0].serves(it) })
        assertEquals(true, repos[1].serves("org.jetbrains"))
    }
}
