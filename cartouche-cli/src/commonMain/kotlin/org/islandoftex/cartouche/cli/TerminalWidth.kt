// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("MagicNumber")

package org.islandoftex.cartouche.cli

/**
 * Grapheme-aware terminal column measurement shared by presentation layout and
 * the interactive line editor.
 *
 * The width tables are generated from Unicode general categories and East Asian
 * Width data. Combining marks and format controls are zero-width, East Asian
 * wide/fullwidth code points and emoji occupy two columns, and joined emoji or
 * modifier sequences stay in one cluster.
 */
internal object TerminalWidth {
    /** Returns the total display width of [text] in terminal columns. */
    fun textWidth(text: CharSequence): Int {
        var width = 0
        var index = 0
        while (index < text.length) {
            val end = nextBoundary(text, index)
            width += clusterWidth(text, index, end)
            index = end
        }
        return width
    }

    /** Returns the display width of the grapheme cluster [start]..[end] in [text]. */
    fun clusterWidth(
        text: CharSequence,
        start: Int,
        end: Int,
    ): Int =
        if (start >= end) {
            0
        } else {
            clusterWidthAt(text, start, end)
        }

    private fun clusterWidthAt(
        text: CharSequence,
        start: Int,
        end: Int,
    ): Int {
        val first = codePointAt(text, start)
        return when {
            first == CHAR_CR || first == CHAR_LF -> 0
            isRegionalIndicator(first) -> 2
            contains(ZERO_WIDTH_RANGES, first) -> 0
            isWideEmojiCluster(text, start, end, first) -> 2
            contains(WIDE_RANGES, first) -> 2
            else -> 1
        }
    }

    private fun isWideEmojiCluster(
        text: CharSequence,
        start: Int,
        end: Int,
        first: Int,
    ): Boolean {
        if (isEmojiBase(first)) {
            return true
        }
        var index = start
        var marked = false
        while (index < end && !marked) {
            val codePoint = codePointAt(text, index)
            marked = isEmojiMarker(codePoint)
            index += charCount(codePoint)
        }
        return marked
    }

    /** Returns the end index of the grapheme cluster starting at [start]. */
    fun nextBoundary(
        text: CharSequence,
        start: Int,
    ): Int {
        if (start >= text.length) {
            return text.length
        }
        val first = codePointAt(text, start)
        var index = start + charCount(first)
        var regionalIndicators = if (isRegionalIndicator(first)) 1 else 0
        var afterJoiner = false
        while (index < text.length) {
            val codePoint = codePointAt(text, index)
            when {
                codePoint == ZERO_WIDTH_JOINER -> {
                    index += charCount(codePoint)
                    afterJoiner = true
                }

                afterJoiner -> {
                    index += charCount(codePoint)
                    afterJoiner = false
                }

                isExtension(codePoint) -> {
                    index += charCount(codePoint)
                }

                regionalIndicators == 1 && isRegionalIndicator(codePoint) -> {
                    index += charCount(codePoint)
                    regionalIndicators = 2
                }

                else -> {
                    break
                }
            }
        }
        return index
    }

    /** Returns the start index of the grapheme cluster before [end]. */
    fun previousBoundary(
        text: CharSequence,
        end: Int,
    ): Int {
        val target = end.coerceIn(0, text.length)
        if (target == 0) {
            return 0
        }
        var index = 0
        var previous = 0
        while (index < target) {
            val next = nextBoundary(text, index)
            if (next <= index) {
                break
            }
            previous = index
            index = next
        }
        return previous
    }

    /** Returns whether the cluster [start]..[end] is a word character for editing. */
    fun isWordCluster(
        text: CharSequence,
        start: Int,
        end: Int,
    ): Boolean =
        if (start >= end) {
            false
        } else {
            val codePoint = codePointAt(text, start)
            when {
                codePoint == UNDERSCORE -> true
                codePoint <= 0xFFFF -> codePoint.toChar().isLetterOrDigit()
                else -> contains(ASTRAL_WORD_RANGES, codePoint)
            }
        }

    private fun isEmojiMarker(codePoint: Int): Boolean =
        codePoint == VARIATION_SELECTOR_16 ||
            codePoint == COMBINING_ENCLOSING_KEYCAP ||
            isEmojiModifier(codePoint)

