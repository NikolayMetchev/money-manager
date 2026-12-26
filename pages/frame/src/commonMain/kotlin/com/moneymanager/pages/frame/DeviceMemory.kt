package com.moneymanager.pages.frame

import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.localsettings.UiStateStore
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlin.uuid.Uuid

/**
 * Something a device keeps outside every database, such as a filter. [name] tells it from the others and [default] is
 * what it is until it has been set, or when what was kept can't be read any more.
 */
class Remembered<T>(
    val name: String,
    val serializer: KSerializer<T>,
    val default: T,
) {
    init {
        // Separates the name from the database in a key.
        require(':' !in name) { "A remembered name can't have a colon: $name" }
    }
}

/**
 * What this device remembers (docs/v2/design/ui/setup.md, "What a device remembers"). Its keys start with `v2.`, as
 * [settings] may be the file that version 1 uses too.
 */
class DeviceMemory(
    private val settings: LocalSettings,
) {
    /** What holds whichever database is open. */
    val device = Memory(UiStateStore(settings, "v2.device."), suffix = "")

    /**
     * What means something in one database only, such as a filter naming accounts. [database] is whatever tells that
     * database from the others on this device, such as its path.
     */
    fun database(database: String) = Memory(UiStateStore(settings, "v2.database."), suffix = ":$database")
}

/** One set of remembered values. */
class Memory internal constructor(
    private val store: UiStateStore,
    private val suffix: String,
) {
    operator fun <T> get(value: Remembered<T>): T = store.get(value.name + suffix, value.serializer) ?: value.default

    operator fun <T> set(
        value: Remembered<T>,
        now: T,
    ) = store.put(value.name + suffix, value.serializer, now)

    /**
     * The remembered ids that are still in [existing]. What is kept isn't changed, so ask only once everything there is
     * has been read.
     */
    fun <I> existing(
        value: Remembered<Set<I>>,
        existing: Set<I>,
    ): Set<I> = get(value).intersect(existing)
}

/** How the app looks on this device. */
@Serializable
enum class Appearance {
    SYSTEM,
    LIGHT,
    DARK,
}

val APPEARANCE = Remembered("appearance", Appearance.serializer(), Appearance.SYSTEM)

/**
 * How much larger than the device draws it the text is on this device. A phone and a browser have a setting of their
 * own, which this comes on top of. A computer's Java has none.
 */
@Serializable
enum class TextSize(
    val factor: Float,
) {
    NORMAL(1f),
    LARGE(1.3f),
    LARGER(1.6f),
    LARGEST(2f),
}

val TEXT_SIZE = Remembered("textSize", TextSize.serializer(), TextSize.NORMAL)

/** What a person calls this device. Blank while it follows the computer's name. */
val DEVICE_NAME = Remembered("name", String.serializer(), "")

fun DeviceMemory.deviceName(computersName: String): String = device[DEVICE_NAME].ifBlank { computersName }

private val INSTALLATION = Remembered("installation", String.serializer(), "")

/** The random value that this installation is told from others by, made the first time it is asked for. */
fun DeviceMemory.installation(): String =
    device[INSTALLATION].ifEmpty {
        Uuid.random().toHexString().also { device[INSTALLATION] = it }
    }

/** Null means to use the favourites. An explicitly empty filter shows everyone. */
val OWNER_FILTER = Remembered<Set<Long>?>("owners", SetSerializer(Long.serializer()).nullable, null)
