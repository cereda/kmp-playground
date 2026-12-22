// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineControlSequenceEncoderTest {
    @Test
    fun `portable control sequence names are supported`() {
        assertTrue(EngineControlSequenceEncoder.supports("section"))
        assertTrue(EngineControlSequenceEncoder.supports("foo@bar:baz"))
        assertTrue(EngineControlSequenceEncoder.supports("foo%bar"))
        assertTrue(EngineControlSequenceEncoder.supports("é"))
    }

    @Test
    fun `ambiguous and malformed control sequence names are rejected`() {
        assertFalse(EngineControlSequenceEncoder.supports(""))
        assertFalse(EngineControlSequenceEncoder.supports("foo bar"))
        assertFalse(EngineControlSequenceEncoder.supports("foo\tbar"))
        assertFalse(EngineControlSequenceEncoder.supports("foo\nbar"))
        assertFalse(EngineControlSequenceEncoder.supports("foo\u0001bar"))
        assertFalse(EngineControlSequenceEncoder.supports("foo{bar}"))
        assertFalse(EngineControlSequenceEncoder.supports("foo}bar"))
        assertFalse(EngineControlSequenceEncoder.supports("foo\u007Fbar"))
        assertFalse(EngineControlSequenceEncoder.supports("foo\\bar"))
    }

    @Test
    fun `an ordinary name is encoded with request-specific helpers`() {
        val encoded = EngineControlSequenceEncoder.encode("section", "abc123")

        val identifier = EngineControlSequenceEncoder.alphabeticIdentifier("abc123")
        assertEquals("\\cartouchemeaning" + identifier, encoded.meaningMacro)
        assertEquals("\\cartouchevalue" + identifier, encoded.valueMacro)
        assertContains(encoded.source, "\\ifcsname section\\endcsname")
        assertContains(encoded.source, "\\expandafter\\meaning\\csname section\\endcsname")
        assertContains(encoded.source, "\\expandafter\\the\\csname section\\endcsname")
        assertContains(encoded.source, encoded.meaningMacro)
        assertContains(encoded.source, encoded.valueMacro)
    }

    @Test
    fun `direct numeric register operands use primitive TeX syntax`() {
        listOf("count0", "dimen42", "skip7", "muskip9").forEach { name ->
            val encoded = EngineControlSequenceEncoder.encode(name, "id")
            val identifier = EngineControlSequenceEncoder.alphabeticIdentifier("id")

            assertContains(
                encoded.source,
                "\\def\\cartouchemeaning$identifier{\\meaning\\$name}",
            )
            assertContains(
                encoded.source,
                "\\def\\cartouchevalue$identifier{\\the\\$name}",
            )
            assertFalse("\\ifcsname $name\\endcsname" in encoded.source)
        }
    }

    @Test
    fun `register operands outside TeX's range remain ordinary names`() {
        listOf("count32768", "dimen65535", "skip999999", "muskip999999999999999999999").forEach { name ->
            val encoded = EngineControlSequenceEncoder.encode(name, "id")

            assertContains(encoded.source, "\\ifcsname $name\\endcsname")
            assertFalse(EngineControlSequenceEncoder.isRegisterAlias(name))
        }
        assertTrue(EngineControlSequenceEncoder.isRegisterAlias("count32767"))
        assertTrue(EngineControlSequenceEncoder.isRegisterAlias("dimen00032767"))
    }

    @Test
    fun `register-like names without a numeric operand remain ordinary names`() {
        listOf("count", "dimen", "skip", "muskip", "countx", "skip-1").forEach { name ->
            val encoded = EngineControlSequenceEncoder.encode(name, "id")

            assertContains(encoded.source, "\\ifcsname $name\\endcsname")
            assertFalse(EngineControlSequenceEncoder.isRegisterAlias(name))
        }
    }

    @Test
    fun `direct ASCII control symbols use safe category twelve tokens`() {
        val expectedCatcodes =
            mapOf(
                "%" to "\\catcode`\\%=12",
                "#" to "\\catcode`\\#=12",
                "!" to "\\catcode`!=12",
                "@" to "\\catcode`@=12",
            )

        expectedCatcodes.forEach { (name, catcodeAssignment) ->
            val encoded = EngineControlSequenceEncoder.encode(name, "id")
            val identifier = EngineControlSequenceEncoder.alphabeticIdentifier("id")

            assertEquals("\\cartouchename$identifier", encoded.nameMacro)
            assertContains(encoded.source, catcodeAssignment)
            assertContains(encoded.source, "\\def\\cartouchename$identifier{$name}")
            assertContains(
                encoded.source,
                "\\def\\cartouchemeaning$identifier{\\meaning\\$name}",
            )
            assertContains(
                encoded.source,
                "\\def\\cartouchevalue$identifier{\\the\\$name}",
            )
            assertFalse("\\ifcsname $name\\endcsname" in encoded.source)
            assertFalse("\\csname $name\\endcsname" in encoded.source)
            assertContains(encoded.source, "\\cartoucheoldcatcode${identifier}a")
            assertTrue(encoded.source.trimEnd().endsWith("\\cartoucherestore$identifier"))
        }
    }

    @Test
    fun `single ASCII letters remain direct control words`() {
        listOf("a", "Z").forEach { name ->
            val encoded = EngineControlSequenceEncoder.encode(name, "id")
            val identifier = EngineControlSequenceEncoder.alphabeticIdentifier("id")

            assertContains(encoded.source, "\\catcode`$name=11")
            assertContains(encoded.source, "\\def\\cartouchename$identifier{$name}")
            assertContains(
                encoded.source,
                "\\def\\cartouchemeaning$identifier{\\meaning\\$name}",
            )
            assertContains(
                encoded.source,
                "\\def\\cartouchevalue$identifier{\\the\\$name}",
            )
            assertFalse("\\csname $name\\endcsname" in encoded.source)
        }
    }

    @Test
    fun `a non-ASCII single-character name keeps its portable spelling`() {
        val encoded = EngineControlSequenceEncoder.encode("é", "id")
        val identifier = EngineControlSequenceEncoder.alphabeticIdentifier("id")

        assertContains(encoded.source, "\\def\\cartouchename$identifier{")
        assertContains(
            encoded.source,
            "\\def\\cartouchemeaning$identifier{\\meaning\\é}",
        )
        assertContains(
            encoded.source,
            "\\def\\cartouchevalue$identifier{\\the\\é}",
        )
    }

    @Test
    fun `punctuation receives a safe temporary catcode`() {
        val encoded = EngineControlSequenceEncoder.encode("foo%bar", "id")

        assertContains(encoded.source, "\\catcode`\\%=12")
        assertContains(encoded.source, "\\catcode`b=11")
        assertContains(encoded.source, "\\catcode`o=11")
        assertContains(encoded.source, "\\ifcsname foo%bar\\endcsname")
        assertContains(encoded.source, "\\cartoucherestore")
    }

    @Test
    fun `every TeX-special numeric character is escaped`() {
        val name = "a#b^c\$d&e~f_g"
        val encoded = EngineControlSequenceEncoder.encode(name, "id")

        listOf("#", "^", "$", "&", "~", "_").forEach { character ->
            assertContains(encoded.source, "\\catcode`\\$character=12")
        }
    }

    @Test
    fun `a backtick uses TeX's quote constant`() {
        val encoded = EngineControlSequenceEncoder.encode("a`b", "id")

        assertContains(encoded.source, "\\catcode``=12")
    }

    @Test
    fun `uppercase letters and at signs receive letter catcodes`() {
        val encoded = EngineControlSequenceEncoder.encode("Foo@Bar", "id")

        assertContains(encoded.source, "\\catcode`F=11")
        assertContains(encoded.source, "\\catcode`B=11")
        assertContains(encoded.source, "\\catcode`@=11")
    }

    @Test
    fun `non-ASCII characters remain in the control sequence name`() {
        val encoded = EngineControlSequenceEncoder.encode("café", "id")

        assertContains(encoded.source, "\\ifcsname café\\endcsname")
    }

    @Test
    fun `helper names contain only letters even for a numeric nonce`() {
        val identifier = EngineControlSequenceEncoder.alphabeticIdentifier("0123456789abcdef")

        assertTrue(identifier.all { it in 'a'..'z' })
        assertTrue(identifier.length == 64)
        assertTrue(identifier != EngineControlSequenceEncoder.alphabeticIdentifier("0123456789abcdee"))
    }

    @Test
    fun `more than twenty-six adjustable characters receive alphabetic indexes`() {
        val name = ('a'..'z').joinToString("") + "!@$%"
        val encoded = EngineControlSequenceEncoder.encode(name, "id")

        assertContains(encoded.source, "cartoucheoldcatcode")
        assertTrue(REGEX_ALPHABETIC_INDEX.containsMatchIn(encoded.source))
    }

    @Test
    fun `expected string macro is defined only when requested`() {
        val plain = EngineControlSequenceEncoder.encode("hsize", "id")
        val identifier = EngineControlSequenceEncoder.alphabeticIdentifier("id")

        assertNull(plain.expectedMacro)
        assertFalse("\\edef\\cartoucheexpected" in plain.source)

        val expected =
            EngineControlSequenceEncoder.encode(
                "hsize",
                "id",
                includeExpectedString = true,
            )
        assertEquals("\\cartoucheexpected$identifier", expected.expectedMacro)
        assertContains(
            expected.source,
            "\\edef\\cartoucheexpected$identifier" +
                "{\\expandafter\\string\\csname hsize\\endcsname}",
        )
    }

    @Test
    fun `invalid encoder arguments are rejected`() {
        assertFailsWith<IllegalArgumentException> {
            EngineControlSequenceEncoder.encode("foo bar", "id")
        }
        assertFailsWith<IllegalArgumentException> {
            EngineControlSequenceEncoder.encode("foo", "")
        }
    }

    private companion object {
        val REGEX_ALPHABETIC_INDEX = Regex("cartoucheoldcatcode[^\n]+ba")
    }
}
