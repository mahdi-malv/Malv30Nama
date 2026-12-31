package wtf.mahdi.tv30nama.data.subtitles

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Turns subtitle bytes in the encodings seen in the wild into clean UTF-8. Free of android classes. */
object SubtitleEncoding {
  /** The upper half of windows-1256, built in because Android does not promise that charset. */
  private const val WINDOWS_1256_HIGH =
      "\u20AC\u067E\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0679\u2039\u0152\u0686\u0698\u0688" +
      "\u06AF\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u06A9\u2122\u0691\u203A\u0153\u200C\u200D\u06BA" +
      "\u00A0\u060C\u00A2\u00A3\u00A4\u00A5\u00A6\u00A7\u00A8\u00A9\u06BE\u00AB\u00AC\u00AD\u00AE\u00AF" +
      "\u00B0\u00B1\u00B2\u00B3\u00B4\u00B5\u00B6\u00B7\u00B8\u00B9\u061B\u00BB\u00BC\u00BD\u00BE\u061F" +
      "\u06C1\u0621\u0622\u0623\u0624\u0625\u0626\u0627\u0628\u0629\u062A\u062B\u062C\u062D\u062E\u062F" +
      "\u0630\u0631\u0632\u0633\u0634\u0635\u0636\u00D7\u0637\u0638\u0639\u063A\u0640\u0641\u0642\u0643" +
      "\u00E0\u0644\u00E2\u0645\u0646\u0647\u0648\u00E7\u00E8\u00E9\u00EA\u00EB\u0649\u064A\u00EE\u00EF" +
      "\u064B\u064C\u064D\u064E\u00F4\u064F\u0650\u00F7\u0651\u00F9\u0652\u00FB\u00FC\u200E\u200F\u06D2"

  private const val RLM = '\u200F'
  private const val SNIFF_BYTES = 8192
  private val lineBreak = Regex("\r\n?")
  private val tag = Regex("<[^>]*>")

  // One leading mark (or "!?" pair) glued to an RTL letter; "..." and "-" are legitimate line starts.
  private val misplacedPunctuation =
    Regex("^((?:<[^>]*>)*)([.!?:\u061F\u060C\u061B]|[!?\u061F]{2})(?=[\u0621-\u064A\u066E-\u06D3])(.*?)((?:<[^>]*>|\\s)*)$")
  private const val SENTENCE_END = ".!?:\u061F\u060C\u061B\u2026"

  /** UTF-8 without BOM, with "\n" line ends and [fixRtlPunctuation] applied. */
  fun normalizeToUtf8(bytes: ByteArray): ByteArray = normalize(bytes).toByteArray(Charsets.UTF_8)

  fun normalize(bytes: ByteArray): String = fixRtlPunctuation(decode(bytes).replace(lineBreak, "\n"))

  fun decode(bytes: ByteArray): String {
    val text =
      when {
        bytes.startsWith(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        bytes.startsWith(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        bytes.startsWith(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        else -> {
          val charset = sniffUtf16(bytes)
          if (charset != null) String(bytes, charset) else decodeUtf8(bytes) ?: decodeWindows1256(bytes)
        }
      }
    return text.replace("\u0000", "").removePrefix("\uFEFF")
  }

  /**
   * Repairs only what is clearly wrong: a sentence mark typed in front of an RTL line (a workaround
   * for players without bidi support) moves to its end, and a mostly-RTL line that opens with a Latin
   * word gets an invisible mark so that it is still laid out right to left.
   */
  fun fixRtlPunctuation(text: String): String =
    text.split('\n').joinToString("\n") { line -> if (line.any(::isRtl)) fixLine(line) else line }

  private fun fixLine(line: String): String {
    val moved =
      misplacedPunctuation.matchEntire(line)?.let {
        val (open, mark, body, close) = it.destructured
        if (body.last() in SENTENCE_END) null else open + body + mark + close
      } ?: line
    val letters = moved.replace(tag, "").filter(Char::isLetter)
    val opensLtr = letters.isNotEmpty() && !isRtl(letters.first())
    return if (opensLtr && letters.count(::isRtl) * 2 > letters.length) RLM + moved else moved
  }

  private fun isRtl(c: Char): Boolean = c in '\u0590'..'\u08FF' && c.isLetter() || c in '\uFB1D'..'\uFEFC'

  /** Timestamps are ASCII, so UTF-16 text without a BOM has zeros in only one half of each pair. */
  private fun sniffUtf16(bytes: ByteArray): Charset? {
    val length = minOf(bytes.size, SNIFF_BYTES) and 1.inv()
    if (length < 4) return null
    var evenZeros = 0
    var oddZeros = 0
    for (i in 0 until length) if (bytes[i] == 0.toByte()) if (i % 2 == 0) evenZeros++ else oddZeros++
    val many = length / 2 / 10 + 1
    return when {
      oddZeros >= many && evenZeros * 10 <= oddZeros -> Charsets.UTF_16LE
      evenZeros >= many && oddZeros * 10 <= evenZeros -> Charsets.UTF_16BE
      else -> null
    }
  }

  private fun decodeUtf8(bytes: ByteArray): String? =
    try {
      Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
    } catch (_: CharacterCodingException) {
      // A few broken bytes in a UTF-8 file must not turn all of it into windows-1256 noise.
      if (isMostlyUtf8(bytes)) String(bytes, Charsets.UTF_8) else null
    }

  private fun isMostlyUtf8(bytes: ByteArray): Boolean {
    var valid = 0
    var broken = 0
    var i = 0
    while (i < bytes.size) {
      val lead = bytes[i].toInt() and 0xFF
      val tail =
        when (lead) {
          in 0x00..0x7F -> 0
          in 0xC2..0xDF -> 1
          in 0xE0..0xEF -> 2
          in 0xF0..0xF4 -> 3
          else -> -1
        }
      val complete = tail > 0 && i + tail < bytes.size && (1..tail).all { bytes[i + it].toInt() and 0xC0 == 0x80 }
      when {
        tail == 0 -> i++
        complete -> { valid++; i += tail + 1 }
        else -> { broken++; i++ }
      }
    }
    return valid > broken * 10
  }

  internal fun decodeWindows1256(bytes: ByteArray): String {
    val chars = CharArray(bytes.size) {
      val b = bytes[it].toInt() and 0xFF
      if (b < 0x80) b.toChar() else WINDOWS_1256_HIGH[b - 0x80]
    }
    return String(chars)
  }

  private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
    size >= prefix.size && prefix.indices.all { this[it] == prefix[it].toByte() }
}
