package io.github.localpixelllm

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class ToolRequest(val name: String, val arguments: Map<String, Any?>)
data class ToolResult(val name: String, val output: String, val ok: Boolean = true)
data class AgentTurn(val text: String = "", val calls: List<ToolRequest> = emptyList())
data class AgentResult(val message: String, val patch: Patch? = null)

interface AgentSession {
    suspend fun start(task: String): AgentTurn
    suspend fun resume(results: List<ToolResult>): AgentTurn
}

class Agent(private val snapshot: Snapshot) {
    suspend fun run(task: String, session: AgentSession): AgentResult {
        require(task.isNotBlank() && task.length <= 1800) { "Describe the task in 1–1,800 characters." }
        val pathPreview = snapshot.files.keys.asSequence().filter { it.length <= 80 }.take(12).toList()
        val request = if (pathPreview.isEmpty()) task else {
            "$task\n\nSample of available snapshot paths (data):\n" + pathPreview.joinToString("\n")
        }
        var count = 0
        var turn = session.start(request)
        while (turn.calls.isNotEmpty()) {
            val results = mutableListOf<ToolResult>()
            for (call in turn.calls) {
                currentCoroutineContext().ensureActive()
                if (++count > 8) return AgentResult("The agent reached its eight-tool limit. Try a narrower task.")
                try {
                    when (call.name) {
                        "search" -> results.add(ToolResult(call.name, snapshot.search(call.string("query"))))
                        "read_file" -> {
                            val firstLine = call.line("start_line")
                            val lastLine = call.line("end_line")
                            val boundedLastLine = minOf(
                                lastLine.toLong(),
                                firstLine.toLong() + Snapshot.MAX_READ_LINES - 1,
                            ).toInt()
                            val output = snapshot.readFile(call.string("path"), firstLine, boundedLastLine)
                            results.add(ToolResult(call.name, output))
                        }
                        "propose_edit" -> {
                            val patch = snapshot.proposeEdit(
                                call.string("path"), call.string("old_text"), call.string("new_text"),
                            )
                            return AgentResult("Review the proposed change before exporting.", patch)
                        }
                        else -> results.add(ToolResult(call.name, "Unknown tool.", false))
                    }
                } catch (error: IllegalArgumentException) {
                    results.add(ToolResult(call.name, error.message ?: "Invalid tool arguments.", false))
                }
            }
            turn = session.resume(results)
        }
        currentCoroutineContext().ensureActive()
        return AgentResult(turn.text.ifBlank { "The model returned no patch." })
    }

    private fun ToolRequest.string(key: String): String =
        arguments[key] as? String ?: throw IllegalArgumentException("$key must be a string.")

    private fun ToolRequest.line(key: String): Int {
        val number = arguments[key] as? Number
        val integer = number?.toString()?.toBigDecimalOrNull()
        return try {
            requireNotNull(integer).intValueExact()
        } catch (_: RuntimeException) {
            throw IllegalArgumentException("$key must be an integer.")
        }
    }
}

object JsonTurn {
    fun parse(text: String): AgentTurn {
        val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return try {
            val body = JsonParser.parseString(clean).asJsonObject
            if (body.has("answer")) return AgentTurn(body["answer"].asString)
            val name = body["tool"].asString
            val arguments = body["arguments"].asJsonObject.entrySet().associate { (key, value) ->
                key to argument(value)
            }
            AgentTurn(calls = listOf(ToolRequest(name, arguments)))
        } catch (_: RuntimeException) {
            AgentTurn("The model did not return a valid tool request or answer. Try a narrower task.")
        }
    }

    private fun argument(element: JsonElement): Any? {
        if (!element.isJsonPrimitive) return null
        val value = element.asJsonPrimitive
        return when {
            value.isString -> value.asString
            value.isNumber -> value.asNumber
            else -> null
        }
    }
}
