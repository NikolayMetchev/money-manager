package com.moneymanager.domain.model.rules

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.serializer

/**
 * Wherever a strategy expects a value. Each remembers where it was read, so every name and code gets its places.
 */
@Serializable(with = ValueSerializer::class)
sealed interface Value {
    /** Text with columns in it, `"{Payee} {Reference}"`. Blank if any of its columns is. */
    data class Text(
        val template: String,
    ) : Value

    /** The first of them that isn't blank. */
    data class FirstOf(
        val values: List<Value>,
    ) : Value

    /** What the first case whose pattern fits [read] gives, with `$1` or `${name}` for its groups. Blank if none fits. */
    @Serializable
    data class Cases(
        val read: Value,
        val cases: List<Case>,
    ) : Value

    /** The total of those that aren't blank. */
    @Serializable
    data class Sum(
        val sum: List<Value>,
    ) : Value

    /** What they multiply to, such as a quantity and a price; blank if any is. */
    @Serializable
    data class Product(
        val product: List<Value>,
    ) : Value

    /** An amount in the smallest unit of a currency, such as pence. */
    @Serializable
    data class Minor(
        val minor: Value,
        val of: Value,
    ) : Value

    /**
     * A time, read with the first of [formats] that fits: a date pattern such as `dd/MM/yyyy HH:mm`, or `iso`, `seconds`
     * or `milliseconds`. Without a time of day it is a date. [yearFrom] gives the year to a date printed without one: the
     * latest at which it isn't after that date.
     */
    @Serializable
    data class Time(
        val read: Value,
        val formats: List<String>,
        val zone: Value? = null,
        val yearFrom: Value? = null,
        /** Month and day of an annual period start (MM-dd). */
        val yearStart: String? = null,
        /** Where it is used as text, say in an id: the date that it reads as (yyyy-MM-dd), however the file prints it. */
        val asDate: Boolean = false,
    ) : Value
}

@Serializable
data class Case(
    val matches: String,
    val gives: Value,
)

/** A value is text, a list, or an object with `sum`, `product`, `minor`, `cases` or `formats`. */
internal object ValueSerializer : KSerializer<Value> {
    override val descriptor: SerialDescriptor =
        SerialDescriptor("com.moneymanager.domain.model.rules.Value", JsonElement.serializer().descriptor)

    override fun deserialize(decoder: Decoder): Value {
        val json = decoder as? JsonDecoder ?: throw SerializationException("A strategy is read from JSON")
        return fromElement(json, json.decodeJsonElement())
    }

    private fun fromElement(
        json: JsonDecoder,
        element: JsonElement,
    ): Value =
        when (element) {
            is JsonPrimitive -> {
                if (!element.isString) throw SerializationException("A value is written in quotes: ${element.content}")
                Value.Text(element.content)
            }

            is JsonArray -> {
                Value.FirstOf(element.map { fromElement(json, it) })
            }

            is JsonObject -> {
                val serializer =
                    when {
                        "sum" in element -> {
                            serializer<Value.Sum>()
                        }

                        "product" in element -> {
                            serializer<Value.Product>()
                        }

                        "minor" in element -> {
                            serializer<Value.Minor>()
                        }

                        "cases" in element -> {
                            serializer<Value.Cases>()
                        }

                        "formats" in element -> {
                            serializer<Value.Time>()
                        }

                        else -> {
                            throw SerializationException(
                                "A value is text, a list, or has sum, product, minor, cases or formats, not ${element.keys.joinToString()}",
                            )
                        }
                    }
                json.json.decodeFromJsonElement(serializer, element)
            }
        }

    override fun serialize(
        encoder: Encoder,
        value: Value,
    ) {
        val json = encoder as? JsonEncoder ?: throw SerializationException("A strategy is written as JSON")
        when (value) {
            is Value.Text -> json.encodeString(value.template)
            is Value.FirstOf -> json.encodeSerializableValue(ListSerializer(this), value.values)
            is Value.Cases -> json.encodeSerializableValue(serializer<Value.Cases>(), value)
            is Value.Sum -> json.encodeSerializableValue(serializer<Value.Sum>(), value)
            is Value.Product -> json.encodeSerializableValue(serializer<Value.Product>(), value)
            is Value.Minor -> json.encodeSerializableValue(serializer<Value.Minor>(), value)
            is Value.Time -> json.encodeSerializableValue(serializer<Value.Time>(), value)
        }
    }
}

/** One of them, or a list. Written as one when there is one. */
internal class OneOrManySerializer<T>(
    element: KSerializer<T>,
) : JsonTransformingSerializer<List<T>>(ListSerializer(element)) {
    override fun transformDeserialize(element: JsonElement): JsonElement = element as? JsonArray ?: JsonArray(listOf(element))

    override fun transformSerialize(element: JsonElement): JsonElement = (element as? JsonArray)?.singleOrNull() ?: element
}

/** `"chosen"`, or an account. */
internal object LineAccountSerializer : KSerializer<LineAccountPart> {
    private const val CHOSEN = "chosen"

    override val descriptor: SerialDescriptor = serializer<AccountPart>().descriptor

    override fun deserialize(decoder: Decoder): LineAccountPart {
        val json = decoder as? JsonDecoder ?: throw SerializationException("A strategy is read from JSON")
        return when (val element = json.decodeJsonElement()) {
            is JsonPrimitive -> {
                if (element.content !=
                    CHOSEN
                ) {
                    throw SerializationException("An account is \"$CHOSEN\" or an object, not ${element.content}")
                }
                LineAccountPart.Chosen
            }

            else -> {
                LineAccountPart.Described(json.json.decodeFromJsonElement(serializer<AccountPart>(), element))
            }
        }
    }

    override fun serialize(
        encoder: Encoder,
        value: LineAccountPart,
    ) {
        when (value) {
            LineAccountPart.Chosen -> encoder.encodeString(CHOSEN)
            is LineAccountPart.Described -> encoder.encodeSerializableValue(serializer<AccountPart>(), value.account)
        }
    }
}

@Serializable
private data class RecordKeyObject(
    val key: Value,
    val within: Int? = null,
)

/** A value, or `{ "key": …, "within": seconds }`. */
internal object RecordKeySerializer : KSerializer<RecordKey> {
    override val descriptor: SerialDescriptor = serializer<RecordKeyObject>().descriptor

    override fun deserialize(decoder: Decoder): RecordKey {
        val json = decoder as? JsonDecoder ?: throw SerializationException("A strategy is read from JSON")
        val element = json.decodeJsonElement()
        return if (element is JsonObject && "key" in element) {
            val key = json.json.decodeFromJsonElement(serializer<RecordKeyObject>(), element)
            RecordKey(key.key, key.within)
        } else {
            RecordKey(json.json.decodeFromJsonElement(ValueSerializer, element))
        }
    }

    override fun serialize(
        encoder: Encoder,
        value: RecordKey,
    ) {
        if (value.within == null) {
            encoder.encodeSerializableValue(ValueSerializer, value.key)
        } else {
            encoder.encodeSerializableValue(serializer<RecordKeyObject>(), RecordKeyObject(value.key, value.within))
        }
    }
}
