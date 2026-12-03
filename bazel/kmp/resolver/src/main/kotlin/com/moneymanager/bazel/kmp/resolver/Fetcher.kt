package com.moneymanager.bazel.kmp.resolver

import com.moneymanager.httpclient.platformHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.basicAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import kotlinx.coroutines.runBlocking
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import javax.xml.parsers.DocumentBuilderFactory

private const val MAX_INTERPOLATION_PASSES = 10

/**
 * A Maven repository, optionally restricted to the groups it serves (Gradle's `content { includeGroupByRegex }`):
 * Google's for androidx/com.android/com.google, Central for the rest. No groups: every group.
 */
internal class Repository(
    val url: String,
    val groups: List<Regex> = emptyList(),
) {
    fun serves(group: String): Boolean = groups.isEmpty() || groups.any { it.matches(group) }
}

/** An HTTP answer: its status and body. */
internal class Response(
    val status: Int,
    val body: ByteArray,
)

/** GETs a URL; the tests answer from memory. */
internal typealias Transport = (url: String) -> Response

/** The app's own HTTP client (utils/httpclient): Ktor on OkHttp. It follows redirects, and a 404 is an answer. */
internal val client: HttpClient by lazy { platformHttpClient() }

/**
 * The `login`/`password` of a `machine` entry in `$NETRC` (else `~/.netrc`), the file Bazel reads for the same downloads:
 * GitHub Packages refuses an anonymous read, even of a public package.
 */
internal fun netrcLogins(text: String): Map<String, Pair<String, String>> {
    val logins = mutableMapOf<String, Pair<String, String>>()
    var machine: String? = null
    var login: String? = null
    var password: String? = null
    val tokens = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun finish() {
        val host = machine ?: return
        val username = login ?: return
        val secret = password ?: return
        logins[host] = username to secret
    }
    var i = 0
    while (i < tokens.size) {
        val value = tokens.getOrNull(i + 1)
        when (tokens[i]) {
            "machine" -> {
                finish()
                machine = value
                login = null
                password = null
            }

            "login" -> {
                login = value
            }

            "password" -> {
                password = value
            }
        }
        i += 2
    }
    finish()
    return logins
}

private val netrc: Map<String, Pair<String, String>> by lazy {
    val file = System.getenv("NETRC")?.let(::File) ?: File(System.getProperty("user.home"), ".netrc")
    if (file.isFile) netrcLogins(file.readText()) else emptyMap()
}

// The resolver walks the graph on one thread per platform; each fetch blocks its thread, a few at a time (Fetcher).
internal val httpTransport: Transport = { url ->
    runBlocking {
        // Maven Central turns a default User-Agent away with 429.
        val login = netrc[Url(url).host]
        val response =
            client.get(url) {
                header(HttpHeaders.UserAgent, "money-manager-kmp-resolver/1")
                if (login != null) basicAuth(login.first, login.second)
            }
        Response(response.status.value, response.bodyAsBytes())
    }
}

/**
 * Downloads repository files: each URL once per run, a few at a time, retrying when a repository rate-limits us
 * (Maven Central answers bursts with 429).
 */
internal class Fetcher(
    val repos: List<Repository>,
    private val transport: Transport = httpTransport,
    private val retryDelayMillis: Long = 1000,
) {
    private val slots = Semaphore(4)
    private val calls = ConcurrentHashMap<String, CompletableFuture<ByteArray>>()

    /** [url]'s body, or a [FetchException] ([NotFoundException] for a 404). */
    fun get(url: String): ByteArray {
        val mine = CompletableFuture<ByteArray>()
        val call = calls.putIfAbsent(url, mine)
        if (call == null) {
            val _ = runCatching { download(url) }.fold(mine::complete, mine::completeExceptionally)
        }
        try {
            return (call ?: mine).join()
        } catch (e: CompletionException) {
            throw e.cause ?: e
        }
    }

    private fun download(url: String): ByteArray {
        slots.acquire()
        try {
            var delay = retryDelayMillis
            var attempt = 1
            while (true) {
                val result = runCatching { transport(url) }
                val status = result.getOrNull()?.status
                val retry = result.isFailure || status == HTTP_TOO_MANY_REQUESTS || (status != null && status >= HTTP_SERVER_ERROR)
                if (!retry || attempt == ATTEMPTS) {
                    return result.getOrElse { throw FetchException("GET $url: ${it.message}", it) }.bodyOf(url)
                }
                Thread.sleep(delay)
                delay *= 2
                attempt++
            }
        } finally {
            slots.release()
        }
    }

    /** Where a module version's files live, in the first repository that has its POM. */
    fun moduleDir(c: Coordinate): String {
        for (repo in repos.filter { it.serves(c.group) }) {
            val dir = "${repo.url.removeSuffix("/")}/${c.group.replace('.', '/')}/${c.artifact}/${c.version}"
            try {
                get("$dir/${c.artifact}-${c.version}.pom")
                return dir
            } catch (expected: NotFoundException) {
                // The next repository may have it.
            }
        }
        error("$c: not found in any repository")
    }

    /** Hashes a file the metadata doesn't give a checksum for (a POM-only library's jar). */
    fun sha256Of(url: String): String {
        val body = failingAs("GET $url") { get(url) }
        return MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    }

    fun gradleModule(
        dir: String,
        c: Coordinate,
    ): GradleModule {
        val body = get("$dir/${c.artifact}-${c.version}.module")
        return failingAs("$c.module") { reading.decodeFromString<GradleModule>(body.decodeToString()) }
    }

    /**
     * [c]'s POM with its parents' and imported BOMs' properties and managed versions. [resolving] are the POMs this one
     * is a parent or BOM of: one that comes back round (a BOM importing its importer) is a cycle, not a stack overflow.
     */
    fun effectivePom(
        c: Coordinate,
        resolving: Set<Coordinate> = emptySet(),
    ): EffectivePom {
        check(c !in resolving) { "$c: a parent or BOM cycle (${resolving.joinToString(" -> ")} -> $c)" }
        val dir = moduleDir(c)
        val body = get("$dir/${c.artifact}-${c.version}.pom")
        val pom = failingAs("$c.pom") { parsePom(body) }
        val e = EffectivePom(pom)
        val path = resolving + c
        pom.parent?.let { parent ->
            val inherited = failingAs("$c parent") { effectivePom(parent, path) }
            e.properties += inherited.properties
            e.managed += inherited.managed
        }
        e.properties["project.version"] = c.version
        e.properties["project.groupId"] = c.group
        e.properties["pom.version"] = c.version
        for ([name, value] in pom.properties) e.properties[name] = value
        val boms = mutableListOf<Coordinate>()
        val own = mutableSetOf<String>()
        for (d in pom.dependencyManagement) {
            val group = e.expand(d.groupId)
            val artifact = e.expand(d.artifactId)
            val version = e.expand(d.version)
            if (d.scope == "import" && d.type == "pom") {
                boms += Coordinate(group, artifact, version)
            } else {
                e.managed["$group:$artifact"] = version
                own += "$group:$artifact"
            }
        }
        // A BOM's managed versions are this POM's too, over its parent's, unless the POM itself (or an earlier BOM)
        // manages the module.
        for (coordinate in boms) {
            val bom = failingAs("$c BOM") { effectivePom(coordinate, path) }
            for ([k, v] in bom.managed) {
                if (own.add(k)) e.managed[k] = v
            }
        }
        return e
    }
}

