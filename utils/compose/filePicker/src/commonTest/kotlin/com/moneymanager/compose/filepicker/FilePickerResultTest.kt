package com.moneymanager.compose.filepicker

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class FilePickerResultTest {
    @Test
    fun `FilePickerResult stores fileName and content`() {
        val result =
            FilePickerResult(
                fileName = "test.csv",
                content = "header1,header2\nvalue1,value2",
            )

        assertEquals("test.csv", result.fileName)
        assertEquals("header1,header2\nvalue1,value2", result.content)
    }

    @Test
    fun `FilePickerResult equality works correctly`() {
        val result1 = FilePickerResult(fileName = "file.csv", content = "data")
        val result2 = FilePickerResult(fileName = "file.csv", content = "data")
        val result3 = FilePickerResult(fileName = "other.csv", content = "data")
        val result4 = FilePickerResult(fileName = "file.csv", content = "different")

        assertEquals(result1, result2)
        assertNotEquals(result1, result3)
        assertNotEquals(result1, result4)
    }

    @Test
    fun `FilePickerResult copy works correctly`() {
        val original = FilePickerResult(fileName = "original.csv", content = "original content")

        val copiedWithNewName = original.copy(fileName = "copied.csv")
        assertEquals("copied.csv", copiedWithNewName.fileName)
        assertEquals("original content", copiedWithNewName.content)

        val copiedWithNewContent = original.copy(content = "new content")
        assertEquals("original.csv", copiedWithNewContent.fileName)
        assertEquals("new content", copiedWithNewContent.content)
    }

    @Test
    fun `FilePickerResult handles empty content`() {
        val result = FilePickerResult(fileName = "empty.csv", content = "")

        assertEquals("empty.csv", result.fileName)
        assertEquals("", result.content)
    }

    @Test
    fun `FilePickerResult handles special characters in content`() {
        val content =
            """
            |name,value
            |"quoted, with comma",123
            |special: éàü,456
            """.trimMargin()
        val result = FilePickerResult(fileName = "special.csv", content = content)

        assertEquals(content, result.content)
    }

    @Test
    fun `FilePickerResult destructuring works correctly`() {
        val result = FilePickerResult(fileName = "test.csv", content = "data")

        val [fileName, content] = result

        assertEquals("test.csv", fileName)
        assertEquals("data", content)
    }

    @Test
    fun `FilePickerResult lastModified defaults to null`() {
        val result = FilePickerResult(fileName = "test.csv", content = "data")

        assertNull(result.lastModified)
    }

    @Test
    fun `FilePickerResult stores lastModified when provided`() {
        val timestamp = Instant.fromEpochMilliseconds(1700000000000L)
        val result = FilePickerResult(fileName = "test.csv", content = "data", lastModified = timestamp)

        assertEquals(timestamp, result.lastModified)
    }

    @Test
    fun `FilePickerResult equality considers lastModified`() {
        val timestamp = Instant.fromEpochMilliseconds(1700000000000L)
        val result1 = FilePickerResult(fileName = "test.csv", content = "data", lastModified = timestamp)
        val result2 = FilePickerResult(fileName = "test.csv", content = "data", lastModified = timestamp)
        val result3 = FilePickerResult(fileName = "test.csv", content = "data")

        assertEquals(result1, result2)
        assertNotEquals(result1, result3)
    }

    @Test
    fun `BinaryFilePickerResult equality considers where the file is`() {
        val here = BinaryFilePickerResult("may.csv", byteArrayOf(1), path = "/statements/may.csv")
        val same = BinaryFilePickerResult("may.csv", byteArrayOf(1), path = "/statements/may.csv")
        val elsewhere = BinaryFilePickerResult("may.csv", byteArrayOf(1), path = "/other/may.csv")

        assertEquals(here, same)
        assertEquals(here.hashCode(), same.hashCode())
        assertNotEquals(here, elsewhere)
        assertEquals("/statements/may.csv", here.location)
        assertEquals("may.csv", BinaryFilePickerResult("may.csv", byteArrayOf(1)).location)
    }
}
