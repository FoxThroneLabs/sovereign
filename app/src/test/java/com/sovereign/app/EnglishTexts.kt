package com.sovereign.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.rules.ExternalResource

/**
 * Unit tests run without Android, so [tr] has nowhere to look its texts up and gives "".
 * A test class with this rule gets the app's real English texts from res/values:
 *
 *     @get:Rule val texts = EnglishTexts()
 */
class EnglishTexts : ExternalResource() {

    override fun before() {
        L10n.testTexts = { id ->
            val name = names[id] ?: error("No text has the id $id")
            texts[name] ?: error("$name is not in res/values")
        }
    }

    override fun after() {
        L10n.testTexts = null
    }

    private companion object {
        val names: Map<Int, String> by lazy {
            R.string::class.java.fields.filter { it.type == Int::class.javaPrimitiveType }
                .associate { it.getInt(null) to it.name }
        }

        val texts: Map<String, String> by lazy {
            val found = mutableMapOf<String, String>()
            // Gradle runs unit tests from the app module's folder.
            File("src/main/res/values").listFiles { f -> f.extension == "xml" }.orEmpty().forEach { file ->
                val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                    .getElementsByTagName("string")
                for (i in 0 until nodes.length) {
                    val node = nodes.item(i)
                    found[node.attributes.getNamedItem("name").nodeValue] = plain(node.textContent)
                }
            }
            found
        }

        /** Android's own escapes: \' \" \@ \? \\ and \n, \t, \uXXXX. */
        fun plain(raw: String): String =
            Regex("""\\(u([0-9a-fA-F]{4})|.)""").replace(raw) { m ->
                val code = m.groupValues[2]
                when {
                    code.isNotEmpty() -> code.toInt(16).toChar().toString()
                    m.groupValues[1] == "n" -> "\n"
                    m.groupValues[1] == "t" -> "\t"
                    else -> m.groupValues[1]
                }
            }
    }
}
