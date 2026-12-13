package io.github.localpixelllm

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.zip.ZipFile

class Snapshot internal constructor(val baseCommit: String, internal val files: Map<String, String>) {
    val fileCount: Int get() = files.size

    fun search(query: String): String {
        require(query.isNotBlank() && query.length <= 120 && '\n' !in query) {
            "Use a single search term of 1–120 characters."
        }
        val matches = sequence {
            for ((path, content) in files) {
                if (path.contains(query, ignoreCase = true)) yield(path)
                for ((index, line) in content.lineSequence().withIndex()) {
                    if (line.contains(query, ignoreCase = true)) {
                        yield("$path:${index + 1}: ${line.take(130)}")
                    }
                }
            }
        }
        return matches.take(8).joinToString("\n").take(900).ifEmpty { "No matches." }
    }

    fun readFile(path: String, firstLine: Int, lastLine: Int): String {
        require(firstLine in 1..MAX_FILE_BYTES && lastLine >= firstLine && lastLine - firstLine < MAX_READ_LINES) {
            "Request 1–$MAX_READ_LINES lines using inclusive, one-based line numbers."
        }
        val text = file(path)
        val lines = text.lineSequence().drop(firstLine - 1).take(lastLine - firstLine + 1)
            .mapIndexed { index, line -> "${firstLine + index}: $line" }
        return lines.joinToString("\n").take(1000).ifEmpty { "No lines in that range." }
    }

    internal fun file(path: String): String =
        files[path] ?: throw IllegalArgumentException("Path is unavailable in this snapshot.")

    companion object {
        const val MAX_ARCHIVE_BYTES = 32 * 1024 * 1024
        internal const val MAX_READ_LINES = 60
        private const val MAX_EXPANDED_BYTES = 64 * 1024 * 1024
        private const val MAX_FILE_BYTES = 256 * 1024
        private const val MAX_ENTRIES = 4000
        private val commitId = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

        fun load(file: File): Snapshot {
            require(file.length() in 1..MAX_ARCHIVE_BYTES.toLong()) { "Use a ZIP up to 32 MiB." }
            return ZipFile(file).use { zip ->
                val commit = zip.comment.orEmpty().trim()
                require(commitId.matches(commit)) { "Export a commit using git archive before importing." }
                require(zip.size() <= MAX_ENTRIES) { "Snapshot exceeds 4,000 archive entries." }
                val paths = mutableSetOf<String>()
                val contents = sortedMapOf<String, String>()
                var expanded = 0L
                for (entry in zip.entries()) {
                    val path = entry.name.removeSuffix("/")
                    require(safePath(path) && paths.add(path)) { "Archive contains an unsafe or duplicate path." }
                    require(entry.size in 0..(MAX_EXPANDED_BYTES - expanded)) {
                        "Snapshot exceeds 64 MiB uncompressed."
                    }
                    expanded += entry.size
                    if (entry.isDirectory || entry.size > MAX_FILE_BYTES) continue
                    val bytes = zip.getInputStream(entry).use { stream ->
                        val buffer = ByteArray(entry.size.toInt() + 1)
                        var count = 0
                        while (count < buffer.size) {
                            val size = stream.read(buffer, count, buffer.size - count)
                            if (size < 0) break
                            count += size
                        }
                        require(count.toLong() == entry.size) { "Archive entry size does not match its contents." }
                        buffer.copyOf(count)
                    }
                    if (bytes.any { it == 0.toByte() }) continue
                    try {
                        contents[path] = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
                    } catch (_: CharacterCodingException) {
                        // Files with other encodings cannot safely be edited as UTF-8.
                    }
                }
                require(contents.isNotEmpty()) { "The snapshot contains no supported text files." }
                Snapshot(commit, contents)
            }
        }

        private fun safePath(path: String): Boolean =
            path.length in 1..512 && '\\' !in path && ':' !in path && path.none { it.isISOControl() } &&
                path.split('/').none { it.isEmpty() || it == "." || it == ".." || it.equals(".git", true) }
    }
}