    private fun isExtension(codePoint: Int): Boolean {
        val modifier = isEmojiModifier(codePoint)
        return modifier || contains(ZERO_WIDTH_RANGES, codePoint)
    }

    private fun isEmojiModifier(codePoint: Int): Boolean = codePoint in 0x1F3FB..0x1F3FF

    private fun isEmojiBase(codePoint: Int): Boolean = codePoint in 0x1F000..0x1FAFF

    private fun isRegionalIndicator(codePoint: Int): Boolean = codePoint in 0x1F1E6..0x1F1FF

    private fun codePointAt(
        text: CharSequence,
        index: Int,
    ): Int {
        val first = text[index]
        if (first.code in HIGH_SURROGATE_RANGE && index + 1 < text.length) {
            val second = text[index + 1]
            if (second.code in LOW_SURROGATE_RANGE) {
                return ((first.code - HIGH_SURROGATE_BASE) shl 10) +
                    (second.code - LOW_SURROGATE_BASE) +
                    SUPPLEMENTARY_BASE
            }
        }
        return first.code
    }

    private fun charCount(codePoint: Int): Int = if (codePoint >= SUPPLEMENTARY_BASE) 2 else 1

    private fun contains(
        ranges: List<IntRange>,
        codePoint: Int,
    ): Boolean {
        var low = 0
        var high = ranges.lastIndex
        while (low <= high) {
            val middle = (low + high) ushr 1
            val range = ranges[middle]
            when {
                codePoint < range.first -> high = middle - 1
                codePoint > range.last -> low = middle + 1
                else -> return true
            }
        }
        return false
    }

    private fun parseRanges(raw: String): List<IntRange> =
        raw
            .trim()
            .split(' ', '\n', '\t', '\r')
            .filter { token -> token.isNotEmpty() }
            .map { token ->
                val separator = token.indexOf('-')
                val start = token.substring(0, separator).toInt(16)
                val end = token.substring(separator + 1).toInt(16)
                start..end
            }

    private const val CHAR_CR = '\r'.code
    private const val CHAR_LF = '\n'.code
    private const val UNDERSCORE = '_'.code
    private const val SUPPLEMENTARY_BASE = 0x10000
    private const val HIGH_SURROGATE_BASE = 0xD800
    private const val LOW_SURROGATE_BASE = 0xDC00
    private val HIGH_SURROGATE_RANGE = 0xD800..0xDBFF
    private val LOW_SURROGATE_RANGE = 0xDC00..0xDFFF
    private const val ZERO_WIDTH_JOINER = 0x200D
    private const val VARIATION_SELECTOR_16 = 0xFE0F
    private const val COMBINING_ENCLOSING_KEYCAP = 0x20E3

