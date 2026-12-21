package io.github.PainterB33.trino.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Architecture guard: `:core` must stay pure Kotlin/JVM so the album rules
 * can be unit-tested without Android. Fails if any main source imports
 * Android, Firebase, Room or ONNX Runtime packages.
 */
class ArchitectureTest {
    private val forbiddenPackages =
        listOf(
            "android",
            "androidx",
            "com.google.firebase",
            "ai.onnxruntime",
            "com.microsoft.onnxruntime",
        )

    private val importPattern =
        Regex(
            """^\s*import\s+(${forbiddenPackages.joinToString("|") { Regex.escape(it) }})(\.|\s|$)""",
        )

    private fun sourceRoots(): List<File> {
        val candidates =
            listOf(
                File("src/main/kotlin"),
                File("src/main/java"),
                File("core/src/main/kotlin"),
                File("core/src/main/java"),
            )
        return candidates.filter { it.isDirectory }
    }

    @Test
    fun coreDoesNotImportPlatformLibraries() {
        val roots = sourceRoots()
        assertTrue("no :core source roots found; test must run inside the app project", roots.isNotEmpty())

        val violations =
            roots.flatMap { root ->
                root
                    .walkTopDown()
                    .filter { it.isFile && it.extension == "kt" }
                    .flatMap { file ->
                        file.readLines().mapIndexedNotNull { index, line ->
                            if (importPattern.containsMatchIn(line)) "${file.path}:${index + 1}: $line" else null
                        }
                    }
            }
        assertTrue(
            "forbidden imports in :core:\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }
}
