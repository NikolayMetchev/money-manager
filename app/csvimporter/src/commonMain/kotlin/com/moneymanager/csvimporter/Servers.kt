package com.moneymanager.csvimporter

import com.moneymanager.domain.model.rules.Strategy

/**
 * The server of [url] as secrets are bound to it: its scheme, host and port, in lower case and without a default port. Null
 * for an address whose server every program might not read the same way, which nothing secret is ever sent to: one with a
 * user name, a backslash, a space or anything but plain letters, digits, dots and dashes before the path.
 */
fun serverOf(url: String): String? {
    val match = SERVER.find(url) ?: return null
    val [scheme, host, port] = match.destructured
    val secure = scheme.lowercase()
    val number = port.removePrefix(":").toIntOrNull()
    val isDefault = number == null || number == if (secure == "https") HTTPS_PORT else HTTP_PORT
    return "$secure://${host.lowercase()}" + if (isDefault) "" else ":$number"
}

/**
 * The servers this strategy sends a person's secrets to, as far as it says: its own address, where a token is exchanged, and
 * the requests with a whole address of their own. A server that only a response names isn't among them, and is checked when
 * it is asked. An address that [serverOf] can't read is listed as written, so that it can't be agreed to by mistake.
 */
fun Strategy.secretServers(): Set<String> {
    val api = api ?: return emptySet()
    if (api.auth.secrets.isEmpty()) return emptySet()
    val base = api.url.trimEnd('/')
    val addresses =
        listOfNotNull(
            api.url.takeIf { requests.any { request -> request.signed && !request.path.startsWith("http") } },
            api.auth.exchange
                ?.url
                ?.let { if (it.startsWith("http")) it else base + it },
        ) +
            requests.filter { it.signed && it.path.startsWith("http") }.map { it.path }.filter { '{' !in authority(it) }
    return addresses.map { address -> serverOf(address) ?: address }.toSet()
}

private fun authority(url: String) = url.substringAfter("://").takeWhile { it !in "/?#" }

/** A secret would go to [server], which the secrets weren't given for. Nothing was sent there. */
class ServerNotAllowedException(
    val server: String,
) : IllegalStateException("The secrets weren't given for $server, so nothing is sent there until you agree")

private val SERVER = Regex("""^([Hh][Tt][Tt][Pp][Ss]?)://(\[[0-9A-Fa-f:.]+\]|[A-Za-z0-9._-]+)(:[0-9]{1,5})?(?=$|[/?#])""")
private const val HTTPS_PORT = 443
private const val HTTP_PORT = 80
