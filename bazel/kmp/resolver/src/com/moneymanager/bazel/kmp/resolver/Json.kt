package com.moneymanager.bazel.kmp.resolver

// JSON without a library: the resolver is what pins the Maven libraries (kotlinx-serialization among them), so it
// can't depend on one. Reading gives maps, lists, strings, doubles, booleans and nulls; writing matches the Go
// resolver's encoding/json byte for byte (MarshalIndent with two spaces), so a re-pin with nothing changed rewrites the
// same lockfile.

/** A JSON object read case-insensitively by key, as Go's encoding/json matches a struct's fields. */
internal fun Map<String, Any?>.field(name: String): Any? = this[name] ?: entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.obj(name: String): Map<String, Any?>? = field(name) as? Map<String, Any?>

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.objects(name: String): List<Map<String, Any?>> =
    (field(name) as? List<Any?>).orEmpty().filterIsInstance<Map<String, Any?>>()

internal fun Map<String, Any?>.string(name: String): String = field(name) as? String ?: ""

internal fun Map<String, Any?>.strings(name: String): List<String> = (field(name) as? List<*>).orEmpty().filterIsInstance<String>()

internal fun Map<String, Any?>.stringMap(name: String): Map<String, String>? =
    obj(name)?.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }?.toMap()

internal fun parseJson(text: String): Any? = JsonReader(text).document()

@Suppress("UNCHECKED_CAST")
internal fun parseJsonObject(text: String): Map<String, Any?> =
    parseJson(text) as? Map<String, Any?> ?: throw IllegalArgumentException("not a JSON object")

private class JsonReader(
    private val s: String,
) {
    private var at = 0

    fun document(): Any? {
        val value = value()
        skipSpace()
        require(at == s.length) { "JSON: trailing data at $at" }
        return value
    }

    private fun skipSpace() {
        while (at < s.length && s[at] in " \t\r\n") at++
    }

    private fun value(): Any? {
        skipSpace()
        require(at < s.length) { "JSON: unexpected end" }
        return when (s[at]) {
            '{' -> obj()
            '[' -> array()
            '"' -> string()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", null)
            else -> number()
        }
    }

    private fun literal(
        word: String,
        value: Any?,
    ): Any? {
        require(s.startsWith(word, at)) { "JSON: bad literal at $at" }
        at += word.length
        return value
    }

    private fun obj(): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        at++
        skipSpace()
        if (s[at] == '}') return out.also { at++ }
        while (true) {
            skipSpace()
            val key = string()
            skipSpace()
            require(s[at++] == ':') { "JSON: want ':' at ${at - 1}" }
            out[key] = value()
            skipSpace()
            when (s[at++]) {
                ',' -> continue
                '}' -> return out
                else -> throw IllegalArgumentException("JSON: want ',' or '}' at ${at - 1}")
            }
        }
    }

    private fun array(): List<Any?> {
        val out = ArrayList<Any?>()
        at++
        skipSpace()
        if (s[at] == ']') return out.also { at++ }
        while (true) {
            out += value()
            skipSpace()
            when (s[at++]) {
                ',' -> continue
                ']' -> return out
                else -> throw IllegalArgumentException("JSON: want ',' or ']' at ${at - 1}")
            }
        }
    }

    private fun string(): String {
        require(s[at] == '"') { "JSON: want a string at $at" }
        at++
        val out = StringBuilder()
        while (true) {
            val c = s[at++]
            when (c) {
                '"' -> return out.toString()
                '\\' ->
                    when (val e = s[at++]) {
                        '"', '\\', '/' -> out.append(e)
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000c')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> out.append(s.substring(at, at + 4).toInt(16).toChar()).also { at += 4 }
                        else -> throw IllegalArgumentException("JSON: bad escape \\$e")
                    }
                else -> out.append(c)
            }
        }
    }

    private fun number(): Double {
        val start = at
        while (at < s.length && (s[at].isDigit() || s[at] in "+-.eE")) at++
        return s.substring(start, at).toDoubleOrNull() ?: throw IllegalArgumentException("JSON: bad number at $start")
    }
}

/**
 * What [writeJson] writes: [JsonObject]'s entries in their order (a Go struct's fields), a [Map] sorted by key (Go
 * sorts map keys), a list, a string, an [Int] or null.
 */
internal class JsonObject(
    val entries: List<Pair<String, Any?>>,
)

/** [value] as Go's json.MarshalIndent(value, "", "  ") writes it. */
internal fun writeJson(value: Any?): String = StringBuilder().also { write(it, value, 0) }.toString()

private fun write(
    out: StringBuilder,
    value: Any?,
    depth: Int,
) {
    when (value) {
        null -> out.append("null")
        is String -> quote(out, value)
        is Int, is Long -> out.append(value)
        is Boolean -> out.append(value)
        is JsonObject -> members(out, value.entries, depth)
        is Map<*, *> -> members(out, value.entries.map { (k, v) -> k as String to v }.sortedBy { it.first }, depth)
        is List<*> -> {
            if (value.isEmpty()) {
                out.append("[]")
                return
            }
            out.append("[\n")
            value.forEachIndexed { i, item ->
                indent(out, depth + 1)
                write(out, item, depth + 1)
                out.append(if (i < value.size - 1) ",\n" else "\n")
            }
            indent(out, depth)
            out.append(']')
        }
        else -> throw IllegalArgumentException("can't write ${value::class}")
    }
}

private fun members(
    out: StringBuilder,
    members: List<Pair<String, Any?>>,
    depth: Int,
) {
    if (members.isEmpty()) {
        out.append("{}")
        return
    }
    out.append("{\n")
    members.forEachIndexed { i, (key, value) ->
        indent(out, depth + 1)
        quote(out, key)
        out.append(": ")
        write(out, value, depth + 1)
        out.append(if (i < members.size - 1) ",\n" else "\n")
    }
    indent(out, depth)
    out.append('}')
}

private fun indent(
    out: StringBuilder,
    depth: Int,
) {
    repeat(depth) { out.append("  ") }
}

private const val HEX = "0123456789abcdef"

// Go's escaping: `"` and `\`, \b \f \n \r \t, any other control character and `<`, `>`, `&` (HTML-safe) as \u00XX,
// and U+2028/U+2029.
private fun quote(
    out: StringBuilder,
    s: String,
) {
    out.append('"')
    for (c in s) {
        when (c) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\b' -> out.append("\\b")
            '\u000c' -> out.append("\\f")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            ' ', ' ' -> out.append("\\u").append(Integer.toHexString(c.code))
            else ->
                if (c.code < 0x20 || c == '<' || c == '>' || c == '&') {
                    out.append("\\u00").append(HEX[c.code shr 4]).append(HEX[c.code and 0xF])
                } else {
                    out.append(c)
                }
        }
    }
    out.append('"')
}
