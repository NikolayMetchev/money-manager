package com.moneymanager.tui

import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.todo.PutOff
import com.moneymanager.presenter.todo.ToDoLine
import com.moneymanager.presenter.todo.ToDoList
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private suspend fun Driver.questions(): ToDoList = pages.toDo.list(emptySet())

private suspend fun Driver.lines(): List<ToDoLine> = questions().groups.flatMap { it.lines }

private suspend fun Driver.openQuestion(line: ToDoLine) {
    session.goTo(Place.TO_DO)
    session.open(line.ref)
    settle()
    see(assertNotNull(pages.toDo.question(line.ref.question)).title.take(40))
}

class ToDoSavingTest {
    @Test
    fun aQuestionIsPutOffAndAskedAgain() =
        driven {
            val first = assertNotNull(lines().firstOrNull(), "The sample data asks nothing")
            openQuestion(first)
            enter("[${PutOff.WEEK.label}]")
            saved("it to be put off") { questions().putOff.any { it.ref == first.ref } }
            openQuestion(first)
            enter("[Ask again now]")
            saved("it to be asked again") { questions().putOff.none { it.ref == first.ref } }
            openQuestion(first)
            enter("[Until a date]")
            answer("2027-02-01", to = "Put off until")
            saved("it to be put off to a day") { questions().putOff.any { it.ref == first.ref } }
        }

    @Test
    fun questionsAreAnswered() =
        driven {
            var answered = 0
            val tried = mutableSetOf<Any>()
            while (true) {
                val line = lines().firstOrNull { it.ref !in tried } ?: break
                tried += line.ref
                val page = assertNotNull(pages.toDo.question(line.ref.question))
                val gap = page.gap
                openQuestion(line)
                val press =
                    when {
                        gap != null -> "[None had one]"
                        page.pairs.isNotEmpty() -> "[No, none of them is]"
                        else -> page.answers.firstOrNull()?.let { "[${it.label}" }
                    }
                if (press != null) {
                    enter(press)
                    saved("'${page.title}' to be answered") { lines().none { it.ref == line.ref } }
                    answered++
                }
            }
            assertTrue(answered > 0, "Nothing could be answered")
        }
}
