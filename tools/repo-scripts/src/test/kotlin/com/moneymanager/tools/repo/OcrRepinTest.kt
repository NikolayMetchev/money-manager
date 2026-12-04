package com.moneymanager.tools.repo

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OcrRepinTest {
    @Test
    fun `repins matching Bytedeco libraries and the independently tracked model`() {
        val module = Files.createTempFile("ocr-module", ".bazel").toFile()
        val build = Files.createTempFile("ocr-build", ".bazel").toFile()
        val oldHash = "0".repeat(64)
        module.writeText(
            """
            TESSERACT = "5.6.0-1.5.15"  # renovate: org.bytedeco:tesseract
            LEPTONICA = "1.87.0-1.5.14"
            TESSDATA = "4.2.0"

            OCR_TESSERACT_CHECKSUMS = {
                "windows-x86_64": "$oldHash",
            }

            OCR_LEPTONICA_CHECKSUMS = {
                "windows-x86_64": "$oldHash",
            }
            """.trimIndent() +
                "\n" +
                listOf("ocr_english", "ocr_tesseract_license", "ocr_leptonica_license").joinToString("\n") { name ->
                    """
                    http_file(
                        name = "$name",
                        sha256 = "$oldHash",
                    )
                    """.trimIndent()
                },
        )
        build.writeText(
            """
            WINDOWS_LIBRARIES = [
                ("tesseract", "libtesseract55.dll"),
                ("leptonica", "libleptonica-6.dll"),
                ("leptonica", "libstdc++-6.dll"),
            ]
            """.trimIndent(),
        )
        val pom =
            """
            <project>
              <dependencies>
                <dependency>
                  <groupId>org.bytedeco</groupId>
                  <artifactId>leptonica</artifactId>
                  <version>1.88.0-${'$'}{project.parent.version}</version>
                </dependency>
              </dependencies>
            </project>
            """.trimIndent().toByteArray()
        val maven = "https://repo.maven.apache.org/maven2/org/bytedeco"
        val raw = "https://raw.githubusercontent.com"
        val downloads =
            mapOf(
                "$maven/tesseract/5.6.0-1.5.15/tesseract-5.6.0-1.5.15.pom" to pom,
                "$maven/tesseract/5.6.0-1.5.15/tesseract-5.6.0-1.5.15-windows-x86_64.jar" to
                    archive("org/bytedeco/tesseract/windows-x86_64/libtesseract56.dll"),
                "$maven/leptonica/1.88.0-1.5.15/leptonica-1.88.0-1.5.15-windows-x86_64.jar" to
                    archive("org/bytedeco/leptonica/windows-x86_64/libleptonica-7.dll"),
                "$raw/tesseract-ocr/tessdata/4.2.0/eng.traineddata" to "model".toByteArray(),
                "$raw/tesseract-ocr/tesseract/5.6.0/LICENSE" to "Tesseract notice".toByteArray(),
                "$raw/DanBloomberg/leptonica/1.88.0/leptonica-license.txt" to "Leptonica notice".toByteArray(),
            )
        val requested = mutableListOf<String>()
        try {
            val download = { url: String ->
                requested += url
                downloads.getValue(url)
            }
            repinOcr(module, build, download)
            val text = module.readText()
            val buildText = build.readText()
            assertEquals(downloads.keys, requested.toSet())
            assertTrue("""LEPTONICA = "1.88.0-1.5.15"""" in text)
            for ((url, bytes) in downloads) {
                if (!url.endsWith(".pom")) assertTrue(sha256Hex(bytes) in text, url)
            }
            assertTrue("libtesseract56.dll" in buildText)
            assertTrue("libleptonica-7.dll" in buildText)
            assertTrue("libstdc++-6.dll" in buildText)
            repinOcr(module, build, download)
            assertEquals(text, module.readText())
            assertEquals(buildText, build.readText())
        } finally {
            module.delete()
            build.delete()
        }
    }

    private fun archive(entry: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry(entry))
            zip.closeEntry()
        }
        return bytes.toByteArray()
    }
}
