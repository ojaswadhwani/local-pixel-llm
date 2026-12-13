package io.github.localpixelllm

import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentTest {
    @get:Rule val temporary = TemporaryFolder()
    private val commit = "a".repeat(40)

    @Test fun importsSnapshotAndReadsLines() {
        val repo = archive("src/example.py" to "one\nTWO\nthree\n", "assets/logo" to "\u0000")
        assertEquals(commit, repo.baseCommit)
        assertEquals(1, repo.fileCount)
        assertEquals("src/example.py:2: TWO", repo.search("two"))
        assertEquals("2: TWO\n3: three", repo.readFile("src/example.py", 2, 3))
    }

    @Test fun rejectsUnsafeAndDuplicatePaths() {
        for (path in listOf("../outside", "/absolute", "a/../b", ".git/config", "a\\b")) {
            assertThrows(IllegalArgumentException::class.java) { archive(path to "data") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            archive("directory/" to "", "directory" to "file")
        }
    }

    @Test fun safePatchAppliesToGit() {
        val original = "def slug(value):\n    return value.lower()"
        val replacement = "def slug(value):\n    return value.lower().strip()"
        val path = "source file.py"
        val repo = archive(path to original)
        val patch = repo.proposeEdit(path, "return value.lower()", "return value.lower().strip()")
        val workingTree = temporary.newFolder()
        val source = workingTree.resolve(path)
        source.writeText(original)
        workingTree.resolve("change.patch").writeText(patch.diff)
        runGit(workingTree, "init", "--quiet")
        runGit(workingTree, "apply", "--check", "change.patch")
        runGit(workingTree, "apply", "change.patch")
        assertEquals(replacement, source.readText())
    }

    @Test fun referencePatchMakesBothFixtureTestsPass() {
        val fixture = java.io.File("../fixtures/slug")
        val workingTree = temporary.newFolder()
        for (name in listOf("slug.py", "test_slug.py")) {
            fixture.resolve(name).copyTo(workingTree.resolve(name))
        }
        val source = workingTree.resolve("slug.py").readText()
        val repo = archive("slug.py" to source)
        val patch = repo.proposeEdit("slug.py", "value.lower().split(\" \")", "value.lower().split()")
        workingTree.resolve("change.patch").writeText(patch.diff)
        runGit(workingTree, "init", "--quiet")
        runGit(workingTree, "apply", "--check", "change.patch")
        runGit(workingTree, "apply", "change.patch")
        val process = ProcessBuilder("python3", "-m", "unittest", "-v")
            .directory(workingTree).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        assertEquals(output, 0, process.waitFor())
    }

    @Test fun ambiguousOrMissingEditIsRejected() {
        val repo = archive("source" to "abcabc")
        assertThrows(IllegalArgumentException::class.java) { repo.proposeEdit("source", "abc", "x") }
        assertThrows(IllegalArgumentException::class.java) { repo.proposeEdit("source", "missing", "x") }
        assertThrows(IllegalArgumentException::class.java) { repo.proposeEdit("../source", "abc", "x") }
    }

    @Test fun agentValidatesToolArgumentsAndReturnsPatch() = runBlocking {
        val repo = archive("source" to "bug\n")
        val agent = Agent(repo)
        val session = Script(
            turn("read_file", "path" to "source", "start_line" to 1.5, "end_line" to 3),
            turn("search", "query" to "bug"),
            turn("read_file", "path" to "source", "start_line" to 1, "end_line" to 100),
            turn("propose_edit", "path" to "source", "old_text" to "bug", "new_text" to "fix"),
        )
        val result = agent.run("Fix the bug", session)
        assertFalse(session.results[0].ok)
        assertEquals("source:1: bug", session.results[1].output)
        assertEquals(ToolResult("read_file", "1: bug\n2: "), session.results[2])
        assertEquals("source", result.patch?.path)
        assertTrue(result.patch!!.diff.contains("+fix"))
    }

    @Test fun capsToolExecutionsAndPropagatesCancellation() = runBlocking {
        val agent = Agent(archive("source" to "hello"))
        val search = turn("search", "query" to "hello")
        val looping = Script(*Array(9) { search })
        assertTrue(agent.run("test", looping).message.contains("eight-tool limit"))
        assertEquals(8, looping.results.size)
        val cancelled = object : AgentSession {
            override suspend fun start(task: String): AgentTurn = throw CancellationException("cancelled")
            override suspend fun resume(results: List<ToolResult>): AgentTurn = error("Unexpected turn")
        }
        try {
            agent.run("test", cancelled)
            fail("Cancellation should propagate")
        } catch (_: CancellationException) {
            // Expected.
        }
    }

    @Test fun decodesJsonFallbackWithoutExecutingInvalidOutput() {
        assertEquals(
            ToolRequest("search", mapOf("query" to "example")),
            JsonTurn.parse("""{"tool":"search","arguments":{"query":"example"}}""").calls.single(),
        )
        assertTrue(JsonTurn.parse("""{"tool":"search","arguments":[]}""").calls.isEmpty())
        assertEquals("finished", JsonTurn.parse("""{"answer":"finished"}""").text)
    }

    private fun archive(vararg files: Pair<String, String>): Snapshot {
        val file = Files.createTempFile(temporary.root.toPath(), "repo-", ".zip").toFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.setComment(commit)
            for ((path, data) in files) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(data.toByteArray())
                zip.closeEntry()
            }
        }
        return Snapshot.load(file)
    }

    private fun runGit(tree: java.io.File, vararg arguments: String) {
        val process = ProcessBuilder(listOf("git") + arguments.toList())
            .directory(tree).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        assertEquals(output, 0, process.waitFor())
    }

    private fun turn(name: String, vararg arguments: Pair<String, Any?>) =
        AgentTurn(calls = listOf(ToolRequest(name, arguments.toMap())))

    private class Script(vararg turns: AgentTurn) : AgentSession {
        private val script = turns.iterator()
        val results = mutableListOf<ToolResult>()

        override suspend fun start(task: String) = script.next()
        override suspend fun resume(results: List<ToolResult>): AgentTurn {
            this.results += results
            return script.next()
        }
    }
}
