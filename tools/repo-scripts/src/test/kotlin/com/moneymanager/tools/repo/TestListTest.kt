package com.moneymanager.tools.repo

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TestListTest {
    private val first = TestName("app/a/src/commonTest/kotlin/ATest.kt", "first")
    private val second = TestName("app/a/src/commonTest/kotlin/ATest.kt", "second one")
    private val new = TestName("core/a/src/commonTest/kotlin/ATest.kt", "new")

    @Test
    fun `nothing is wrong when every old test is listed`() {
        assertEquals(emptyList(), problems(setOf(first, second, new)))
    }

    @Test
    fun `a test that was added has to be listed`() {
        val added = first.copy(name = "added")
        assertEquals(listOf("not listed: $added"), problems(setOf(first, second, added)))
    }

    @Test
    fun `a test of v2 or of what is kept is not listed`() {
        val kept = TestName("utils/a/src/jvmTest/kotlin/BTest.kt", "b")
        assertEquals(emptyList(), problems(setOf(first, second, new, kept)))
    }

    @Test
    fun `a test that was deleted is missed unless something covers it`() {
        assertEquals(listOf("gone, and nothing covers it: $second"), problems(setOf(first)))
        assertEquals(emptyList(), problems(setOf(first, new), secondCoveredBy = "$new"))
    }

    @Test
    fun `what covers a test has to exist in v2`() {
        for (coveredBy in listOf("core/a/src/commonTest/kotlin/ATest.kt: other", "$first")) {
            assertEquals(
                listOf("covered by a test that isn't there, or isn't v2's: $second -> $coveredBy"),
                problems(setOf(first, second, new), secondCoveredBy = coveredBy),
            )
        }
    }

    @Test
    fun `a test that differs on purpose has to be explained in the plan`() {
        val actual = setOf(first, second)
        assertEquals(listOf("differs, but docs/v2/plan/tests.md doesn't say how: $second"), problems(actual, secondCoveredBy = "differs"))
        assertEquals(
            emptyList(),
            problems(actual, plan = "- [ ] Group: **2**. A1\n| second one | 1 | 2 | Why |", secondCoveredBy = "differs"),
        )
    }

    @Test
    fun `a group is ticked when all of it is covered and not before`() {
        val actual = setOf(first, second, new)
        assertEquals(listOf("ticked, but 2 aren't covered: Group"), problems(actual, plan = "- [x] Group: **2**. A1"))
        assertEquals(listOf("all covered, so tick it: Group"), problems(actual, firstCoveredBy = "$new", secondCoveredBy = "$new"))
        val ticked = problems(actual, plan = "- [x] Group: **2**. A1", firstCoveredBy = "$new", secondCoveredBy = "$new")
        assertEquals(emptyList(), ticked)
    }

    @Test
    fun `the groups and their sizes are those of the plan`() {
        val actual = setOf(first, second)
        assertEquals(listOf("docs/v2/plan/tests.md says 3, but 2 are listed: Group"), problems(actual, plan = "- [ ] Group: **3**. A1"))
        assertEquals(
            listOf("Group", "Other").map { "only in one of docs/v2/plan/tests-by-name.txt and docs/v2/plan/tests.md: $it" },
            problems(actual, plan = "- [ ] Other: **2**. A1"),
        )
    }

    @Test
    fun `names are read whatever stands before them`() {
        val source =
            """
            @Test
            fun plain() = Unit

                @Test
                // Why it is here.
                @Suppress("Something")
                internal suspend fun `with spaces`() {
                }

                @Test fun inline() {}
            """.trimIndent()
        assertEquals(listOf("plain", "with spaces", "inline"), testsOf("ATest.kt", source).map { it.name })
    }

    @Test
    fun `a test whose name cannot be read is not overlooked`() {
        assertFailsWith<IllegalStateException> { testsOf("ATest.kt", "@Test\nval broken = 1") }
    }

    @Test
    fun `the tests of a repository are read whether they are committed or not`() {
        val root = Files.createTempDirectory("repository").toFile()
        assertEquals(0, ProcessBuilder("git", "init", "--quiet").directory(root).start().waitFor())

        fun write(
            path: String,
            vararg lines: String,
        ) = root.resolve(path).also { it.parentFile.mkdirs() }.writeText(lines.joinToString("\n"))
        write("docs/v2/plan/tests-by-name.txt", "== Group", first.file, "  first", "  second one")
        write("docs/v2/plan/tests.md", "- [ ] Group: **2**. A1")
        write(first.file, "@Test", "fun first() = Unit", "@Test", "fun added() = Unit")
        write("app/a/src/commonMain/kotlin/A.kt", "@Test", "fun notATestFile() = Unit")

        val added = first.copy(name = "added")
        assertEquals(listOf("not listed: $added", "gone, and nothing covers it: $second"), testProblemsIn(root))
    }

    private fun problems(
        actual: Set<TestName>,
        plan: String = "- [ ] Group: **2**. A1",
        firstCoveredBy: String? = null,
        secondCoveredBy: String? = null,
    ): List<String> {
        fun String?.arrow() = this?.let { " -> $it" }.orEmpty()
        val list =
            """
            # A comment
            == Kept as they are
            utils/

            == Group
            ${first.file}
              first${firstCoveredBy.arrow()}
              second one${secondCoveredBy.arrow()}
            """.trimIndent()
        return testProblems(parseTestList(list), plan, actual)
    }
}
