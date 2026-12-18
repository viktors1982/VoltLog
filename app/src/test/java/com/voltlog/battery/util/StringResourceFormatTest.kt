package com.voltlog.battery.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Automated guard against runtime `UnknownFormatConversionException` / `MissingFormatArgumentException`
 * crashes (such as unescaped literal `%` inside formatted strings) and EN/LV string/plural parity drift.
 *
 * Parses both `res/values/strings.xml` and `res/values-lv/strings.xml` and executes real JVM
 * `String.format(...)` on every formatted `<string>` and `<plurals>` entry in EN & LV locales.
 */
class StringResourceFormatTest {

    private val positionalPlaceholderRegex =
        Regex("""%(\d+)\$[-#+ 0,(]*\d*(?:\.\d+)?([bBhHsScCdoxXeEfgGaAtT])""")

    private fun locateResFile(relativePath: String): File {
        val candidates = listOf(
            File("src/main/res/$relativePath"),
            File("app/src/main/res/$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from cwd=${File(".").absolutePath}")
    }

    private data class ParsedResources(
        val strings: Map<String, Pair<String, Boolean>>, // name -> (text, formatted)
        val plurals: Map<String, Map<String, String>>    // name -> (quantity -> text)
    )

    private fun parseXml(file: File): ParsedResources {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val root = doc.documentElement
        val strings = LinkedHashMap<String, Pair<String, Boolean>>()
        val plurals = LinkedHashMap<String, Map<String, String>>()

        val nodes = root.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            when (node.tagName) {
                "string" -> {
                    val name = node.getAttribute("name")
                    val formatted = node.getAttribute("formatted") != "false"
                    strings[name] = node.textContent to formatted
                }
                "plurals" -> {
                    val name = node.getAttribute("name")
                    val items = LinkedHashMap<String, String>()
                    val children = node.getElementsByTagName("item")
                    for (j in 0 until children.length) {
                        val item = children.item(j) as Element
                        items[item.getAttribute("quantity")] = item.textContent
                    }
                    plurals[name] = items
                }
            }
        }
        return ParsedResources(strings, plurals)
    }

    private fun buildDummyArgs(text: String): Array<Any> {
        val matches = positionalPlaceholderRegex.findAll(text.replace("%%", "")).toList()
        if (matches.isEmpty()) return emptyArray()
        val maxIndex = matches.maxOf { it.groupValues[1].toInt() }
        val args = Array<Any>(maxIndex) { "X" }
        for (m in matches) {
            val idx = m.groupValues[1].toInt() - 1
            val conv = m.groupValues[2].lowercase(Locale.US)
            args[idx] = when (conv) {
                "d", "o", "x" -> 42
                "f", "e", "g", "a" -> 12.34
                "b" -> true
                "c" -> 'A'
                else -> "sample"
            }
        }
        return args
    }

    @Test
    fun englishAndLatvianStringsAndPlurals_haveExactParityAndFormatWithoutThrowing() {
        val en = parseXml(locateResFile("values/strings.xml"))
        val lv = parseXml(locateResFile("values-lv/strings.xml"))

        assertTrue("Expected >600 EN strings", en.strings.size > 600)
        assertEquals("EN and LV string keys must match exactly", en.strings.keys, lv.strings.keys)
        assertEquals("EN and LV plurals keys must match exactly", en.plurals.keys, lv.plurals.keys)

        val locales = listOf(
            Triple("EN", en, Locale.US),
            Triple("LV", lv, Locale.forLanguageTag("lv-LV"))
        )

        for ((lang, parsed, locale) in locales) {
            // 1. Validate every formatted string that contains positional placeholders
            for ((key, pair) in parsed.strings) {
                val (text, formatted) = pair
                if (!formatted) continue
                val args = buildDummyArgs(text)
                if (args.isNotEmpty()) {
                    try {
                        val out = String.format(locale, text, *args)
                        assertTrue("Formatted output empty for $lang/$key", out.isNotEmpty())
                    } catch (t: Throwable) {
                        fail("String.format CRASH on $lang string '$key' ($text): ${t::class.simpleName}: ${t.message}")
                    }
                }
            }

            // 2. Validate every plural entry with real String.format
            for ((key, items) in parsed.plurals) {
                assertTrue("Plural $lang/$key must have 'other' quantity", "other" in items)
                for ((qty, text) in items) {
                    val args = buildDummyArgs(text)
                    try {
                        if (args.isNotEmpty()) {
                            val out = String.format(locale, text, *args)
                            assertTrue(out.isNotEmpty())
                        }
                    } catch (t: Throwable) {
                        fail("String.format CRASH on $lang plural '$key[$qty]' ($text): ${t::class.simpleName}: ${t.message}")
                    }
                }
            }
        }

        // 3. Verify EN & LV positional placeholder signatures match for every formatted string
        for (key in en.strings.keys) {
            val enText = en.strings.getValue(key).first
            val lvText = lv.strings.getValue(key).first
            val enSig = positionalPlaceholderRegex.findAll(enText.replace("%%", ""))
                .map { it.groupValues[1] to it.groupValues[2].lowercase(Locale.US) }
                .sortedBy { it.first.toInt() }
                .toList()
            val lvSig = positionalPlaceholderRegex.findAll(lvText.replace("%%", ""))
                .map { it.groupValues[1] to it.groupValues[2].lowercase(Locale.US) }
                .sortedBy { it.first.toInt() }
                .toList()
            assertEquals("Placeholder signature mismatch for key '$key'", enSig, lvSig)
        }
    }
}
