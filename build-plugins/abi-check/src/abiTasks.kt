/* Copyright 2026 yuroyami. Apache License, Version 2.0 (see LICENSE). */

package io.github.yuroyami.buildplugins.abi

import org.jetbrains.amper.plugins.CompilationArtifact
import org.jetbrains.amper.plugins.ExecutionAvoidance
import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.Output
import org.jetbrains.amper.plugins.TaskAction
import org.jetbrains.kotlin.abi.tools.AbiFilters
import org.jetbrains.kotlin.abi.tools.AbiTools
import org.jetbrains.kotlin.abi.tools.KlibDump
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.Path
import kotlin.io.path.readText
import kotlin.io.path.walk
import kotlin.io.path.writeText

/** Writes the JVM ABI dump of the module's compiled classes, in the same format as the Kotlin Gradle plugin. */
@TaskAction
fun dumpJvmAbi(
    @Input classes: CompilationArtifact,
    excludedAnnotations: List<String>,
    @Output dumpFile: Path,
) {
    val classFiles = classes.artifact.walk()
        .filter { it.isRegularFile() && it.extension == "class" }
        .map { it.toFile() }
        .sortedBy { it.path }
        .toList()
    val dump = StringBuilder()
    AbiTools.getInstance(AbiTools::class.java.classLoader).printJvmDump(dump, classFiles, excluding(excludedAnnotations))
    dumpFile.createParentDirectories().writeText(withoutOrphans(dump.toString()))
}

/**
 * [dump] without the nested classes whose outer class an annotation filter left out. The filter looks at
 * each class file alone, so the nested classes stay when only the outer one carries the annotation.
 */
private fun withoutOrphans(dump: String): String {
    val className = Regex("""^[a-z ]*(?:class|interface) (\S+)""")
    fun nameOf(block: String) = className.find(block.lineSequence().firstOrNull { !it.startsWith("@") }.orEmpty())?.groupValues?.get(1)
    val blocks = dump.split("\n}\n\n")
    val names = blocks.mapNotNull(::nameOf).toSet()
    fun hasItsOuterClasses(name: String) =
        name.indices.all { name[it] != '$' || name.substring(0, it) in names }
    return blocks.filter { block -> nameOf(block)?.let(::hasItsOuterClasses) ?: true }
        .joinToString("\n}\n\n")
}

private fun excluding(annotations: List<String>) =
    AbiFilters(emptySet(), emptySet(), emptySet(), annotations.toSet())

/** Fails when the built JVM dump differs from the committed one. Line endings are ignored. */
@TaskAction
fun checkJvmAbi(
    moduleName: String,
    @Input builtDump: Path,
    // The committed dump is a baseline: reading it must not make `update` run first.
    @Input(inferTaskDependency = false) committedDump: Path,
) = compareDumps(moduleName, builtDump, committedDump, "updateAbi")

/** Fails when the built klib dump differs from the committed one. Line endings are ignored. */
@TaskAction(ExecutionAvoidance.Disabled)
fun checkKlibAbi(
    moduleName: String,
    @Input builtDump: Path,
    @Input(inferTaskDependency = false) committedDump: Path,
) = compareDumps(moduleName, builtDump, committedDump, "updateKlibAbi")

private fun compareDumps(moduleName: String, builtDump: Path, committedDump: Path, updateCommand: String) {
    check(committedDump.exists()) {
        "No ABI dump at $committedDump. Run `./kotlin do $updateCommand -m $moduleName` to create it."
    }
    val expected = committedDump.readText().lines()
    val actual = builtDump.readText().lines()
    if (expected == actual) return
    val diff = AbiTools.getInstance(AbiTools::class.java.classLoader)
        .filesDiff(committedDump.toFile(), builtDump.toFile())
    error(
        "The public API of $moduleName changed.\n$diff\n\n" +
            "If the change is intended, run `./kotlin do $updateCommand -m $moduleName` and commit the dump."
    )
}

/** Overwrites the committed dump with the built one. */
@TaskAction
fun updateJvmAbi(
    @Input builtDump: Path,
    @Output committedDump: Path,
) {
    builtDump.copyTo(committedDump.createParentDirectories(), overwrite = true)
}

/**
 * Writes the merged klib ABI dump of [platforms], in the same format as the Kotlin Gradle plugin.
 * No plugin reference gives the klibs, so this reads them from the build folder: run `./kotlin build` first.
 */
@TaskAction(ExecutionAvoidance.Disabled)
fun dumpKlibAbi(
    moduleName: String,
    platforms: List<String>,
    excludedAnnotations: List<String>,
    // A String, not an @Input Path: the build folder holds this task's own output.
    buildDir: String,
    @Output dumpFile: Path,
) {
    val tools = AbiTools.getInstance(AbiTools::class.java.classLoader)
    val merged: KlibDump = tools.createKlibDump()
    for (platform in platforms) {
        val task = platform.replaceFirstChar { it.uppercase() }
        // Native platforms compile a debug and a release klib, which are the same. Web platforms compile one.
        val klib = listOf("Debug", "Release", "").map { "_${moduleName}_compile$task$it" }
            .map { Path(buildDir, "tasks", it, "$moduleName.klib") }
            .firstOrNull { it.exists() }
            ?: error("No $platform klib of $moduleName. Run `./kotlin build -p $platform` first.")
        val dump = tools.extractKlibAbi(klib.toFile(), filters = excluding(excludedAnnotations))
        println("$platform: ${dump.targets}")
        merged.merge(dump)
    }
    merged.print(dumpFile.createParentDirectories().toFile())
}
