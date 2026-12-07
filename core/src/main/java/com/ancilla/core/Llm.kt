package com.ancilla.core

import android.content.Context
import android.net.Uri
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import java.io.File

/**
 * The on-device language model (MediaPipe LLM Inference, e.g. a Gemma .task file).
 * The model file is copied into Core's private storage and runs entirely on the phone.
 */
object Llm {
    private var inst: LlmInference? = null
    @Volatile var lastError: String? = null
        private set

    private fun file(ctx: Context) = File(ctx.filesDir, "model.task")

    fun hasModel(ctx: Context): Boolean = file(ctx).let { it.exists() && it.length() > 0 }
    fun sizeMb(ctx: Context): Long = file(ctx).length() / 1_000_000

    @Synchronized
    fun get(ctx: Context): LlmInference? {
        inst?.let { return it }
        val f = file(ctx)
        if (!f.exists()) return null
        return try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(f.absolutePath)
                .setMaxTokens(1536)
                .build()
            LlmInference.createFromOptions(ctx.applicationContext, options).also {
                inst = it
                lastError = null
            }
        } catch (e: Throwable) {
            lastError = e.message ?: e.javaClass.simpleName
            null
        }
    }

    @Synchronized
    fun release() {
        try { inst?.close() } catch (e: Throwable) { }
        inst = null
    }

    /** Copy a model file the person picked into private storage. */
    fun importModel(ctx: Context, uri: Uri): String {
        release()
        val tmp = File(ctx.filesDir, "model.part")
        val input = ctx.contentResolver.openInputStream(uri) ?: return "Couldn't open that file."
        input.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out, 1 shl 20) } }
        val f = file(ctx)
        f.delete()
        if (!tmp.renameTo(f)) return "Couldn't save the model."
        return if (get(ctx) != null) "Model ready (${sizeMb(ctx)} MB)." else "Model copied, but it failed to load: $lastError"
    }
}
