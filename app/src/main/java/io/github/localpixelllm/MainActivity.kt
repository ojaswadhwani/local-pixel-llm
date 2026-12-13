package io.github.localpixelllm

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.InputFilter
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val modelFile get() = File(filesDir, "gemma-tensor-g5.litertlm")
    private val repoFile get() = File(filesDir, "repo.zip")
    private var job: Job? = null
    private var snapshot: Snapshot? = null
    private var patch: Patch? = null
    private var nativeTools: Boolean? = null
    private lateinit var status: TextView
    private lateinit var modelStatus: TextView
    private lateinit var repoStatus: TextView
    private lateinit var task: EditText
    private lateinit var diff: TextView
    private lateinit var setupModel: Button
    private lateinit var testModel: Button
    private lateinit var setupRepo: Button
    private lateinit var runAgent: Button
    private lateinit var cancelRun: Button
    private lateinit var exportPatch: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (18 * resources.displayMetrics.density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            isFillViewport = true
            addView(layout)
            setOnApplyWindowInsetsListener { view, insets ->
                @Suppress("DEPRECATION")
                view.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom,
                )
                insets
            }
        }
        setContentView(scroll)
        layout.addView(TextView(this).apply {
            text = "Local Pixel Coding Agent"
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
        })
        modelStatus = layout.label()
        setupModel = layout.button("Import Gemma model") { pickFile(IMPORT_MODEL) }
        testModel = layout.button("Test TPU and tools") { testTpu() }
        repoStatus = layout.label()
        setupRepo = layout.button("Import Git snapshot") { pickFile(IMPORT_REPO) }
        task = EditText(this).apply {
            hint = "Describe the change or paste a test failure"
            minLines = 3
            filters = arrayOf(InputFilter.LengthFilter(1800))
        }
        layout.addView(task)
        runAgent = layout.button("Propose patch") { runAgent() }
        cancelRun = layout.button("Cancel") { job?.cancel() }
        status = layout.label()
        diff = layout.label().apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        exportPatch = layout.button("Export patch") {
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = MimeTypeMap.getSingleton().getMimeTypeFromExtension("patch") ?: "application/octet-stream"
                    putExtra(Intent.EXTRA_TITLE, "change.patch")
                },
                EXPORT_PATCH,
            )
        }
        refresh()
        if (repoFile.isFile) runJob("Loading saved snapshot…") {
            snapshot = withContext(Dispatchers.IO) { Snapshot.load(repoFile) }
            status.text = ""
        }
    }

    private fun LinearLayout.label(): TextView = TextView(this@MainActivity).also { addView(it) }

    private fun LinearLayout.button(title: String, action: () -> Unit): Button =
        Button(this@MainActivity).apply {
            text = title
            isAllCaps = false
            setOnClickListener { action() }
        }.also { addView(it) }

    private fun pickFile(request: Int) {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            },
            request,
        )
    }

    @Deprecated("Uses the platform document picker without an AndroidX activity dependency.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            IMPORT_MODEL -> runJob("Copying the Gemma model…") {
                importFile(uri, modelFile, 6L * 1024 * 1024 * 1024) { file ->
                    require(file.length() >= 1024L * 1024 * 1024) { "Select the Gemma E2B Tensor G5 model bundle." }
                }
                nativeTools = null
                patch = null
                status.text = "Model imported. Run the TPU and tools test."
            }
            IMPORT_REPO -> runJob("Indexing Git snapshot…") {
                snapshot = importFile(uri, repoFile, Snapshot.MAX_ARCHIVE_BYTES.toLong()) { Snapshot.load(it) }
                patch = null
                status.text = "Git snapshot ready."
            }
            EXPORT_PATCH -> patch?.let { pending ->
                runJob("Saving patch…") {
                    withContext(Dispatchers.IO) {
                        val out = contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the patch file.")
                        out.use { it.write(pending.diff.toByteArray(Charsets.UTF_8)) }
                    }
                    status.text = "Patch exported."
                }
            }
        }
    }

    private suspend fun <T> importFile(uri: Uri, destination: File, limit: Long, validate: (File) -> T): T =
        withContext(Dispatchers.IO) {
            val staged = File.createTempFile("import-", ".part", filesDir)
            try {
                val input = contentResolver.openInputStream(uri) ?: error("Could not open the selected file.")
                input.use {
                    staged.outputStream().buffered().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        var size = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = it.read(buffer)
                            if (count < 0) break
                            size += count
                            require(size <= limit) { "The selected file exceeds the import size limit." }
                            output.write(buffer, 0, count)
                        }
                    }
                }
                val result = validate(staged)
                currentCoroutineContext().ensureActive()
                check(staged.renameTo(destination)) { "Could not save the imported file." }
                result
            } finally {
                staged.delete()
            }
        }

    private fun testTpu() = runJob("Testing Gemma on the Tensor G5 TPU…") {
        nativeTools = null
        nativeTools = withContext(Dispatchers.IO) {
            withTimeout(120_000) { withPixelModel { it.probe() } }
        }
        status.text = "TPU generation and tool round trip passed."
    }

    private fun runAgent() {
        val repo = snapshot ?: return
        val request = task.text.toString().trim()
        if (request.isBlank()) {
            task.error = "Describe the change first."
            return
        }
        val useNativeTools = nativeTools ?: return
        patch = null
        runJob("Searching the snapshot and proposing a change…") {
            val started = SystemClock.elapsedRealtime()
            var first = 0L
            val result = withContext(Dispatchers.IO) {
                withTimeout(120_000) {
                    withPixelModel { model ->
                        model.openSession(useNativeTools) {
                            first = SystemClock.elapsedRealtime() - started
                        }.use { session -> Agent(repo).run(request, session) }
                    }
                }
            }
            val elapsed = SystemClock.elapsedRealtime() - started
            patch = result.patch
            status.text = "${result.message}\nTensor G5 TPU · first output ${seconds(first)} · total ${seconds(elapsed)}"
        }
    }

    private suspend fun <T> withPixelModel(block: suspend (PixelModel) -> T): T =
        PixelModel(modelFile, applicationInfo.nativeLibraryDir, cacheDir).use { model ->
            model.initialize()
            block(model)
        }

    private fun runJob(message: String, block: suspend () -> Unit) {
        if (job?.isActive == true) return
        status.text = message
        val next = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                block()
            } catch (_: TimeoutCancellationException) {
                status.text = "The model timed out. Try a narrower task or test the TPU again."
            } catch (error: CancellationException) {
                status.text = "Cancelled."
                throw error
            } catch (error: Exception) {
                status.text = error.message ?: "The operation failed."
            } catch (error: LinkageError) {
                status.text = "Could not load the Tensor G5 runtime: ${error.message.orEmpty()}"
            } finally {
                job = null
                refresh()
            }
        }
        job = next
        refresh()
        next.start()
    }

    private fun refresh() {
        val working = job != null
        val toolMode = nativeTools
        modelStatus.text = when {
            toolMode == true -> "Tensor G5 TPU verified · native tool calling"
            toolMode == false -> "Tensor G5 TPU verified · JSON tool calling"
            modelFile.isFile -> "Gemma model imported · TPU test pending"
            else -> "Import the Gemma 4 E2B Tensor G5 bundle to get started."
        }
        repoStatus.text = snapshot?.let { "${it.fileCount} files · Git ${it.baseCommit.take(12)}" }
            ?: "Import a ZIP created with git archive."
        val pending = patch
        diff.text = pending?.let { "Base ${it.baseCommit}\n\n${it.diff}" }.orEmpty()
        setupModel.isEnabled = !working
        testModel.isEnabled = !working && modelFile.isFile
        setupRepo.isEnabled = !working
        runAgent.isEnabled = !working && snapshot != null && toolMode != null
        exportPatch.isEnabled = !working && pending != null
        exportPatch.visibility = if (pending == null) View.GONE else View.VISIBLE
        cancelRun.visibility = if (working) View.VISIBLE else View.GONE
    }

    private fun seconds(ms: Long): String =
        if (ms == 0L) "—" else String.format(Locale.ROOT, "%.2f s", ms / 1000.0)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val IMPORT_MODEL = 101
        private const val IMPORT_REPO = 102
        private const val EXPORT_PATCH = 103
    }
}
