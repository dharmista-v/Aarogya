package com.example.aarogya.llm

import android.util.JsonReader
import android.util.JsonToken
import java.io.File

/**
 * Streams Gemma's 20 MB `tokenizer.json` (added_tokens, then model.vocab, then model.merges) without
 * building a JSON tree, so the first load stays within the app's memory limit.
 */
object GemmaTokenizerJson {
    fun parse(file: File): GemmaTokenizer {
        val added = HashMap<String, Int>()
        val special = HashSet<Int>()
        val vocab = HashMap<String, Int>(300_000)
        var table: GemmaTokenizer.MergeTable? = null
        JsonReader(file.bufferedReader(bufferSize = 1 shl 16)).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "added_tokens" -> {
                        r.beginArray()
                        while (r.hasNext()) {
                            var content: String? = null; var id = -1; var isSpecial = false
                            r.beginObject()
                            while (r.hasNext()) when (r.nextName()) {
                                "content" -> content = r.nextString()
                                "id" -> id = r.nextInt()
                                "special" -> isSpecial = r.nextBoolean()
                                else -> r.skipValue()
                            }
                            r.endObject()
                            if (content != null && id >= 0) { added[content] = id; if (isSpecial) special += id }
                        }
                        r.endArray()
                    }
                    "model" -> {
                        r.beginObject()
                        while (r.hasNext()) when (r.nextName()) {
                            "vocab" -> {
                                r.beginObject()
                                while (r.hasNext()) vocab[r.nextName()] = r.nextInt()
                                r.endObject()
                            }
                            "merges" -> {
                                val t = GemmaTokenizer.MergeTable(600_000)
                                var rank = 0
                                r.beginArray()
                                while (r.hasNext()) {
                                    val a: String; val b: String
                                    if (r.peek() == JsonToken.BEGIN_ARRAY) {
                                        r.beginArray(); a = r.nextString(); b = r.nextString(); r.endArray()
                                    } else {
                                        val m = r.nextString(); val sp = m.indexOf(' ')
                                        a = m.substring(0, sp); b = m.substring(sp + 1)
                                    }
                                    val ia = vocab[a]; val ib = vocab[b]; val im = vocab[a + b]
                                    if (ia != null && ib != null && im != null) t.put(ia, ib, rank, im)
                                    rank++
                                }
                                r.endArray()
                                table = t
                            }
                            else -> r.skipValue()
                        }
                        r.endObject()
                    }
                    else -> r.skipValue()
                }
            }
            r.endObject()
        }
        val size = maxOf(vocab.values.maxOrNull() ?: 0, added.values.maxOrNull() ?: 0) + 1
        val tokens = Array(size) { "" }
        vocab.forEach { (t, id) -> tokens[id] = t }
        added.forEach { (t, id) -> tokens[id] = t }
        return GemmaTokenizer(tokens, table ?: error("tokenizer.json has no merges"), added, special)
    }
}