    private val ZERO_WIDTH_RANGES: List<IntRange> =
        parseRanges(
            """
            00AD-00AD 0300-036F 0483-0489 0591-05BD 05BF-05BF 05C1-05C2 05C4-05C5 05C7-05C7 0600-0605
            0610-061A 061C-061C 064B-065F 0670-0670 06D6-06DD 06DF-06E4 06E7-06E8 06EA-06ED 070F-070F
            0711-0711 0730-074A 07A6-07B0 07EB-07F3 07FD-07FD 0816-0819 081B-0823 0825-0827 0829-082D
            0859-085B 0890-0891 0897-089F 08CA-0902 093A-093A 093C-093C 0941-0948 094D-094D 0951-0957
            0962-0963 0981-0981 09BC-09BC 09C1-09C4 09CD-09CD 09E2-09E3 09FE-09FE 0A01-0A02 0A3C-0A3C
            0A41-0A42 0A47-0A48 0A4B-0A4D 0A51-0A51 0A70-0A71 0A75-0A75 0A81-0A82 0ABC-0ABC 0AC1-0AC5
            0AC7-0AC8 0ACD-0ACD 0AE2-0AE3 0AFA-0AFF 0B01-0B01 0B3C-0B3C 0B3F-0B3F 0B41-0B44 0B4D-0B4D
            0B55-0B56 0B62-0B63 0B82-0B82 0BC0-0BC0 0BCD-0BCD 0C00-0C00 0C04-0C04 0C3C-0C3C 0C3E-0C40
            0C46-0C48 0C4A-0C4D 0C55-0C56 0C62-0C63 0C81-0C81 0CBC-0CBC 0CBF-0CBF 0CC6-0CC6 0CCC-0CCD
            0CE2-0CE3 0D00-0D01 0D3B-0D3C 0D41-0D44 0D4D-0D4D 0D62-0D63 0D81-0D81 0DCA-0DCA 0DD2-0DD4
            0DD6-0DD6 0E31-0E31 0E34-0E3A 0E47-0E4E 0EB1-0EB1 0EB4-0EBC 0EC8-0ECE 0F18-0F19 0F35-0F35
            0F37-0F37 0F39-0F39 0F71-0F7E 0F80-0F84 0F86-0F87 0F8D-0F97 0F99-0FBC 0FC6-0FC6 102D-1030
            1032-1037 1039-103A 103D-103E 1058-1059 105E-1060 1071-1074 1082-1082 1085-1086 108D-108D
            109D-109D 135D-135F 1712-1714 1732-1733 1752-1753 1772-1773 17B4-17B5 17B7-17BD 17C6-17C6
            17C9-17D3 17DD-17DD 180B-180F 1885-1886 18A9-18A9 1920-1922 1927-1928 1932-1932 1939-193B
            1A17-1A18 1A1B-1A1B 1A56-1A56 1A58-1A5E 1A60-1A60 1A62-1A62 1A65-1A6C 1A73-1A7C 1A7F-1A7F
            1AB0-1ADD 1AE0-1AEB 1B00-1B03 1B34-1B34 1B36-1B3A 1B3C-1B3C 1B42-1B42 1B6B-1B73 1B80-1B81
            1BA2-1BA5 1BA8-1BA9 1BAB-1BAD 1BE6-1BE6 1BE8-1BE9 1BED-1BED 1BEF-1BF1 1C2C-1C33 1C36-1C37
            1CD0-1CD2 1CD4-1CE0 1CE2-1CE8 1CED-1CED 1CF4-1CF4 1CF8-1CF9 1DC0-1DFF 200B-200F 202A-202E
            2060-2064 2066-206F 20D0-20F0 2CEF-2CF1 2D7F-2D7F 2DE0-2DFF 302A-302D 3099-309A A66F-A672
            A674-A67D A69E-A69F A6F0-A6F1 A802-A802 A806-A806 A80B-A80B A825-A826 A82C-A82C A8C4-A8C5
            A8E0-A8F1 A8FF-A8FF A926-A92D A947-A951 A980-A982 A9B3-A9B3 A9B6-A9B9 A9BC-A9BD A9E5-A9E5
            AA29-AA2E AA31-AA32 AA35-AA36 AA43-AA43 AA4C-AA4C AA7C-AA7C AAB0-AAB0 AAB2-AAB4 AAB7-AAB8
            AABE-AABF AAC1-AAC1 AAEC-AAED AAF6-AAF6 ABE5-ABE5 ABE8-ABE8 ABED-ABED FB1E-FB1E FE00-FE0F
            FE20-FE2F FEFF-FEFF FFF9-FFFB 101FD-101FD 102E0-102E0 10376-1037A 10A01-10A03 10A05-10A06
            10A0C-10A0F 10A38-10A3A 10A3F-10A3F 10AE5-10AE6 10D24-10D27 10D69-10D6D 10EAB-10EAC 10EFA-10EFF
            10F46-10F50 10F82-10F85 11001-11001 11038-11046 11070-11070 11073-11074 1107F-11081 110B3-110B6
            110B9-110BA 110BD-110BD 110C2-110C2 110CD-110CD 11100-11102 11127-1112B 1112D-11134 11173-11173
            11180-11181 111B6-111BE 111C9-111CC 111CF-111CF 1122F-11231 11234-11234 11236-11237 1123E-1123E
            11241-11241 112DF-112DF 112E3-112EA 11300-11301 1133B-1133C 11340-11340 11366-1136C 11370-11374
            113BB-113C0 113CE-113CE 113D0-113D0 113D2-113D2 113E1-113E2 11438-1143F 11442-11444 11446-11446
            1145E-1145E 114B3-114B8 114BA-114BA 114BF-114C0 114C2-114C3 115B2-115B5 115BC-115BD 115BF-115C0
            115DC-115DD 11633-1163A 1163D-1163D 1163F-11640 116AB-116AB 116AD-116AD 116B0-116B5 116B7-116B7
            1171D-1171D 1171F-1171F 11722-11725 11727-1172B 1182F-11837 11839-1183A 1193B-1193C 1193E-1193E
            11943-11943 119D4-119D7 119DA-119DB 119E0-119E0 11A01-11A0A 11A33-11A38 11A3B-11A3E 11A47-11A47
            11A51-11A56 11A59-11A5B 11A8A-11A96 11A98-11A99 11B60-11B60 11B62-11B64 11B66-11B66 11C30-11C36
            11C38-11C3D 11C3F-11C3F 11C92-11CA7 11CAA-11CB0 11CB2-11CB3 11CB5-11CB6 11D31-11D36 11D3A-11D3A
            11D3C-11D3D 11D3F-11D45 11D47-11D47 11D90-11D91 11D95-11D95 11D97-11D97 11EF3-11EF4 11F00-11F01
            11F36-11F3A 11F40-11F40 11F42-11F42 11F5A-11F5A 13430-13440 13447-13455 1611E-16129 1612D-1612F
            16AF0-16AF4 16B30-16B36 16F4F-16F4F 16F8F-16F92 16FE4-16FE4 1BC9D-1BC9E 1BCA0-1BCA3 1CF00-1CF2D
            1CF30-1CF46 1D167-1D169 1D173-1D182 1D185-1D18B 1D1AA-1D1AD 1D242-1D244 1DA00-1DA36 1DA3B-1DA6C
            1DA75-1DA75 1DA84-1DA84 1DA9B-1DA9F 1DAA1-1DAAF 1E000-1E006 1E008-1E018 1E01B-1E021 1E023-1E024
            1E026-1E02A 1E08F-1E08F 1E130-1E136 1E2AE-1E2AE 1E2EC-1E2EF 1E4EC-1E4EF 1E5EE-1E5EF 1E6E3-1E6E3
            1E6E6-1E6E6 1E6EE-1E6EF 1E6F5-1E6F5 1E8D0-1E8D6 1E944-1E94A E0001-E0001 E0020-E007F E0100-E01EF
            """.trimIndent(),
        )

