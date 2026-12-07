package com.ancilla.seed

import android.content.Context
import android.net.Uri
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import kotlin.math.sqrt

/**
 * Leaf's on-phone AI, through Google's LiteRT-LM engine.
 *
 *  - The thinking model (Gemma 4 E4B or E2B, a .litertlm file) answers, plans and reads photos.
 *  - The meaning model (EmbeddingGemma, a .litertlm file) turns text into numbers so Memory can
 *    link things that mean the same even when they share no words.
 *
 * Both files are copied into Leaf's private storage once and run entirely on the phone.
 * Every part shares this one engine, so the model is only loaded once.
 */
object Ai {
    const val CHAT = "chat"
    const val EMBED = "embed"
    /** An optional fine-tuned text-only model. Photo questions still go to the CHAT model. */
    const val TRAINED = "trained"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("ai", Context.MODE_PRIVATE)
    fun useTrained(ctx: Context): Boolean = has(ctx, TRAINED) && prefs(ctx).getBoolean("useTrained", true)
    fun setUseTrained(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("useTrained", on).apply(); release(CHAT) }
    /** Which thinking file answers a text question right now. */
    fun textKind(ctx: Context): String = if (useTrained(ctx)) TRAINED else CHAT
    @Volatile private var loadedKind: String? = null

    @Volatile var lastError: String? = null
        private set
    @Volatile var backendUsed: String = ""
        private set

    private var engine: Engine? = null
    private var embedder: EmbeddingEngine? = null
    private val chatLock = Any()
    private val embedLock = Any()

    private fun file(ctx: Context, kind: String) = File(ctx.applicationContext.filesDir, "models/$kind.litertlm")

    fun has(ctx: Context, kind: String): Boolean = file(ctx, kind).let { it.exists() && it.length() > 0 }
    fun sizeMb(ctx: Context, kind: String): Long = file(ctx, kind).length() / 1_000_000

    /** Copy a model file the person picked (from Downloads, a USB stick…) into Leaf. */
    fun importModel(ctx: Context, kind: String, uri: Uri): String {
        release(kind)
        val dest = file(ctx, kind)
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "$kind.part")
        val input = ctx.contentResolver.openInputStream(uri) ?: return "Couldn't open that file."
        input.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out, 1 shl 20) } }
        dest.delete()
        if (!tmp.renameTo(dest)) return "Couldn't save the model."
        val ok = when (kind) {
            EMBED -> embedEngine(ctx) != null
            else -> chatEngine(ctx, kind) != null
        }
        return if (ok) "Model ready (${sizeMb(ctx, kind)} MB, $backendUsed)." else "Model copied, but it failed to load: $lastError"
    }

    fun release(kind: String? = null) {
        if (kind == null || kind == CHAT || kind == TRAINED) synchronized(chatLock) {
            try { engine?.close() } catch (e: Throwable) { }
            engine = null
            loadedKind = null
        }
        if (kind == null || kind == EMBED) synchronized(embedLock) {
            try { embedder?.close() } catch (e: Throwable) { }
            embedder = null
        }
    }

    // ------------------------------------------------------------------ thinking

    private fun chatEngine(ctx: Context, kind: String = textKind(ctx)): Engine? = synchronized(chatLock) {
        if (engine != null && loadedKind == kind) return engine
        if (engine != null) { try { engine?.close() } catch (e: Throwable) { }; engine = null; loadedKind = null }
        val f = file(ctx, kind)
        if (!f.exists()) return null
        val cache = ctx.applicationContext.cacheDir.absolutePath
        // Try the graphics chip with picture support first, then without pictures, then the CPU.
        val attempts = listOf(
            Triple("GPU + vision", Backend.GPU(), Backend.GPU() as Backend?),
            Triple("GPU", Backend.GPU(), null),
            Triple("CPU", Backend.CPU(), null),
        )
        for ((label, backend, vision) in attempts) {
            try {
                val cfg = EngineConfig(
                    modelPath = f.absolutePath,
                    backend = backend,
                    visionBackend = vision,
                    maxNumTokens = 4096,
                    cacheDir = cache,
                )
                val e = Engine(cfg)
                e.initialize()
                engine = e
                loadedKind = kind
                backendUsed = if (kind == TRAINED) "$label, trained" else label
                lastError = null
                return e
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
            }
        }
        null
    }

    fun canThink(ctx: Context): Boolean = has(ctx, CHAT) || has(ctx, TRAINED)
    fun canSee(): Boolean = backendUsed.contains("vision")

    /**
     * One self-contained exchange: a system instruction, a prompt, and optionally a photo.
     * Returns null when no model is loaded or it fails (lastError says why).
     */
    fun generate(ctx: Context, system: String, prompt: String, imagePath: String? = null, temperature: Double = 0.7): String? {
        // Photos need the original vision model; text goes to the trained model when it's on.
        val kind = if (imagePath != null && has(ctx, CHAT)) CHAT else if (has(ctx, textKind(ctx))) textKind(ctx) else CHAT
        val e = chatEngine(ctx, kind) ?: return null
        synchronized(chatLock) {
            return try {
                val config = ConversationConfig(
                    systemInstruction = Contents.of(system),
                    samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = temperature, seed = 0),
                )
                e.createConversation(config).use { conv ->
                    val msg = if (imagePath != null && canSee()) {
                        Message.user(Contents.of(Content.ImageFile(imagePath), Content.Text(prompt)))
                    } else {
                        Message.user(prompt)
                    }
                    text(conv.sendMessage(msg)).trim()
                }
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
                null
            }
        }
    }

    private fun text(m: Message): String =
        m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

    // ------------------------------------------------------------------ meaning

    private fun embedEngine(ctx: Context): EmbeddingEngine? = synchronized(embedLock) {
        embedder?.let { return it }
        val f = file(ctx, EMBED)
        if (!f.exists()) return null
        for ((label, backend) in listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU())) {
            try {
                val e = EmbeddingEngine(EmbeddingEngineConfig(modelPath = f.absolutePath, backend = backend))
                e.initialize()
                embedder = e
                lastError = null
                return e
            } catch (t: Throwable) {
                lastError = "meaning model on $label: " + (t.message ?: t.javaClass.simpleName)
            }
        }
        null
    }

    fun canEmbed(ctx: Context): Boolean = has(ctx, EMBED)

    /** A unit-length vector for the text, or null if no meaning model is loaded. */
    fun embed(ctx: Context, text: String): FloatArray? {
        val e = embedEngine(ctx) ?: return null
        synchronized(embedLock) {
            return try {
                normalize(e.computeEmbedding(listOf(InputData.Text(text.take(2000)))).embedding)
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
                null
            }
        }
    }

    fun normalize(v: FloatArray): FloatArray {
        var s = 0.0
        for (x in v) s += x * x
        val n = sqrt(s).toFloat()
        if (n == 0f) return v
        return FloatArray(v.size) { v[it] / n }
    }

    /** Cosine similarity of two unit vectors. */
    fun cosine(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size) return 0.0
        var s = 0.0
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    fun toBytes(v: FloatArray): ByteArray {
        val bb = java.nio.ByteBuffer.allocate(v.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (x in v) bb.putFloat(x)
        return bb.array()
    }

    fun fromBytes(b: ByteArray): FloatArray {
        val bb = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.size / 4) { bb.getFloat() }
    }
}
