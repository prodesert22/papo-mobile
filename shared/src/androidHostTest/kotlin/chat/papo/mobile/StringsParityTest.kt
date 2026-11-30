package chat.papo.mobile

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Os três `strings.xml` (português, o padrão; inglês; espanhol) dizem a mesma coisa em chaves e em `%1$s`/`%1$d`: uma string que
 * falta cairia no português, e um marcador a menos ou a mais quebraria o texto em tempo de execução. Lê os arquivos direto, sem
 * passar pelos recursos do Compose.
 */
class StringsParityTest {
    private val root = File("src/commonMain/composeResources")
    private val placeholder = Regex("""%\d+\$[sd]""")

    /** Cada recurso (string ou plural) com os marcadores do texto, e no plural os de cada quantidade. */
    private fun load(dir: String): Map<String, List<String>> {
        val file = File(root, "$dir/strings.xml")
        assertTrue(file.exists(), "esperava ${file.absolutePath}")
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = LinkedHashMap<String, List<String>>()
        val nodes = document.documentElement.childNodes
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as? Element ?: continue
            val name = element.getAttribute("name")
            when (element.tagName) {
                "string" -> out[name] = marks(element.textContent)
                "plurals" -> {
                    val items = element.getElementsByTagName("item")
                    out[name] = (0 until items.length).map { (items.item(it) as Element).getAttribute("quantity") }.sorted()
                }
            }
        }
        return out
    }

    private fun marks(text: String): List<String> = placeholder.findAll(text).map { it.value }.sorted().toList()

    @Test
    fun inglesEEspanholTemAsMesmasChavesDoPortugues() {
        val pt = load("values")
        for (dir in listOf("values-en", "values-es")) {
            val other = load(dir)
            assertEquals(emptyList(), (pt.keys - other.keys).sorted(), "$dir não tem")
            assertEquals(emptyList(), (other.keys - pt.keys).sorted(), "$dir tem a mais")
        }
    }

    @Test
    fun cadaTextoTemOsMesmosMarcadoresDoPortugues() {
        val pt = load("values")
        for (dir in listOf("values-en", "values-es")) {
            val other = load(dir)
            val different = pt.filter { (key, value) -> other[key] != value }.keys.sorted()
            assertEquals(emptyList(), different, "$dir: marcadores diferentes")
        }
    }

    @Test
    fun nenhumTextoFicaEmBranco() {
        for (dir in listOf("values", "values-en", "values-es")) {
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(root, "$dir/strings.xml"))
            val strings = document.getElementsByTagName("string")
            val blank = (0 until strings.length).map { strings.item(it) as Element }.filter { it.textContent.isBlank() }.map { it.getAttribute("name") }
            assertEquals(emptyList(), blank, "$dir: texto em branco")
        }
    }
}
