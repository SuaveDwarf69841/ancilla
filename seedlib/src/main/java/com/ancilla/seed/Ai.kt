package com.ancilla.seed

import android.content.Context
import android.net.Uri
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * Leaf's on-phone AI, through Google's LiteRT-LM engine.
 *
 *  - The thinking model (Gemma 4 E4B or E2B, a .litertlm file) answers, plans and reads photos.
 *  - The meaning model (EmbeddingGemma, a .litertlm file) turns text into numbers so Memory can
 *    link things that mean the same even when they share no words.
 *
 * Both files are copied into Leaf's private storage once and run entirely on the phone.
 * Every part shares this one engine, so the model is only loaded once. The models take gigabytes
 * of memory, so they are put away again when nobody has used them for a while (see [resting]).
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

    @Volatile private var engine: Engine? = null
    @Volatile private var embedder: EmbeddingEngine? = null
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
        val ok = using {
            when (kind) {
                EMBED -> embedEngine(ctx) != null
                else -> chatEngine(ctx, kind) != null
            }
        }
        return if (ok) "Model ready (${sizeMb(ctx, kind)} MB, $backendUsed)." else "Model copied, but it failed to load: $lastError"
    }

    fun release(kind: String? = null) {
        if (kind == null || kind == CHAT || kind == TRAINED) synchronized(chatLock) {
            dropKept()
            try { engine?.close() } catch (e: Throwable) { }
            engine = null
            loadedKind = null
        }
        if (kind == null || kind == EMBED) synchronized(embedLock) {
            try { embedder?.close() } catch (e: Throwable) { }
            embedder = null
        }
    }

    // ------------------------------------------------------------------ loading only while needed

    private const val HOLD_ON_SCREEN_MS = 3 * 60_000L
    private const val HOLD_AWAY_MS = 30_000L
    private val keeper by lazy { Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "leaf-models").apply { isDaemon = true } } }
    private val busy = AtomicInteger()
    @Volatile private var lastUse = 0L
    @Volatile private var onScreen = false
    @Volatile private var talking = false

    /** Runs [block] as a use of the models: they stay loaded during it and for a while after. */
    private inline fun <T> using(block: () -> T): T {
        busy.incrementAndGet()
        try { return block() } finally {
            lastUse = android.os.SystemClock.elapsedRealtime()
            busy.decrementAndGet()
            checkLater()
        }
    }

    private fun hold() = if (onScreen || talking) HOLD_ON_SCREEN_MS else HOLD_AWAY_MS
    private var check: ScheduledFuture<*>? = null
    @Synchronized private fun checkLater() {
        check?.cancel(false)
        check = keeper.schedule({ resting() }, hold() + 500, TimeUnit.MILLISECONDS)
    }

    /** Puts the models away if nothing has used them for a while. */
    private fun resting() {
        if (busy.get() > 0 || (engine == null && embedder == null)) return
        if (android.os.SystemClock.elapsedRealtime() - lastUse >= hold()) release() else checkLater()
    }

    /** The app says whether any of Leaf's screens are showing. Away from Leaf, the models are put away sooner. */
    fun setOnScreen(on: Boolean) {
        onScreen = on
        if (!on && (engine != null || embedder != null)) checkLater()
    }

    /** A hands-free conversation can go on with the screen off, so the models stay ready for it as if Leaf were showing. */
    fun setTalking(on: Boolean) {
        talking = on
        if (!on && (engine != null || embedder != null)) checkLater()
    }

    /** Android is about to set Leaf aside or wants memory back: put the models away now, unless they're working. */
    fun giveBackMemory() { keeper.execute { if (busy.get() == 0) release() } }

    /** Load the models ahead of a question you're about to ask, so the wait happens while you type or talk. */
    fun warm(ctx: Context) {
        val app = ctx.applicationContext
        if (engine != null || !canThink(app)) return
        keeper.execute { using { if (canEmbed(app)) embedEngine(app); chatEngine(app) } }
    }

    // ------------------------------------------------------------------ thinking

    private fun chatEngine(ctx: Context, kind: String = textKind(ctx)): Engine? = synchronized(chatLock) {
        if (engine != null && loadedKind == kind) return engine
        dropKept()
        if (engine != null) { try { engine?.close() } catch (e: Throwable) { }; engine = null; loadedKind = null }
        val f = file(ctx, kind)
        if (!f.exists()) return null
        quietLog()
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

    /** The engine writes to the phone's log as it works. Only real errors belong there, never what you asked. */
    private fun quietLog() { try { Engine.setNativeMinLogSeverity(LogSeverity.ERROR) } catch (e: Throwable) { } }

    fun canThink(ctx: Context): Boolean = has(ctx, CHAT) || has(ctx, TRAINED)
    fun canSee(): Boolean = backendUsed.contains("vision")

    /**
     * One self-contained exchange: a system instruction, a prompt, and optionally a photo.
     * Returns null when no model is loaded or it fails (lastError says why).
     * If [keepIf] says yes to the reply, the exchange stays open for one [followUp].
     * [onText] gets the reply so far, each time the model adds to it.
     */
    fun generate(
        ctx: Context, system: String, prompt: String, imagePath: String? = null, temperature: Double = 0.7,
        keepIf: (String) -> Boolean = { false }, onText: ((String) -> Unit)? = null,
    ): String? {
        // Photos need the original vision model; text goes to the trained model when it's on.
        val kind = if (imagePath != null && has(ctx, CHAT)) CHAT else if (has(ctx, textKind(ctx))) textKind(ctx) else CHAT
        // Held from loading to answering, so the model can't be put away in between.
        using { synchronized(chatLock) {
            dropKept()
            val e = chatEngine(ctx, kind) ?: return null
            return try {
                val config = ConversationConfig(
                    systemInstruction = Contents.of(system),
                    // 0 means the single likeliest word every time, which is how a choice should be made.
                    samplerConfig = if (temperature <= 0.0) SamplerConfig(topK = 1, topP = 1.0, temperature = 1.0, seed = 0)
                        else SamplerConfig(topK = 40, topP = 0.95, temperature = temperature, seed = 0),
                )
                val conv = e.createConversation(config)
                var keep = false
                try {
                    val msg = if (imagePath != null && canSee()) {
                        Message.user(Contents.of(Content.ImageFile(imagePath), Content.Text(prompt)))
                    } else {
                        Message.user(prompt)
                    }
                    send(conv, msg, onText).trim().also { keep = keepIf(it) }
                } finally {
                    if (keep) kept = conv else conv.close()
                }
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
                null
            }
        } }
    }

    private var kept: Conversation? = null
    private fun dropKept() {
        try { kept?.close() } catch (e: Throwable) { }
        kept = null
    }

    /**
     * One more message in the exchange the last [generate] kept open. The model has already read everything
     * in it, so it only reads what's new. Null if something else used the model since; then ask in full.
     */
    fun followUp(message: String, onText: ((String) -> Unit)? = null): String? = using { synchronized(chatLock) {
        val c = kept ?: return null
        return try {
            send(c, Message.user(message), onText).trim().ifBlank { null }
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            null
        } finally { dropKept() }
    } }

    private fun send(c: Conversation, m: Message, onText: ((String) -> Unit)?): String {
        if (onText == null) return text(c.sendMessage(m))
        val sb = StringBuilder()
        runBlocking { c.sendMessageAsync(m).collect { sb.append(text(it)); onText(sb.toString()) } }
        return sb.toString()
    }

    private fun text(m: Message): String =
        m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

    // ------------------------------------------------------------------ meaning

    private fun embedEngine(ctx: Context): EmbeddingEngine? = synchronized(embedLock) {
        embedder?.let { return it }
        val f = file(ctx, EMBED)
        if (!f.exists()) return null
        quietLog()
        for ((label, backend) in listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU())) {
            try {
                val e = EmbeddingEngine(EmbeddingEngineConfig(
                    modelPath = f.absolutePath, backend = backend, cacheDir = ctx.applicationContext.cacheDir.absolutePath,
                ))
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
        using { synchronized(embedLock) {
            val e = embedEngine(ctx) ?: return null
            return try {
                normalize(e.computeEmbedding(listOf(InputData.Text(text.take(2000)))).embedding)
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
                null
            }
        } }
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