    private val WIDE_RANGES: List<IntRange> =
        parseRanges(
            """
            1100-115F 231A-231B 2329-232A 23E9-23EC 23F0-23F0 23F3-23F3 25FD-25FE 2614-2615 2630-2637
            2648-2653 267F-267F 268A-268F 2693-2693 26A1-26A1 26AA-26AB 26BD-26BE 26C4-26C5 26CE-26CE
            26D4-26D4 26EA-26EA 26F2-26F3 26F5-26F5 26FA-26FA 26FD-26FD 2705-2705 270A-270B 2728-2728
            274C-274C 274E-274E 2753-2755 2757-2757 2795-2797 27B0-27B0 27BF-27BF 2B1B-2B1C 2B50-2B50
            2B55-2B55 2E80-2E99 2E9B-2EF3 2F00-2FD5 2FF0-303E 3041-3096 3099-30FF 3105-312F 3131-318E
            3190-31E5 31EF-321E 3220-3247 3250-A48C A490-A4C6 A960-A97C AC00-D7A3 F900-FAFF FE10-FE19
            FE30-FE52 FE54-FE66 FE68-FE6B FF01-FF60 FFE0-FFE6 16FE0-16FE4 16FF0-16FF6 17000-18CD5
            18CFF-18D1E 18D80-18DF2 1AFF0-1AFF3 1AFF5-1AFFB 1AFFD-1AFFE 1B000-1B122 1B132-1B132 1B150-1B152
            1B155-1B155 1B164-1B167 1B170-1B2FB 1D300-1D356 1D360-1D376 1F004-1F004 1F0CF-1F0CF 1F18E-1F18E
            1F191-1F19A 1F200-1F202 1F210-1F23B 1F240-1F248 1F250-1F251 1F260-1F265 1F300-1F320 1F32D-1F335
            1F337-1F37C 1F37E-1F393 1F3A0-1F3CA 1F3CF-1F3D3 1F3E0-1F3F0 1F3F4-1F3F4 1F3F8-1F43E 1F440-1F440
            1F442-1F4FC 1F4FF-1F53D 1F54B-1F54E 1F550-1F567 1F57A-1F57A 1F595-1F596 1F5A4-1F5A4 1F5FB-1F64F
            1F680-1F6C5 1F6CC-1F6CC 1F6D0-1F6D2 1F6D5-1F6D8 1F6DC-1F6DF 1F6EB-1F6EC 1F6F4-1F6FC 1F7E0-1F7EB
            1F7F0-1F7F0 1F90C-1F93A 1F93C-1F945 1F947-1F9FF 1FA70-1FA7C 1FA80-1FA8A 1FA8E-1FAC6 1FAC8-1FAC8
            1FACD-1FADC 1FADF-1FAEA 1FAEF-1FAF8 20000-2FFFD 30000-3FFFD
            """.trimIndent(),
        )

