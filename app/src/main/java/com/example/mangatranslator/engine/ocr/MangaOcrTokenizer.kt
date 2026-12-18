package com.example.mangatranslator.engine.ocr

import java.io.File

/**
 * WordPiece vocabulary decoder for kha-white/manga-ocr-base (6,144 tokens).
 */
class MangaOcrTokenizer(
    private val idToToken: List<String>
) {
    val vocabSize: Int get() = idToToken.size

    fun decode(tokenIds: List<Int>): String {
        if (tokenIds.isEmpty()) return ""
        val builder = StringBuilder()
        for (id in tokenIds) {
            if (id < 0 || id >= idToToken.size) continue
            if (id in SPECIAL_TOKEN_IDS) continue
            val token = idToToken[id]
            if (token in SPECIAL_TOKEN_STRINGS) continue
            val clean = if (token.startsWith("##")) token.substring(2) else token
            builder.append(clean)
        }
        return postProcessJapanese(builder.toString())
    }

    private fun postProcessJapanese(raw: String): String {
        return raw
            .replace(" ", "")
            .replace("…", "…")
            .trim()
    }

    companion object {
        const val PAD_TOKEN_ID = 0
        const val UNK_TOKEN_ID = 1
        const val CLS_TOKEN_ID = 2
        const val SEP_TOKEN_ID = 3
        const val MASK_TOKEN_ID = 4

        private val SPECIAL_TOKEN_IDS = setOf(
            PAD_TOKEN_ID,
            UNK_TOKEN_ID,
            CLS_TOKEN_ID,
            SEP_TOKEN_ID,
            MASK_TOKEN_ID
        )
        private val SPECIAL_TOKEN_STRINGS = setOf("[PAD]", "[UNK]", "[CLS]", "[SEP]", "[MASK]")

        fun fromVocabFile(vocabFile: File): MangaOcrTokenizer {
            require(vocabFile.exists() && vocabFile.isFile) {
                "Missing Manga OCR vocab file: ${vocabFile.name}"
            }
            val lines = vocabFile.readLines(Charsets.UTF_8)
                .dropLastWhile { it.isEmpty() }
            require(lines.size >= 5) {
                "Invalid Manga OCR vocabulary file (${lines.size} tokens)."
            }
            return MangaOcrTokenizer(lines)
        }
    }
}
