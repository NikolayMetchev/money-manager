package com.moneymanager.bazel.kmp.resolver

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import javax.xml.parsers.DocumentBuilderFactory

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

private val client: HttpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()

internal val httpTransport: Transport = { url ->
    // Maven Central turns a default User-Agent away with 429.
    val request = HttpRequest.newBuilder(URI(url)).header("User-Agent", "money-manager-kmp-resolver/1").GET().build()
    val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
    Response(response.statusCode(), response.body())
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

    fun get(url: String): ByteArray {
        val mine = CompletableFuture<ByteArray>()
        val call = calls.putIfAbsent(url, mine)
        if (call == null) {
            try {
                mine.complete(download(url))
            } catch (e: Exception) {
                mine.completeExceptionally(e)
            }
        }
        try {
            return (call ?: mine).join()
        } catch (e: java.util.concurrent.CompletionException) {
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
                val retry = result.isFailure || status == 429 || (status != null && status >= 500)
                if (!retry || attempt == 6) {
                    val response = result.getOrThrow()
                    return when (response.status) {
                        404 -> throw NotFoundException()
                        200 -> response.body
                        else -> throw IllegalStateException("GET $url: HTTP ${response.status}")
                    }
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
        for (repo in repos) {
            if (!repo.serves(c.group)) continue
            val dir = "${repo.url.removeSuffix("/")}/${c.group.replace('.', '/')}/${c.artifact}/${c.version}"
            try {
                get("$dir/${c.artifact}-${c.version}.pom")
                return dir
            } catch (e: NotFoundException) {
                continue
            }
        }
        throw IllegalStateException("$c: not found in any repository")
    }

    /** Hashes a file the metadata doesn't give a checksum for (a POM-only library's jar). */
    fun sha256Of(url: String): String {
        val body =
            try {
                get(url)
            } catch (e: Exception) {
                throw Wrapped("GET $url", e)
            }
        return MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    }

    fun gradleModule(
        dir: String,
        c: Coordinate,
    ): GradleModule {
        val body = get("$dir/${c.artifact}-${c.version}.module")
        val json =
            try {
                parseJsonObject(body.decodeToString())
            } catch (e: IllegalArgumentException) {
                throw Wrapped("$c.module", e)
            }
        return GradleModule(json.objects("variants").map(::variant))
    }

    fun effectivePom(c: Coordinate): EffectivePom {
        val dir = moduleDir(c)
        val body = get("$dir/${c.artifact}-${c.version}.pom")
        val pom =
            try {
                parsePom(body)
            } catch (e: Exception) {
                throw Wrapped("$c.pom", e)
            }
        val e = EffectivePom(pom)
        pom.parent?.let { parent ->
            val inherited =
                try {
                    effectivePom(parent)
                } catch (ex: Exception) {
                    throw Wrapped("$c parent", ex)
                }
            e.properties += inherited.properties
            e.managed += inherited.managed
        }
        e.properties["project.version"] = c.version
        e.properties["project.groupId"] = c.group
        e.properties["pom.version"] = c.version
        for ((name, value) in pom.properties) e.properties[name] = value
        val boms = mutableListOf<Coordinate>()
        val own = mutableSetOf<String>()
        for (d in pom.dependencyManagement) {
            val group = e.expand(d.groupId)
            val artifact = e.expand(d.artifactId)
            val version = e.expand(d.version)
            if (d.scope == "import" && d.type == "pom") {
                boms += Coordinate(group, artifact, version)
                continue
            }
            e.managed["$group:$artifact"] = version
            own += "$group:$artifact"
        }
        // A BOM's managed versions are this POM's too, over its parent's, unless the POM itself (or an earlier BOM)
        // manages the module.
        for (coordinate in boms) {
            val bom =
                try {
                    effectivePom(coordinate)
                } catch (ex: Exception) {
                    throw Wrapped("$c BOM", ex)
                }
            for ((k, v) in bom.managed) {
                if (own.add(k)) e.managed[k] = v
            }
        }
        return e
    }
}

/** Gradle Module Metadata (the `.module` file): the part we read. */
internal class GradleModule(
    val variants: List<Variant>,
)

internal class AvailableAt(
    val group: String,
    val module: String,
    val version: String,
)

internal class ModuleFile(
    val name: String,
    val url: String,
    val sha256: String,
)

internal class Variant(
    val name: String,
    val attributes: Map<String, Any?>?,
    val availableAt: AvailableAt? = null,
    val dependencies: List<Dependency> = emptyList(),
    /** Raise a module's version when something else brings it in; they never add it. */
    val dependencyConstraints: List<Dependency> = emptyList(),
    val files: List<ModuleFile> = emptyList(),
)

internal class Dependency(
    val group: String,
    val module: String,
    private val requires: String,
    private val strictly: String,
    private val prefers: String,
    val attributes: Map<String, Any?>?,
) {
    val version: String get() = listOf(strictly, requires, prefers).firstOrNull { it.isNotEmpty() }.orEmpty()
}

private fun variant(json: Map<String, Any?>): Variant =
    Variant(
        name = json.string("name"),
        attributes = json.obj("attributes"),
        availableAt = json.obj("available-at")?.let { AvailableAt(it.string("group"), it.string("module"), it.string("version")) },
        dependencies = json.objects("dependencies").map(::dependency),
        dependencyConstraints = json.objects("dependencyConstraints").map(::dependency),
        files = json.objects("files").map { ModuleFile(it.string("name"), it.string("url"), it.string("sha256")) },
    )

private fun dependency(json: Map<String, Any?>): Dependency {
    val version = json.obj("version").orEmpty()
    return Dependency(
        json.string("group"),
        json.string("module"),
        version.string("requires"),
        version.string("strictly"),
        version.string("prefers"),
        json.obj("attributes"),
    )
}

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
        while (i < 10 && "\${" in out) {
            out = PROPERTY.replace(out) { m -> properties[m.groupValues[1]] ?: m.value }
            i++
        }
        return out
    }
}

private val PROPERTY = Regex("""\$\{([^}]+)\}""")

private val documents =
    DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isExpandEntityReferences = false
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    }

internal fun parsePom(body: ByteArray): Pom {
    val project = documents.newDocumentBuilder().parse(body.inputStream()).documentElement
    val parent = project.child("parent")
    return Pom(
        parent = parent?.let { Coordinate(it.text("groupId"), it.text("artifactId"), it.text("version")) },
        packaging = project.text("packaging"),
        properties = project.child("properties")?.children()?.map { localName(it) to directText(it) }.orEmpty(),
        dependencyManagement = project.children("dependencyManagement").flatMap(::pomDependencies),
        dependencies = pomDependencies(project),
    )
}

// `dependencies>dependency`, of every `dependencies` child.
private fun pomDependencies(parent: Element): List<PomDependency> =
    parent.children("dependencies").flatMap { it.children("dependency") }.map {
        PomDependency(it.text("groupId"), it.text("artifactId"), it.text("version"), it.text("scope"), it.text("type"), it.text("optional"))
    }

private fun Element.children(): List<Element> =
    (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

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
