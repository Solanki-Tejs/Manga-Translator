package com.example.mangatranslator.engine.page

import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.domain.model.TextClassification

/**
 * Lightweight deterministic heuristics assigning coarse initial [TextClassification] labels
 * without hiding or discarding sound effects or non-dialogue text.
 */
object TextClassificationHeuristics {

    fun classify(
        text: String,
        boundingBox: OcrBoundingBox,
        orientation: OcrTextOrientation,
        pageWidth: Int,
        pageHeight: Int
    ): TextClassification {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return TextClassification.UNKNOWN

        val nonSpace = trimmed.filterNot { it.isWhitespace() }
        if (nonSpace.isEmpty()) return TextClassification.UNKNOWN

        val widthRatio = boundingBox.width / pageWidth.toFloat().coerceAtLeast(1f)
        val heightRatio = boundingBox.height / pageHeight.toFloat().coerceAtLeast(1f)
        val areaRatio = (boundingBox.width * boundingBox.height) /
            (pageWidth.toFloat() * pageHeight.toFloat()).coerceAtLeast(1f)

        val katakanaCount = nonSpace.count { it in '\u30A0'..'\u30FF' }
        val hiraganaCount = nonSpace.count { it in '\u3040'..'\u309F' }
        val kanjiCount = nonSpace.count { it in '\u4E00'..'\u9FFF' }
        val asciiUpperOrDigit = nonSpace.count { it.isUpperCase() || it.isDigit() }
        val hasSentencePunctuation = nonSpace.any { it in setOf('。', '、', '？', '?', '！', '!', '…', '「', '」') }

        // Large isolated pure katakana/onomatopoeic bursts with no sentence punctuation often mark SFX.
        val mostlyKatakana = katakanaCount >= 2 &&
            katakanaCount.toFloat() / nonSpace.length.toFloat() >= 0.8f &&
            hiraganaCount == 0 &&
            kanjiCount == 0 &&
            !hasSentencePunctuation
        if (mostlyKatakana && (areaRatio >= 0.015f || widthRatio >= 0.14f || heightRatio >= 0.14f)) {
            return TextClassification.SOUND_EFFECT
        }

        // Pure short ASCII uppercase/numeric tags without Japanese kana are typically signs/labels.
        if (asciiUpperOrDigit == nonSpace.length && nonSpace.length >= 2) {
            return TextClassification.SIGN
        }

        // Long multi-character horizontal or tall vertical sentence strings default to DIALOGUE.
        if (hiraganaCount > 0 || kanjiCount > 0 || hasSentencePunctuation) {
            return TextClassification.DIALOGUE
        }

        if (orientation == OcrTextOrientation.HORIZONTAL && heightRatio < 0.035f && widthRatio > 0.2f) {
            return TextClassification.NARRATION
        }

        return TextClassification.UNKNOWN
    }
}
