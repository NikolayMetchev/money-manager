package com.moneymanager.bazel.kmp.resolver

import kotlin.test.Test
import kotlin.test.assertEquals

class JsonTest {
    // What Go's json.MarshalIndent(v, "", "  ") wrote for the lockfile: fields in order, map keys sorted, empty
    // containers inline, nil as null, and its escaping.
    @Test
    fun writesWhatGoWrote() {
        val value =
            JsonObject(
                listOf(
                    "version" to 1,
                    "map" to mapOf("b" to listOf("x", "y"), "a" to emptyList<String>()),
                    "empty" to emptyMap<String, String>(),
                    "nil" to null,
                ),
            )

        assertEquals(
            """
            {
              "version": 1,
              "map": {
                "a": [],
                "b": [
                  "x",
                  "y"
                ]
              },
              "empty": {},
              "nil": null
            }
            """.trimIndent(),
            writeJson(value),
        )
    }

    @Test
    fun escapesAsGoDid() {
        assertEquals(
            "\"q\\\" \\\\ \\u003ca\\u0026b\\u003e \\n\\t\\u0001 é \\u2028\"",
            writeJson("q\" \\ <a&b> \n\t\u0001 é \u2028"),
        )
    }

    @Test
    fun readsWhatGradleWrites() {
        val json = parseJsonObject("""{"a": [1, 2.5, true, null, "xé\n"], "B": {"c": {}}}""")

        assertEquals(listOf(1.0, 2.5, true, null, "xé\n"), json["a"])
        // Go's encoding/json matches a field's name case-insensitively.
        assertEquals(emptyMap(), json.obj("b")?.obj("c"))
    }
}
