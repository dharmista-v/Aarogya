package com.example.aarogya

import com.example.aarogya.llm.GemmaTokenizer
import com.example.aarogya.llm.LocalLm
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class GemmaTokenizerTest {
    // Tiny vocab: characters, two merges, a byte token and added tokens.
    private val tok = GemmaTokenizer.build(
        vocab = mapOf("<unk>" to 3, "▁" to 10, "h" to 11, "i" to 12, "hi" to 13, "▁hi" to 14, "<0xF0>" to 20, "<0x9F>" to 21, "<0x8D>" to 22, "<0x9B>" to 23),
        merges = listOf("h" to "i", "▁" to "hi"),
        added = mapOf("<bos>" to 2, "<start_of_turn>" to 105, "\n" to 107, "\n\n" to 108),
        special = setOf(2, 105),
    )

    @Test
    fun spacesBecomeMetaspaceAndMergeByRank() {
        assertArrayEquals(intArrayOf(13, 14), tok.encode("hi hi"))
        assertEquals("hi hi", tok.decode(intArrayOf(13, 14)))
    }

    @Test
    fun addedTokensMatchLongestFirstAndSpecialsDecodeToNothing() {
        assertArrayEquals(intArrayOf(2, 105, 13, 108, 14), tok.encode("<bos><start_of_turn>hi\n\n hi"))
        assertEquals("hi\n\n hi", tok.decode(intArrayOf(2, 105, 13, 108, 14)))
    }

    @Test
    fun unknownCharactersFallBackToBytes() {
        // 🍛 is F0 9F 8D 9B in UTF-8.
        assertArrayEquals(intArrayOf(20, 21, 22, 23), tok.encode("🍛"))
        assertEquals("🍛", tok.decode(intArrayOf(20, 21, 22, 23)))
    }

    @Test
    fun gemmaTemplateFoldsSystemIntoFirstTurn() {
        val p = LocalLm.gemmaPrompt("Be brief.", listOf("Hi" to "Hello!"), "How much did I eat?")
        assertEquals(
            "<bos><start_of_turn>user\nBe brief.\n\nHi<end_of_turn>\n<start_of_turn>model\nHello!<end_of_turn>\n" +
                "<start_of_turn>user\nHow much did I eat?<end_of_turn>\n<start_of_turn>model\n",
            p,
        )
    }

    /** Matches Hugging Face's tokenizer on the real Gemma 3 file; runs only when GEMMA_TOKENIZER and GEMMA_REF are set. */
    @Test
    fun matchesReferenceOnRealTokenizer() {
        val json = System.getenv("GEMMA_TOKENIZER")?.let(::File)
        val ref = System.getenv("GEMMA_REF")?.let(::File)
        assumeTrue(json?.exists() == true && ref?.exists() == true)
        val root = JSONObject(json!!.readText())
        val model = root.getJSONObject("model")
        val v = model.getJSONObject("vocab")
        val vocab = HashMap<String, Int>(v.length() * 2).apply { for (k in v.keys()) put(k, v.getInt(k)) }
        val m = model.getJSONArray("merges")
        val merges = (0 until m.length()).map { i -> m.getJSONArray(i).let { it.getString(0) to it.getString(1) } }
        val addedArr = root.getJSONArray("added_tokens")
        val added = HashMap<String, Int>(); val special = HashSet<Int>()
        for (i in 0 until addedArr.length()) addedArr.getJSONObject(i).let { a ->
            added[a.getString("content")] = a.getInt("id"); if (a.getBoolean("special")) special += a.getInt("id")
        }
        val t = GemmaTokenizer.build(vocab, merges, added, special)
        val cases = JSONArray(ref!!.readText())
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val expected = c.getJSONArray("ids").let { a -> IntArray(a.length()) { a.getInt(it) } }
            val text = c.getString("text")
            assertArrayEquals("ids for: $text", expected, t.encode(text))
            assertEquals(text.replace("<bos>", "").replace("<start_of_turn>", "").replace("<end_of_turn>", ""), t.decode(expected))
        }
        // The compact cache must round-trip to the same tokenizer.
        val cache = File.createTempFile("tok", ".bin")
        t.save(cache)
        val reloaded = GemmaTokenizer.load(File("/nonexistent"), cache)
        for (i in 0 until cases.length()) cases.getJSONObject(i).let { c -> assertArrayEquals(t.encode(c.getString("text")), reloaded.encode(c.getString("text"))) }
    }
}
