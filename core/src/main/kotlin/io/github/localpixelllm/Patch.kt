package io.github.localpixelllm

data class Patch(val baseCommit: String, val path: String, val diff: String)

internal fun Snapshot.proposeEdit(path: String, oldText: String, newText: String): Patch {
    require(path.matches(Regex("[A-Za-z0-9_./ -]+"))) { "This file name cannot be exported as a patch." }
    require(oldText.isNotEmpty() && oldText != newText && oldText.length <= 4000 && newText.length <= 4000) {
        "Supply one non-empty original excerpt and a different replacement, up to 4,000 characters each."
    }
    val original = file(path)
    require('\r' !in original && '\r' !in newText && '\u0000' !in newText) {
        "Patch export supports UTF-8 files with LF line endings."
    }
    val start = original.indexOf(oldText)
    require(start >= 0 && original.indexOf(oldText, start + 1) < 0) {
        "The original excerpt must match exactly once."
    }
    val updated = original.replaceRange(start, start + oldText.length, newText)
    return Patch(baseCommit, path, unifiedDiff(path, original, updated))
}

private val linePattern = Regex("[^\n]*\n|[^\n]+$")

private fun unifiedDiff(path: String, original: String, updated: String): String {
    val before = linePattern.findAll(original).map { it.value }.toList()
    val after = linePattern.findAll(updated).map { it.value }.toList()
    val common = minOf(before.size, after.size)
    var prefix = 0
    while (prefix < common && before[prefix] == after[prefix]) prefix++
    var suffix = 0
    while (suffix < common - prefix && before[before.lastIndex - suffix] == after[after.lastIndex - suffix]) {
        suffix++
    }
    val start = (prefix - 3).coerceAtLeast(0)
    val trailingContext = minOf(suffix, 3)
    val oldEnd = before.size - suffix
    val newEnd = after.size - suffix
    val oldCount = oldEnd + trailingContext - start
    val newCount = newEnd + trailingContext - start
    fun range(count: Int) = "${if (count == 0) start else start + 1},$count"
    return buildString {
        append("--- a/$path\t\n+++ b/$path\t\n")
        append("@@ -${range(oldCount)} +${range(newCount)} @@\n")
        fun appendLineWithPrefix(prefixChar: Char, line: String) {
            append(prefixChar).append(line)
            if (!line.endsWith('\n')) append("\n\\ No newline at end of file\n")
        }
        before.subList(start, prefix).forEach { appendLineWithPrefix(' ', it) }
        before.subList(prefix, oldEnd).forEach { appendLineWithPrefix('-', it) }
        after.subList(prefix, newEnd).forEach { appendLineWithPrefix('+', it) }
        before.subList(oldEnd, oldEnd + trailingContext).forEach { appendLineWithPrefix(' ', it) }
    }
}