    private val ASTRAL_WORD_RANGES: List<IntRange> =
        parseRanges(
            """
            10000-1000B 1000D-10026 10028-1003A 1003C-1003D 1003F-1004D 10050-1005D 10080-100FA 10280-1029C
            102A0-102D0 10300-1031F 1032D-10340 10342-10349 10350-10375 10380-1039D 103A0-103C3 103C8-103CF
            10400-1049D 104A0-104A9 104B0-104D3 104D8-104FB 10500-10527 10530-10563 10570-1057A 1057C-1058A
            1058C-10592 10594-10595 10597-105A1 105A3-105B1 105B3-105B9 105BB-105BC 105C0-105F3 10600-10736
            10740-10755 10760-10767 10780-10785 10787-107B0 107B2-107BA 10800-10805 10808-10808 1080A-10835
            10837-10838 1083C-1083C 1083F-10855 10860-10876 10880-1089E 108E0-108F2 108F4-108F5 10900-10915
            10920-10939 10940-10959 10980-109B7 109BE-109BF 10A00-10A00 10A10-10A13 10A15-10A17 10A19-10A35
            10A60-10A7C 10A80-10A9C 10AC0-10AC7 10AC9-10AE4 10B00-10B35 10B40-10B55 10B60-10B72 10B80-10B91
            10C00-10C48 10C80-10CB2 10CC0-10CF2 10D00-10D23 10D30-10D39 10D40-10D65 10D6F-10D85 10E80-10EA9
            10EB0-10EB1 10EC2-10EC7 10F00-10F1C 10F27-10F27 10F30-10F45 10F70-10F81 10FB0-10FC4 10FE0-10FF6
            11003-11037 11066-1106F 11071-11072 11075-11075 11083-110AF 110D0-110E8 110F0-110F9 11103-11126
            11136-1113F 11144-11144 11147-11147 11150-11172 11176-11176 11183-111B2 111C1-111C4 111D0-111DA
            111DC-111DC 11200-11211 11213-1122B 1123F-11240 11280-11286 11288-11288 1128A-1128D 1128F-1129D
            1129F-112A8 112B0-112DE 112F0-112F9 11305-1130C 1130F-11310 11313-11328 1132A-11330 11332-11333
            11335-11339 1133D-1133D 11350-11350 1135D-11361 11380-11389 1138B-1138B 1138E-1138E 11390-113B5
            113B7-113B7 113D1-113D1 113D3-113D3 11400-11434 11447-1144A 11450-11459 1145F-11461 11480-114AF
            114C4-114C5 114C7-114C7 114D0-114D9 11580-115AE 115D8-115DB 11600-1162F 11644-11644 11650-11659
            11680-116AA 116B8-116B8 116C0-116C9 116D0-116E3 11700-1171A 11730-11739 11740-11746 11800-1182B
            118A0-118E9 118FF-11906 11909-11909 1190C-11913 11915-11916 11918-1192F 1193F-1193F 11941-11941
            11950-11959 119A0-119A7 119AA-119D0 119E1-119E1 119E3-119E3 11A00-11A00 11A0B-11A32 11A3A-11A3A
            11A50-11A50 11A5C-11A89 11A9D-11A9D 11AB0-11AF8 11BC0-11BE0 11BF0-11BF9 11C00-11C08 11C0A-11C2E
            11C40-11C40 11C50-11C59 11C72-11C8F 11D00-11D06 11D08-11D09 11D0B-11D30 11D46-11D46 11D50-11D59
            11D60-11D65 11D67-11D68 11D6A-11D89 11D98-11D98 11DA0-11DA9 11DB0-11DDB 11DE0-11DE9 11EE0-11EF2
            11F02-11F02 11F04-11F10 11F12-11F33 11F50-11F59 11FB0-11FB0 12000-12399 12480-12543 12F90-12FF0
            13000-1342F 13441-13446 13460-143FA 14400-14646 16100-1611D 16130-16139 16800-16A38 16A40-16A5E
            16A60-16A69 16A70-16ABE 16AC0-16AC9 16AD0-16AED 16B00-16B2F 16B40-16B43 16B50-16B59 16B63-16B77
            16B7D-16B8F 16D40-16D6C 16D70-16D79 16E40-16E7F 16EA0-16EB8 16EBB-16ED3 16F00-16F4A 16F50-16F50
            16F93-16F9F 16FE0-16FE1 16FE3-16FE3 16FF2-16FF3 17000-18CD5 18CFF-18D1E 18D80-18DF2 1AFF0-1AFF3
            1AFF5-1AFFB 1AFFD-1AFFE 1B000-1B122 1B132-1B132 1B150-1B152 1B155-1B155 1B164-1B167 1B170-1B2FB
            1BC00-1BC6A 1BC70-1BC7C 1BC80-1BC88 1BC90-1BC99 1CCF0-1CCF9 1D400-1D454 1D456-1D49C 1D49E-1D49F
            1D4A2-1D4A2 1D4A5-1D4A6 1D4A9-1D4AC 1D4AE-1D4B9 1D4BB-1D4BB 1D4BD-1D4C3 1D4C5-1D505 1D507-1D50A
            1D50D-1D514 1D516-1D51C 1D51E-1D539 1D53B-1D53E 1D540-1D544 1D546-1D546 1D54A-1D550 1D552-1D6A5
            1D6A8-1D6C0 1D6C2-1D6DA 1D6DC-1D6FA 1D6FC-1D714 1D716-1D734 1D736-1D74E 1D750-1D76E 1D770-1D788
            1D78A-1D7A8 1D7AA-1D7C2 1D7C4-1D7CB 1D7CE-1D7FF 1DF00-1DF1E 1DF25-1DF2A 1E030-1E06D 1E100-1E12C
            1E137-1E13D 1E140-1E149 1E14E-1E14E 1E290-1E2AD 1E2C0-1E2EB 1E2F0-1E2F9 1E4D0-1E4EB 1E4F0-1E4F9
            1E5D0-1E5ED 1E5F0-1E5FA 1E6C0-1E6DE 1E6E0-1E6E2 1E6E4-1E6E5 1E6E7-1E6ED 1E6F0-1E6F4 1E6FE-1E6FF
            1E7E0-1E7E6 1E7E8-1E7EB 1E7ED-1E7EE 1E7F0-1E7FE 1E800-1E8C4 1E900-1E943 1E94B-1E94B 1E950-1E959
            1EE00-1EE03 1EE05-1EE1F 1EE21-1EE22 1EE24-1EE24 1EE27-1EE27 1EE29-1EE32 1EE34-1EE37 1EE39-1EE39
            1EE3B-1EE3B 1EE42-1EE42 1EE47-1EE47 1EE49-1EE49 1EE4B-1EE4B 1EE4D-1EE4F 1EE51-1EE52 1EE54-1EE54
            1EE57-1EE57 1EE59-1EE59 1EE5B-1EE5B 1EE5D-1EE5D 1EE5F-1EE5F 1EE61-1EE62 1EE64-1EE64 1EE67-1EE6A
            1EE6C-1EE72 1EE74-1EE77 1EE79-1EE7C 1EE7E-1EE7E 1EE80-1EE89 1EE8B-1EE9B 1EEA1-1EEA3 1EEA5-1EEA9
            1EEAB-1EEBB 1FBF0-1FBF9 20000-2A6DF 2A700-2B81D 2B820-2CEAD 2CEB0-2EBE0 2EBF0-2EE5D 2F800-2FA1D
            30000-3134A 31350-33479
            """.trimIndent(),
        )
}
