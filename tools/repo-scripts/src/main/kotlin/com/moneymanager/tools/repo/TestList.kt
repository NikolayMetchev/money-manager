package com.moneymanager.tools.repo

import java.io.File

/** A test, by the file it is in and its name. */
data class TestName(
    val file: String,
    val name: String,
) {
    override fun toString(): String = "$file: $name"
}

/** A test of the old app. [coveredBy] is the test of v2 that has its case, or [DIFFERS], or null while nothing has it. */
data class ListedTest(
    val test: TestName,
    val coveredBy: String?,
)

/** Every test of the old app (`docs/v2/plan/tests-by-name.txt`): by group, and the directories that stay, whose tests aren't listed. */
class TestList(
    val kept: List<String>,
    val groups: Map<String, List<ListedTest>>,
)

private const val LIST = "docs/v2/plan/tests-by-name.txt"
private const val PLAN = "docs/v2/plan/tests.md"
private const val DIFFERS = "differs"
private const val KEPT = "Kept as they are"
private const val GROUP = "== "
private const val COVERED_BY = " -> "

/** What isn't the old app: v2, what compares the two, and the build. */
private val NOT_THE_OLD_APP = listOf("core/", "pages/", "screens/", "test/core/", "test/comparison/", "bazel/", "tools/sample-db/")

private val TEST_FILE = Regex("""(^|/)src/\w*[tT]est/.*\.kt$""")
private val TEST_ANNOTATION = Regex("""^[ \t]*@Test\b""", RegexOption.MULTILINE)

/** A test's name: other annotations, comments and modifiers can stand between `@Test` and `fun`. */
private val TEST_FUNCTION =
    Regex(
        TEST_ANNOTATION.pattern +
            """(?:\s+|@[\w.:]+(?:\((?:[^()]|\([^()]*\))*\))?|//[^\n]*)*(?:(?:private|internal|suspend|override|open|public)\s+)*""" +
            """fun\s+(`[^`]+`|\w+)""",
        RegexOption.MULTILINE,
    )

/** `- [x] Title: **12**. Items`, a group of [PLAN]. */
private val PLANNED_GROUP = Regex("""^- \[([ x])] (.+): \*\*(\d+)\*\*\.""", RegexOption.MULTILINE)

/** Fails when a test of the old app is missing from the list of them, or is gone without being covered in v2. [args] is the root. */
fun checkTests(args: List<String>) {
    val root = File(args.singleOrNull() ?: fail("usage: repo-scripts check-tests <repository>"))
    val problems = testProblemsIn(root)
    if (problems.isNotEmpty()) fail((problems + "See $PLAN and the top of $LIST.").joinToString("\n"))
}

/** What [checkTests] finds in the repository at [root]. */
fun testProblemsIn(root: File): List<String> =
    testProblems(parseTestList(root.resolve(LIST).readText()), root.resolve(PLAN).readText(), testsIn(root))

/** Every test in the working tree at [root], committed or not. */
private fun testsIn(root: File): Set<TestName> {
    val command = listOf("git", "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", "*.kt")
    val git = ProcessBuilder(command).directory(root).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    val paths =
        git.inputStream
            .readAllBytes()
            .decodeToString()
            .split('\u0000')
    check(git.waitFor() == 0) { "git ls-files failed in $root" }
    return paths
        .filter { TEST_FILE.containsMatchIn(it) && root.resolve(it).isFile }
        .flatMap { testsOf(it, root.resolve(it).readText()) }
        .toSet()
}

/** The tests in the Kotlin file [file], which says [source]. */
fun testsOf(
    file: String,
    source: String,
): List<TestName> {
    val names = TEST_FUNCTION.findAll(source).map { TestName(file, it.groupValues[1].trim('`')) }.toList()
    // Rather than overlook one that is written in a way nobody thought of.
    check(names.size == TEST_ANNOTATION.findAll(source).count()) { "$file: can't read the name of every test" }
    return names
}

fun parseTestList(text: String): TestList {
    val kept = mutableListOf<String>()
    val groups = linkedMapOf<String, MutableList<ListedTest>>()
    var group = KEPT
    var file = ""
    for (line in text.lines()) {
        when {
            line.isBlank() || line.startsWith("#") -> {}

            line.startsWith(GROUP) -> {
                group = line.removePrefix(GROUP)
                if (group != KEPT) check(groups.put(group, mutableListOf()) == null) { "$LIST: $group is there twice" }
            }

            group == KEPT -> {
                kept += line
            }

            line.startsWith("  ") -> {
                val name = line.trim().substringBefore(COVERED_BY)
                val coveredBy = line.substringAfter(COVERED_BY, "").ifEmpty { null }
                groups.getValue(group) += ListedTest(TestName(file, name), coveredBy)
            }

            else -> {
                file = line
            }
        }
    }
    return TestList(kept, groups)
}

/** What is wrong between [list], the groups in [plan], and the tests that there are, [actual]. */
fun testProblems(
    list: TestList,
    plan: String,
    actual: Set<TestName>,
): List<String> {
    val listed = list.groups.values.flatten()
    val listedNames = listed.map { it.test }
    val [old, others] = actual.partition { test -> (NOT_THE_OLD_APP + list.kept).none { test.file.startsWith(it) } }

    val added = old - listedNames.toSet()
    val twice =
        listedNames
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }
            .keys
    val lost = listed.filter { it.coveredBy == null && it.test !in actual }.map { it.test }
    return added.map { "not listed: $it" } +
        twice.map { "listed twice: $it" } +
        lost.map { "gone, and nothing covers it: $it" } +
        listed.mapNotNull { coverProblem(it, plan, others.map { test -> test.toString() }.toSet()) } +
        groupProblems(list, plan)
}

private fun coverProblem(
    listed: ListedTest,
    plan: String,
    others: Set<String>,
): String? =
    when (val coveredBy = listed.coveredBy) {
        null, in others -> null
        DIFFERS -> "differs, but $PLAN doesn't say how: ${listed.test}".takeIf { listed.test.name !in plan }
        else -> "covered by a test that isn't there, or isn't v2's: ${listed.test} -> $coveredBy"
    }

/** The groups and their sizes are the same in both files, and a group is ticked when all of it is covered. */
private fun groupProblems(
    list: TestList,
    plan: String,
): List<String> {
    val planned = PLANNED_GROUP.findAll(plan).associateBy { it.groupValues[2] }
    val unknown = (list.groups.keys - planned.keys) + (planned.keys - list.groups.keys)
    return unknown.map { "only in one of $LIST and $PLAN: $it" } +
        planned.flatMap { [title, match] ->
            val tests = list.groups[title] ?: return@flatMap emptyList()
            val [_, box, _, size] = match.groupValues
            val open = tests.count { it.coveredBy == null }
            listOfNotNull(
                "$PLAN says $size, but ${tests.size} are listed: $title".takeIf { size.toInt() != tests.size },
                "ticked, but $open aren't covered: $title".takeIf { box == "x" && open > 0 },
                "all covered, so tick it: $title".takeIf { box == " " && open == 0 },
            )
        }
}
