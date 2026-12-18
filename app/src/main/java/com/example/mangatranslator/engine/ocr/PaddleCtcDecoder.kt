package com.example.mangatranslator.engine.ocr

import java.io.File
import kotlin.math.abs
import kotlin.math.exp

data class CtcDecodeResult(
    val text: String,
    val confidence: Float?
)

/**
 * CTC greedy decoder matching RapidOCR's `CTCLabelDecode` (index 0 = blank, trailing space char).
 */
class PaddleCtcDecoder(
    private val characters: List<String>
) {
    val classCount: Int get() = characters.size

    fun decode(timesteps: Array<FloatArray>): CtcDecodeResult {
        if (timesteps.isEmpty()) return CtcDecodeResult("", null)

        val builder = StringBuilder()
        var probSum = 0.0
        var charCount = 0
        var previousIndex = -1

        for (stepScores in timesteps) {
            if (stepScores.isEmpty()) continue
            val (bestIdx, bestProb) = selectArgmaxAndProbability(stepScores)

            val isDuplicate = bestIdx == previousIndex
            previousIndex = bestIdx

            if (bestIdx == BLANK_INDEX || isDuplicate) continue
            if (bestIdx in characters.indices) {
                builder.append(characters[bestIdx])
                probSum += bestProb
                charCount++
            }
        }

        val confidence = if (charCount > 0) {
            (probSum / charCount).toFloat().coerceIn(0f, 1f)
        } else {
            null
        }
        return CtcDecodeResult(
            text = builder.toString(),
            confidence = confidence
        )
    }

    private fun selectArgmaxAndProbability(scores: FloatArray): Pair<Int, Float> {
        var bestIdx = 0
        var maxScore = Float.NEGATIVE_INFINITY
        var minScore = Float.POSITIVE_INFINITY
        var sum = 0.0

        for (i in scores.indices) {
            val s = scores[i]
            sum += s
            if (s < minScore) minScore = s
            if (s > maxScore) {
                maxScore = s
                bestIdx = i
            }
        }

        // RapidOCR PP-OCRv4 recognition ONNX already outputs softmax probabilities in [0, 1],
        // whereas raw-logit exports require softmax normalization.
        val isAlreadyProbabilities = minScore >= -1e-4f && abs(sum - 1.0) < 0.05
        val bestProb = if (isAlreadyProbabilities) {
            maxScore.coerceIn(0f, 1f)
        } else {
            var expSum = 0.0
            for (s in scores) {
                expSum += exp((s - maxScore).toDouble())
            }
            if (expSum > 0.0) (1.0 / expSum).toFloat() else 0f
        }
        return bestIdx to bestProb
    }

    companion object {
        const val BLANK_INDEX = 0

        fun fromDictionaryFile(dictFile: File): PaddleCtcDecoder {
            require(dictFile.exists() && dictFile.isFile) {
                "Missing PaddleOCR dictionary file: ${dictFile.name}"
            }
            val rawLines = dictFile.readLines(Charsets.UTF_8)
                .map { it.trimEnd('\r', '\n') }
                .dropLastWhile { it.isEmpty() }
            return fromDictionaryLines(rawLines)
        }

        fun fromDictionaryLines(rawLines: List<String>, appendSpace: Boolean = true): PaddleCtcDecoder {
            val chars = ArrayList<String>(rawLines.size + 2)
            chars += "blank"
            chars.addAll(rawLines)
            if (appendSpace) {
                chars += " "
            }
            return PaddleCtcDecoder(chars)
        }
    }
}
