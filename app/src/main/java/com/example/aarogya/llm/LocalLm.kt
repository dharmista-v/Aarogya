package com.example.aarogya.llm

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Minimal greedy-decoding runner for on-device chat models exported in the transformers.js layout
 * (input_ids / attention_mask / [position_ids] / past_key_values.N.{key,value} -> logits / present.N.*).
 * Layer and head counts are read from the model, so SmolLM2 135M/360M and Gemma 3 270M/1B all work;
 * [family] picks the tokenizer, chat template and stop tokens.
 */
class LocalLm(modelFile: File, tokenizerFile: File, private val family: LmFamily) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { opts ->
        opts.setIntraOpNumThreads(maxOf(1, minOf(4, Runtime.getRuntime().availableProcessors())))
        opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        env.createSession(modelFile.absolutePath, opts)
    }
    val tokenizer: TextTokenizer = when (family) {
        LmFamily.SMOLLM -> BpeTokenizer.load(tokenizerFile)
        LmFamily.GEMMA -> GemmaTokenizer.load(tokenizerFile, File(tokenizerFile.parentFile, "tokenizer.bin"))
    }

    private val numLayers: Int
    private val kvHeads: Long
    private val headDim: Long
    private val hasPositionIds = "position_ids" in session.inputNames
    private val eosIds: Set<Int> = when (family) {
        LmFamily.SMOLLM -> setOfNotNull(tokenizer.tokenId("<|im_end|>"), tokenizer.tokenId("<|endoftext|>"))
        LmFamily.GEMMA -> setOfNotNull(tokenizer.tokenId("<end_of_turn>"), tokenizer.tokenId("<eos>"))
    }
    /**
     * Prompt tokens per forward pass. The graph returns logits for every input position, and Gemma's
     * vocabulary is 262k tokens: a 400-token prompt in one pass would need ~400 MB just for logits.
     */
    private val prefillChunk = if (family == LmFamily.GEMMA) 32 else Int.MAX_VALUE

    init {
        val keyInputs = session.inputInfo.filterKeys { it.startsWith("past_key_values.") && it.endsWith(".key") }
        numLayers = keyInputs.size
        val shape = (keyInputs.values.first().info as ai.onnxruntime.TensorInfo).shape
        kvHeads = shape[1]
        headDim = shape[3]
    }

    /** Chat prompt in the model's own template. Gemma has no system role, so the system text leads the first user turn. */
    fun chatPrompt(system: String, turns: List<Pair<String, String>>, user: String): String = when (family) {
        LmFamily.SMOLLM -> buildString {
            append("<|im_start|>system\n").append(system).append("<|im_end|>\n")
            for ((u, a) in turns) {
                append("<|im_start|>user\n").append(u).append("<|im_end|>\n")
                append("<|im_start|>assistant\n").append(a).append("<|im_end|>\n")
            }
            append("<|im_start|>user\n").append(user).append("<|im_end|>\n<|im_start|>assistant\n")
        }
        LmFamily.GEMMA -> gemmaPrompt(system, turns, user)
    }

    /**
     * Greedy decode. [shouldStop] sees the text so far after every token (callers use it to stream,
     * cancel, or stop on a blank line). [repetitionPenalty] > 1 discourages loops in longer answers.
     */
    fun generate(
        prompt: String,
        maxNewTokens: Int = 96,
        repetitionPenalty: Float = 1f,
        shouldStop: (String) -> Boolean = { false },
    ): String {
        val promptIds = tokenizer.encode(prompt)
        val generated = ArrayList<Int>()
        var past: Map<String, OnnxTensor> = emptyPast()
        var lastResult: OrtSession.Result? = null
        var pos = 0L
        // Feeds [ids] at the current position, keeps the new cache, and returns the next token.
        fun step(ids: IntArray): Int {
            val n = ids.size
            val inputs = HashMap<String, OnnxTensor>(past)
            inputs["input_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n) { ids[it].toLong() }), longArrayOf(1, n.toLong()))
            inputs["attention_mask"] = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray((pos + n).toInt()) { 1L }), longArrayOf(1, pos + n))
            if (hasPositionIds) inputs["position_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n) { pos + it }), longArrayOf(1, n.toLong()))
            val result = try { session.run(inputs) } finally {
                inputs["input_ids"]!!.close(); inputs["attention_mask"]!!.close(); inputs["position_ids"]?.close()
            }
            if (lastResult == null) past.values.forEach { it.close() } // the initial empty tensors
            lastResult?.close()
            lastResult = result
            val next = argmaxLast(result.get("logits").get() as OnnxTensor, n, generated, repetitionPenalty)
            pos += n
            past = (0 until numLayers).flatMap { i ->
                listOf(
                    "past_key_values.$i.key" to result.get("present.$i.key").get() as OnnxTensor,
                    "past_key_values.$i.value" to result.get("present.$i.value").get() as OnnxTensor,
                )
            }.toMap()
            return next
        }
        try {
            var next = -1
            var start = 0
            while (start < promptIds.size) {
                val end = minOf(promptIds.size, start + prefillChunk)
                next = step(promptIds.copyOfRange(start, end))
                start = end
            }
            repeat(maxNewTokens) {
                if (next in eosIds) return tokenizer.decode(generated.toIntArray())
                generated += next
                val text = tokenizer.decode(generated.toIntArray())
                if (shouldStop(text) || generated.size >= maxNewTokens) return text
                next = step(intArrayOf(next))
            }
        } finally {
            if (lastResult == null) past.values.forEach { it.close() }
            lastResult?.close()
        }
        return tokenizer.decode(generated.toIntArray())
    }

    private fun emptyPast(): Map<String, OnnxTensor> = (0 until numLayers).flatMap { i ->
        listOf("key", "value").map { kind ->
            "past_key_values.$i.$kind" to OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(1, kvHeads, 0, headDim))
        }
    }.toMap()

    private fun argmaxLast(logits: OnnxTensor, seqLen: Int, generated: List<Int>, penalty: Float): Int {
        val seen = if (penalty != 1f) generated.toHashSet() else emptySet()
        val buf = logits.floatBuffer
        val vocab = (logits.info.shape[2]).toInt()
        val offset = (seqLen - 1) * vocab
        var best = 0
        var bestVal = Float.NEGATIVE_INFINITY
        for (v in 0 until vocab) {
            var x = buf.get(offset + v)
            if (v in seen) x = if (x > 0) x / penalty else x * penalty
            if (x > bestVal) { bestVal = x; best = v }
        }
        return best
    }

    override fun close() {
        session.close()
    }

    companion object {
        /** Gemma 3 chat template: `<bos>`, user/model turns, and the system text folded into the first user turn. */
        fun gemmaPrompt(system: String, turns: List<Pair<String, String>>, user: String): String = buildString {
            append("<bos>")
            val all = turns + (user to null)
            all.forEachIndexed { i, (u, a) ->
                append("<start_of_turn>user\n")
                if (i == 0 && system.isNotBlank()) append(system).append("\n\n")
                append(u).append("<end_of_turn>\n<start_of_turn>model\n")
                if (a != null) append(a).append("<end_of_turn>\n")
            }
        }
    }
}
