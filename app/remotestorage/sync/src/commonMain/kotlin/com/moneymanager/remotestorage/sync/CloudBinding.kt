package com.moneymanager.remotestorage.sync

import com.moneymanager.localsettings.LocalSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.time.Instant

private const val KEY_CLOUD = "v2.cloud"

/**
 * Where a cloud is signed in to: [config] is the provider's own, such as the OAuth client of a Google Drive account. The
 * sign-in itself is in the credentials file.
 */
@Serializable
data class CloudAccount(
    val providerId: String,
    val config: String? = null,
)

/** What this device remembers about the copy in the cloud of the database at [location]. */
@Serializable
data class CloudBinding(
    val location: String,
    val account: CloudAccount,
    /** The database's name in the cloud. */
    val name: String,
    /** How it was when the database here and the copy last agreed. */
    val agreed: Agreed? = null,
    /** A newer copy was seen in the cloud, so the database stays locked, also without a network. */
    val behind: Boolean = false,
) {
    val syncedMark: String? get() = agreed?.mark
}

/** The database here and its copy in the cloud were the same. */
@Serializable
data class Agreed(
    val mark: String,
    /** The last change there was then, so that what was done here since can be listed. Zero when there was none. */
    val change: Long,
    val atMillis: Long,
) {
    val at: Instant get() = Instant.fromEpochMilliseconds(atMillis)
}

internal class CloudBindings(
    private val settings: LocalSettings,
    private val changed: () -> Unit,
) {
    private val list = ListSerializer(CloudBinding.serializer())

    fun of(location: String): CloudBinding? = all().firstOrNull { it.location == location }

    fun save(binding: CloudBinding) = write(all().filterNot { it.location == binding.location } + binding)

    fun remove(location: String) = write(all().filterNot { it.location == location })

    private fun all(): List<CloudBinding> {
        val json = settings.getString(KEY_CLOUD) ?: return emptyList()
        return try {
            Json.decodeFromString(list, json)
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    private fun write(bindings: List<CloudBinding>) {
        settings.putString(KEY_CLOUD, Json.encodeToString(list, bindings))
        changed()
    }
}
