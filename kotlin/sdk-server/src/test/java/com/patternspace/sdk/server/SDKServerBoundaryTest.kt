package com.patternspace.sdk.server

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SDKServerBoundaryTest {
    @Test fun sdkServerDoesNotImportAndroidFrameworks() {
        val offenders = androidImportOffenders("sdk-server")
        assertTrue(offenders.joinToString("\n"), offenders.isEmpty())
    }
}

private fun androidImportOffenders(module: String): List<String> {
    val root = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").exists() && File(it, module).exists() }
    return File(root, "$module/src/main/java").walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                if (line.matches(Regex("""import (android|androidx)\..*"""))) "${file.relativeTo(root)}:${index + 1}:$line" else null
            }
        }
        .toList()
}