/** The body of a 200, a [NotFoundException] for a 404, else a [FetchException]. */
private fun Response.bodyOf(url: String): ByteArray =
    when (status) {
        HTTP_NOT_FOUND -> throw NotFoundException()
        HTTP_OK -> body
        else -> throw FetchException("GET $url: HTTP $status")
    }

private const val ATTEMPTS = 6
private const val HTTP_OK = 200
private const val HTTP_NOT_FOUND = 404
private const val HTTP_TOO_MANY_REQUESTS = 429
private const val HTTP_SERVER_ERROR = 500

/** The part of a POM we read, for libraries that publish no Gradle Module Metadata. */
internal class Pom(
    val parent: Coordinate?,
    val packaging: String,
    val properties: List<Pair<String, String>>,
    val dependencyManagement: List<PomDependency>,
    val dependencies: List<PomDependency>,
)

internal class PomDependency(
    val groupId: String,
    val artifactId: String,
    val version: String,
    val scope: String,
    val type: String,
    val optional: String,
)

/** A POM with its parents' properties and managed versions folded in. */
internal class EffectivePom(
    val pom: Pom,
) {
    val properties = mutableMapOf<String, String>()

    /** group:artifact → version. */
    val managed = mutableMapOf<String, String>()

    fun expand(s: String): String {
        var out = s
        var i = 0
        while (i < MAX_INTERPOLATION_PASSES && $$"${" in out) {
            out = PROPERTY.replace(out) { m -> properties[m.groupValues[1]] ?: m.value }
            i++
        }
        return out
    }
}

private val PROPERTY = Regex("""\$\{([^}]+)}""")

// A POM is a repository's content, so the parser opens nothing it names: no external DTD, and no external entity,
// general or parameter (one declared in the internal subset would otherwise be fetched).
private val documents =
    DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isExpandEntityReferences = false
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    }

internal fun parsePom(body: ByteArray): Pom {
    val project = documents.newDocumentBuilder().parse(body.inputStream()).documentElement
    val parent = project.child("parent")
    return Pom(
        parent = parent?.let { Coordinate(it.text("groupId"), it.text("artifactId"), it.text("version")) },
        packaging = project.text("packaging"),
        properties =
            project
                .child("properties")
                ?.children()
                ?.map { localName(it) to directText(it) }
                .orEmpty(),
        dependencyManagement = project.children("dependencyManagement").flatMap(::pomDependencies),
        dependencies = pomDependencies(project),
    )
}

// `dependencies>dependency`, of every `dependencies` child.
private fun pomDependencies(parent: Element): List<PomDependency> =
    parent.children("dependencies").flatMap { it.children("dependency") }.map {
        PomDependency(it.text("groupId"), it.text("artifactId"), it.text("version"), it.text("scope"), it.text("type"), it.text("optional"))
    }

private fun Element.children(): List<Element> = (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

private fun Element.children(name: String): List<Element> = children().filter { localName(it) == name }

// Go's encoding/xml keeps the last of a repeated element.
private fun Element.child(name: String): Element? = children(name).lastOrNull()

private fun Element.text(name: String): String = child(name)?.let(::directText).orEmpty()

private fun localName(e: Element): String = e.tagName.substringAfterLast(':')

// An element's own character data, not its children's, as Go's encoding/xml reads a string field.
private fun directText(e: Element): String =
    (0 until e.childNodes.length)
        .map { e.childNodes.item(it) }
        .filter { it.nodeType == Node.TEXT_NODE || it.nodeType == Node.CDATA_SECTION_NODE }
        .joinToString("") { it.nodeValue }
