package com.example.aarogya.llm

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.PriorityQueue

/** What the on-device runner needs from a tokenizer. */
interface TextTokenizer {
    fun encode(text: String): IntArray
    fun decode(ids: IntArray): String
    fun tokenId(token: String): Int?
}

/**
 * Gemma 3's tokenizer (`tokenizer.json`: SentencePiece-style BPE). Spaces become "▁", there is no
 * pre-tokenizer (the whole text between added tokens is one BPE word), characters missing from the
 * vocabulary fall back to `<0xNN>` byte tokens, and added tokens (`<start_of_turn>`, "\n", …) are
 * matched on the raw text first, longest match wins.
 *
 * The JSON is 20 MB, so it's read once with a streaming parser ([GemmaTokenizerJson]) and cached in
 * a compact binary file next to it. Merges live in a primitive hash table (500k+ of them).
 */
class GemmaTokenizer(
    private val tokens: Array<String>,
    /** (leftId, rightId) -> rank and merged id. */
    private val merges: MergeTable,
    private val added: Map<String, Int>,
    private val specialIds: Set<Int>,
) : TextTokenizer {
    private val singleChar: Map<String, Int> = HashMap<String, Int>().also { m ->
        tokens.forEachIndexed { id, t -> if (t.codePointCount(0, t.length) == 1 && t !in m) m[t] = id }
    }
    private val byteIds = IntArray(256) { -1 }.also { arr ->
        tokens.forEachIndexed { id, t ->
            if (t.length == 6 && t.startsWith("<0x") && t.endsWith(">")) t.substring(3, 5).toIntOrNull(16)?.let { if (arr[it] < 0) arr[it] = id }
        }
    }
    private val unkId = added["<unk>"] ?: 0
    /** Added tokens grouped by first character, longest first, for leftmost-longest matching. */
    private val addedByFirst: Map<Char, List<String>> = added.keys.groupBy { it[0] }.mapValues { (_, v) -> v.sortedByDescending { it.length } }
    private val tokenIndex: Map<String, Int> by lazy { HashMap<String, Int>(tokens.size * 2).also { m -> tokens.forEachIndexed { i, t -> m.putIfAbsent(t, i) } } }

    override fun tokenId(token: String): Int? = added[token] ?: tokenIndex[token]

    override fun encode(text: String): IntArray {
        val out = ArrayList<Int>(text.length / 3 + 4)
        var start = 0
        var i = 0
        while (i < text.length) {
            val match = addedByFirst[text[i]]?.firstOrNull { text.startsWith(it, i) }
            if (match != null) {
                bpe(text.substring(start, i), out)
                out += added.getValue(match)
                i += match.length
                start = i
            } else i++
        }
        bpe(text.substring(start), out)
        return out.toIntArray()
    }

    override fun decode(ids: IntArray): String {
        val bytes = java.io.ByteArrayOutputStream()
        for (id in ids) {
            if (id in specialIds || id !in tokens.indices) continue
            val t = tokens[id]
            if (t.length == 6 && t.startsWith("<0x") && t.endsWith(">")) {
                t.substring(3, 5).toIntOrNull(16)?.let { bytes.write(it); continue }
            }
            bytes.write(t.replace('▁', ' ').toByteArray(Charsets.UTF_8))
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    /** BPE over one segment: always merge the lowest-ranked adjacent pair, leftmost first. */
    private fun bpe(segment: String, out: MutableList<Int>) {
        if (segment.isEmpty()) return
        val text = segment.replace(' ', '▁')
        val ids = ArrayList<Int>(text.length)
        var k = 0
        while (k < text.length) {
            val cp = text.codePointAt(k)
            val ch = String(Character.toChars(cp))
            val id = singleChar[ch]
            if (id != null) ids += id
            else for (b in ch.toByteArray(Charsets.UTF_8)) ids += byteIds[b.toInt() and 0xFF].takeIf { it >= 0 } ?: unkId
            k += Character.charCount(cp)
        }
        val n = ids.size
        val sym = ids.toIntArray()
        val prev = IntArray(n) { it - 1 }
        val next = IntArray(n) { if (it + 1 < n) it + 1 else -1 }
        val alive = BooleanArray(n) { true }
        // Entries: rank, left index, left id, right id. Ties go to the leftmost pair.
        val queue = PriorityQueue<LongArray>(n.coerceAtLeast(1)) { a, b -> if (a[0] != b[0]) a[0].compareTo(b[0]) else a[1].compareTo(b[1]) }
        fun push(left: Int) {
            val right = next[left]
            if (left < 0 || right < 0) return
            val m = merges.get(sym[left], sym[right]) ?: return
            queue.add(longArrayOf(m.rank.toLong(), left.toLong(), sym[left].toLong(), sym[right].toLong()))
        }
        for (p in 0 until n - 1) push(p)
        while (queue.isNotEmpty()) {
            val e = queue.poll()!!
            val left = e[1].toInt()
            val right = if (alive[left]) next[left] else -1
            if (right < 0 || sym[left].toLong() != e[2] || sym[right].toLong() != e[3]) continue // stale
            sym[left] = merges.get(sym[left], sym[right])!!.merged
            alive[right] = false
            next[left] = next[right]
            if (next[right] >= 0) prev[next[right]] = left
            if (prev[left] >= 0) push(prev[left])
            push(left)
        }
        var p = 0
        while (p >= 0) { out += sym[p]; p = next[p] }
    }

    data class Merge(val rank: Int, val merged: Int)

    /** Open-addressing (leftId, rightId) -> (rank, merged) table on primitive arrays. */
    class MergeTable(capacity: Int) {
        private val size = Integer.highestOneBit(maxOf(16, capacity * 2)) shl 1
        private val keys = LongArray(size) { EMPTY }
        private val ranks = IntArray(size)
        private val merged = IntArray(size)
        var count = 0; private set

        fun put(a: Int, b: Int, rank: Int, mergedId: Int) {
            val key = (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)
            var i = slot(key)
            while (keys[i] != EMPTY && keys[i] != key) i = (i + 1) and (size - 1)
            if (keys[i] == key) return // first (lowest) rank wins
            keys[i] = key; ranks[i] = rank; merged[i] = mergedId; count++
        }

        fun get(a: Int, b: Int): Merge? {
            val key = (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)
            var i = slot(key)
            while (keys[i] != EMPTY) {
                if (keys[i] == key) return Merge(ranks[i], merged[i])
                i = (i + 1) and (size - 1)
            }
            return null
        }

        fun forEach(f: (a: Int, b: Int, rank: Int, merged: Int) -> Unit) {
            for (i in keys.indices) if (keys[i] != EMPTY) f((keys[i] shr 32).toInt(), keys[i].toInt(), ranks[i], merged[i])
        }

        private fun slot(key: Long): Int {
            var h = key * -0x61c8864680b583ebL
            h = h xor (h ushr 29)
            return (h.toInt()) and (size - 1)
        }

        private companion object { const val EMPTY = Long.MIN_VALUE }
    }

    /** Compact cache so later loads skip the 20 MB JSON. */
    fun save(file: File) {
        val tmp = File(file.path + ".tmp")
        DataOutputStream(tmp.outputStream().buffered(1 shl 16)).use { o ->
            o.writeInt(CACHE_VERSION)
            o.writeInt(tokens.size); tokens.forEach { o.writeUTF(it) }
            o.writeInt(merges.count); merges.forEach { a, b, r, m -> o.writeInt(a); o.writeInt(b); o.writeInt(r); o.writeInt(m) }
            o.writeInt(added.size); added.forEach { (t, id) -> o.writeUTF(t); o.writeInt(id); o.writeBoolean(id in specialIds) }
        }
        tmp.renameTo(file)
    }

    companion object {
        private const val CACHE_VERSION = 1

        /** Loads from [cache] if present, otherwise parses [json] and writes the cache. */
        fun load(json: File, cache: File): GemmaTokenizer {
            if (cache.exists()) runCatching { return readCache(cache) }.onFailure { cache.delete() }
            return GemmaTokenizerJson.parse(json).also { runCatching { it.save(cache) } }
        }

        private fun readCache(file: File): GemmaTokenizer = DataInputStream(file.inputStream().buffered(1 shl 16)).use { i ->
            check(i.readInt() == CACHE_VERSION)
            val tokens = Array(i.readInt()) { i.readUTF() }
            val n = i.readInt()
            val merges = MergeTable(n)
            repeat(n) { merges.put(i.readInt(), i.readInt(), i.readInt(), i.readInt()) }
            val added = HashMap<String, Int>()
            val special = HashSet<Int>()
            repeat(i.readInt()) {
                val t = i.readUTF(); val id = i.readInt()
                added[t] = id
                if (i.readBoolean()) special += id
            }
            GemmaTokenizer(tokens, merges, added, special)
        }

        /** Builds a tokenizer from parsed parts; merges are given as token strings in rank order. */
        fun build(vocab: Map<String, Int>, merges: List<Pair<String, String>>, added: Map<String, Int>, special: Set<Int>): GemmaTokenizer {
            val size = maxOf(vocab.values.maxOrNull() ?: 0, added.values.maxOrNull() ?: 0) + 1
            val tokens = Array(size) { "" }
            vocab.forEach { (t, id) -> tokens[id] = t }
            added.forEach { (t, id) -> tokens[id] = t }
            val table = MergeTable(merges.size)
            merges.forEachIndexed { rank, (a, b) ->
                val ia = vocab[a]; val ib = vocab[b]; val m = vocab[a + b]
                if (ia != null && ib != null && m != null) table.put(ia, ib, rank, m)
            }
            return GemmaTokenizer(tokens, table, added, special)
        }
    }
}
