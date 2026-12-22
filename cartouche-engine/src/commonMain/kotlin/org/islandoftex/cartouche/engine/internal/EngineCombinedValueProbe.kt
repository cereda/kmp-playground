// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

private enum class CombinedValueDigits {
    DECIMAL,
    HEXADECIMAL,
}

private data class CombinedValuePrefix(
    val expression: String,
    val digits: CombinedValueDigits,
)

/** Builds the single-document probe for one guarded value query. */
internal object EngineCombinedValueProbe {
    private val PREFIXES =
        listOf(
            CombinedValuePrefix("\\string\\count", CombinedValueDigits.DECIMAL),
            CombinedValuePrefix("\\string\\dimen", CombinedValueDigits.DECIMAL),
            CombinedValuePrefix("\\string\\skip", CombinedValueDigits.DECIMAL),
            CombinedValuePrefix("\\string\\muskip", CombinedValueDigits.DECIMAL),
            CombinedValuePrefix("\\string\\char\"", CombinedValueDigits.HEXADECIMAL),
            CombinedValuePrefix("\\string\\mathchar\"", CombinedValueDigits.HEXADECIMAL),
        )

    /** Builds the meaning frame and guarded value frame probe. */
    fun build(
        encoded: EngineEncodedControlSequence,
        protocol: EngineProtocolSession,
    ): String =
        buildString {
            appendLine(meaningProbe(encoded, protocol))
            appendLine(classification(encoded, protocol))
        }.trimEnd()

    private fun meaningProbe(
        encoded: EngineEncodedControlSequence,
        protocol: EngineProtocolSession,
    ): String =
        buildString {
            appendLine("\\immediate\\write16{${protocol.meaningBegin}}")
            appendLine("\\immediate\\write16{${protocol.meaningPayload}${encoded.meaningMacro}}")
            appendLine("\\immediate\\write16{${protocol.meaningEnd}}")
        }.trimEnd()

    private fun valueFrame(
        encoded: EngineEncodedControlSequence,
        protocol: EngineProtocolSession,
    ): String =
        buildString {
            appendLine("\\immediate\\write16{${protocol.valueBegin}}")
            appendLine("\\immediate\\write16{${protocol.valuePayload}${encoded.valueMacro}}")
            appendLine("\\immediate\\write16{${protocol.valueEnd}}")
        }.trimEnd()

    private fun classification(
        encoded: EngineEncodedControlSequence,
        protocol: EngineProtocolSession,
    ): String {
        val id = EngineControlSequenceEncoder.alphabeticIdentifier(protocol.identifier)
        return buildString {
            appendLine("{")
            appendLine("\\def\\cartoucheempty$id{}")
            appendLine("\\def\\cartoucheyes$id{0}")
            appendLine("\\def\\cartouchevalueok$id{0}")
            appendLine("\\def\\cartoucheaccept$id{\\def\\cartouchevalueok$id{1}}")
            appendLine("\\def\\cartouchemarker$id{}")
            appendLine("\\def\\cartoucheend$id{}")
            appendDigitClassifier(id, "\\cartoucheisdigit$id", "0123456789")
            appendDigitClassifier(id, "\\cartoucheishex$id", "0123456789ABCDEFabcdef")
            appendDigitLoops(id, "digit", "\\cartoucheisdigit$id")
            appendDigitLoops(id, "hex", "\\cartoucheishex$id")
            appendLine("\\edef\\cartouchestring$id{${encoded.meaningMacro}}")
            encoded.expectedMacro?.let { expected ->
                appendLine(
                    "\\ifx\\cartouchestring$id$expected\\cartoucheaccept$id\\fi",
                )
            }
            PREFIXES.forEachIndexed { index, prefix ->
                appendPrefix(id, 'a' + index, prefix)
            }
            appendLine("\\ifnum\\cartouchevalueok$id=1")
            appendLine(valueFrame(encoded, protocol))
            appendLine("\\fi")
            appendLine("}")
        }.trimEnd()
    }

    private fun StringBuilder.appendDigitClassifier(
        id: String,
        name: String,
        digits: String,
    ) {
        appendLine("\\def$name#1{\\def\\cartoucheyes$id{0}")
        digits.forEach { digit ->
            append("\\if#1$digit\\def\\cartoucheyes$id{1}\\fi")
        }
        appendLine("}")
    }

    private fun StringBuilder.appendDigitLoops(
        id: String,
        kind: String,
        classifier: String,
    ) {
        val start = "\\cartouche${kind}start$id"
        val loop = "\\cartouche${kind}loop$id"
        val end = "\\cartoucheend$id"
        appendLine(
            "\\def$start#1#2$end{" +
                "\\ifx#1\\relax\\else" +
                "$classifier{#1}" +
                "\\ifnum\\cartoucheyes$id=1 " +
                "$loop#2$end" +
                "\\fi\\fi}",
        )
        appendLine(
            "\\def$loop#1#2$end{" +
                "\\ifx#1\\relax\\cartoucheaccept$id\\else" +
                "$classifier{#1}" +
                "\\ifnum\\cartoucheyes$id=1 " +
                "$loop#2$end" +
                "\\fi\\fi}",
        )
    }

    private fun StringBuilder.appendPrefix(
        id: String,
        suffix: Char,
        prefix: CombinedValuePrefix,
    ) {
        val pfx = "\\cartouchepfx$id$suffix"
        val strip = "\\cartouchestrip$id$suffix"
        val take = "\\cartouchetake$id$suffix"
        val end = "\\cartoucheend$id"
        appendLine("\\edef$pfx{${prefix.expression}}")
        appendLine(
            "\\edef\\cartouchebuild$id{" +
                "\\noexpand\\def\\noexpand$strip##1$pfx##2\\noexpand\\relax{" +
                "\\noexpand\\def\\noexpand\\cartoucheprefixpart$id{##1}" +
                "\\noexpand\\def\\noexpand\\cartouchesuffixpart$id{##2}" +
                "}}",
        )
        appendLine("\\cartouchebuild$id")
        appendLine(
            "\\edef\\cartouchebuild$id{" +
                "\\noexpand\\def\\noexpand$take##1" +
                "\\noexpand\\cartouchemarker$id$pfx\\noexpand\\cartouchemarker$id{" +
                "\\noexpand\\def\\noexpand\\cartoucherrest$id{##1}" +
                "}}",
        )
        appendLine("\\cartouchebuild$id")
        appendLine(
            "\\edef\\cartouchecombined$id{\\cartouchestring$id" +
                "\\noexpand\\cartouchemarker$id$pfx" +
                "\\noexpand\\cartouchemarker$id\\noexpand\\relax}",
        )
        appendLine("\\expandafter$strip\\cartouchecombined$id")
        val start =
            when (prefix.digits) {
                CombinedValueDigits.DECIMAL -> "\\cartouchedigitstart$id"
                CombinedValueDigits.HEXADECIMAL -> "\\cartouchehexstart$id"
            }
        appendLine(
            "\\ifx\\cartoucheprefixpart$id\\cartoucheempty$id " +
                "\\expandafter$take\\cartouchesuffixpart$id" +
                "\\edef\\cartouchedigitinput$id{\\cartoucherrest$id\\noexpand\\relax}" +
                "\\expandafter$start\\cartouchedigitinput$id$end" +
                "\\fi",
        )
    }
}
