package com.moneymanager.bazel.kmp.resolver

import kotlin.test.Test
import kotlin.test.assertEquals

class LockTest {
    // What the Go resolver's json.MarshalIndent(lock, "", "  ") wrote: fields in order, map keys sorted, an empty
    // `omitempty` field left out, empty containers inline, and a nil slice (a variant with no files) as null.
    @Test
    fun writesTheLockfileAsTheGoResolverDid() {
        val lock =
            Lock(
                version = 1,
                inputs =
                    Inputs(
                        libraries = mapOf("b" to "g:b:1", "a" to "g:a:1").sorted(),
                        forces = emptyMap(),
                        platforms = listOf("jvm"),
                        excludes = emptyList(),
                    ),
                names = mapOf("g:a" to "a").sorted(),
                packages = mapOf("g:a" to listOf("a"), "g:empty" to null).sorted(),
                artifacts =
                    mapOf(
                        "g:a" to
                            mapOf(
                                "jvm" to
                                    locked(
                                        Resolved("1", listOf(LibraryFile("a-1.jar", "https://repo/a-1.jar", "abc")), deps = listOf("g:b")),
                                    ),
                                "android" to locked(Resolved("1", emptyList())),
                            ).sorted(),
                    ).sorted(),
            )

        assertEquals(
            """
            {
              "version": 1,
              "inputs": {
                "libraries": {
                  "a": "g:a:1",
                  "b": "g:b:1"
                },
                "forces": {},
                "platforms": [
                  "jvm"
                ],
                "excludes": []
              },
              "names": {
                "g:a": "a"
              },
              "packages": {
                "g:a": [
                  "a"
                ],
                "g:empty": null
              },
              "artifacts": {
                "g:a": {
                  "android": {
                    "version": "1",
                    "files": null
                  },
                  "jvm": {
                    "version": "1",
                    "files": [
                      {
                        "name": "a-1.jar",
                        "url": "https://repo/a-1.jar",
                        "sha256": "abc"
                      }
                    ],
                    "deps": [
                      "g:b"
                    ]
                  }
                }
              }
            }
            """.trimIndent(),
            writing.encodeToString(lock),
        )
    }

    @Test
    fun readsAnAttributeNumberAsAnInteger() {
        val variant =
            reading
                .decodeFromString<GradleModule>(
                    """{"variants": [{"name": "v", "attributes": {"org.gradle.jvm.version": 8, "x": null}}]}""",
                ).variants
                .single()

        assertEquals("8", variant.attributes.attr("org.gradle.jvm.version"))
        assertEquals(null, variant.attributes.attr("absent"))
    }
}
