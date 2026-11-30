package chat.papo.mobile

import chat.papo.mobile.media.scrubMp4Location
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Monta caixas de um MP4 para os testes: só o que o percurso olha (tipo, tamanho e o que há dentro). */
internal object Mp4 {
    val POSITION = "+37.7749-122.4194/".encodeToByteArray()

    fun type(name: String) = ByteArray(4) { name[it].code.toByte() }

    fun u32(value: Long) = ByteArray(4) { (value shr (24 - 8 * it)).toByte() }

    fun u64(value: Long) = ByteArray(8) { (value shr (56 - 8 * it)).toByte() }

    private fun join(parts: Array<out ByteArray>) = parts.fold(ByteArray(0)) { all, part -> all + part }

    fun box(name: String, vararg inner: ByteArray): ByteArray {
        val payload = join(inner)
        return u32(8L + payload.size) + type(name) + payload
    }

    /** O mesmo que [box], com o tamanho em 64 bits (`size` = 1 e o `largesize` depois do tipo). */
    fun largeBox(name: String, vararg inner: ByteArray): ByteArray {
        val payload = join(inner)
        return u32(1) + type(name) + u64(16L + payload.size) + payload
    }

    /** A caixa de tamanho 0: vai até o fim de quem a contém. */
    fun boxToEnd(name: String, vararg inner: ByteArray): ByteArray = u32(0) + type(name) + join(inner)

    /** `©xyz` do QuickTime: o tamanho do texto, o idioma e a posição ISO 6709. */
    fun xyz(): ByteArray = box("©xyz", byteArrayOf(0, POSITION.size.toByte(), 21, -57), POSITION)

    fun loci(): ByteArray = box("loci", ByteArray(4), POSITION)

    /** O item `©xyz` de um `ilst` (iTunes): uma caixa `data` com a posição. */
    fun ilstXyz(): ByteArray = box("©xyz", box("data", ByteArray(8), POSITION))

    fun ftyp(): ByteArray = box("ftyp", "isom".encodeToByteArray(), ByteArray(4), "isom".encodeToByteArray())

    fun mdat(size: Int = 100): ByteArray = box("mdat", ByteArray(size) { (it + 1).toByte() })

    fun hdlr(): ByteArray = box("hdlr", ByteArray(8), "mdir".encodeToByteArray(), ByteArray(12))

    /** A `meta` do ISO: uma caixa "completa", com quatro bytes de versão e flags antes das filhas. */
    fun isoMeta(vararg inner: ByteArray): ByteArray = box("meta", ByteArray(4), *inner)

    /** A `meta` do QuickTime: as filhas começam logo depois do cabeçalho. */
    fun quickTimeMeta(vararg inner: ByteArray): ByteArray = box("meta", *inner)

    /** [inner] dentro de [levels] caixas `udta` aninhadas, dentro de `moov`. */
    fun nested(levels: Int, inner: ByteArray): ByteArray {
        var box = inner
        repeat(levels) { box = box("udta", box) }
        return box("moov", box)
    }

    /** Onde começa a primeira caixa de tipo [name] (o tipo vem quatro bytes depois do começo), ou -1. */
    fun startOf(file: ByteArray, name: String): Int {
        val wanted = type(name)
        for (i in 4..file.size - 4) if ((0 until 4).all { file[i + it] == wanted[it] }) return i - 4
        return -1
    }

    fun contains(file: ByteArray, part: ByteArray): Boolean = (0..file.size - part.size).any { at -> part.indices.all { file[at + it] == part[it] } }
}

class Mp4LocationTest {
    private val free = Mp4.type("free")

    /** Passa [file] pelo apagador, numa cópia: devolve se achou alguma localização e o que ficou. */
    private fun scrub(file: ByteArray): Pair<Boolean, ByteArray> {
        val copy = file.copyOf()
        return scrubMp4Location(copy) to copy
    }

    /** Só o que está em [changed] pode ter mudado. */
    private fun assertOnlyChanged(before: ByteArray, after: ByteArray, changed: IntRange) {
        assertEquals(before.size, after.size)
        for (i in before.indices) if (i !in changed) assertEquals(before[i], after[i], "byte $i fora das caixas")
    }

    /** A caixa [box] (que está em [file]) virou `free` do mesmo tamanho, sem a posição, e nada fora dela mudou. */
    private fun assertErased(file: ByteArray, after: ByteArray, box: ByteArray, name: String, header: Int = 8) {
        val start = Mp4.startOf(file, name)
        assertContentEquals(free, after.copyOfRange(start + 4, start + 8))
        assertContentEquals(ByteArray(box.size - header), after.copyOfRange(start + header, start + box.size))
        assertOnlyChanged(file, after, start + 4 until start + box.size)
        assertFalse(Mp4.contains(after, Mp4.POSITION))
    }

    @Test
    fun aPosicaoEmUdtaViraFreeDoMesmoTamanhoEZerada() {
        val xyz = Mp4.xyz()
        val file = Mp4.ftyp() + Mp4.box("moov", Mp4.box("mvhd", ByteArray(100)), Mp4.box("udta", xyz)) + Mp4.mdat()

        val (found, after) = scrub(file)

        assertTrue(found)
        assertErased(file, after, xyz, "©xyz")
        // Uma segunda passada não acha mais nada.
        assertFalse(scrubMp4Location(after))
    }

    @Test
    fun aPosicaoNaMetaDoIsoComIlstViraFree() {
        val item = Mp4.ilstXyz()
        val file = Mp4.ftyp() + Mp4.box("moov", Mp4.isoMeta(Mp4.hdlr(), Mp4.box("ilst", item))) + Mp4.mdat()

        val (found, after) = scrub(file)

        assertTrue(found)
        assertErased(file, after, item, "©xyz")
    }

    @Test
    fun aPosicaoNaMetaDoQuickTimeSemVersaoViraFree() {
        val item = Mp4.ilstXyz()
        val file = Mp4.ftyp() + Mp4.box("moov", Mp4.quickTimeMeta(Mp4.hdlr(), Mp4.box("ilst", item))) + Mp4.mdat()

        val (found, after) = scrub(file)

        assertTrue(found)
        assertErased(file, after, item, "©xyz")
    }

    @Test
    fun aMetaDentroDeUdtaTambemEPercorrida() {
        val item = Mp4.ilstXyz()
        val file = Mp4.ftyp() + Mp4.box("moov", Mp4.box("udta", Mp4.isoMeta(Mp4.hdlr(), Mp4.box("ilst", item)))) + Mp4.mdat()

        val (found, after) = scrub(file)

        assertTrue(found)
        assertErased(file, after, item, "©xyz")
    }

    @Test
    fun aCaixaLociDoTresGppViraFree() {
        val loci = Mp4.loci()
        val file = Mp4.ftyp() + Mp4.box("moov", Mp4.box("udta", loci)) + Mp4.mdat()

        val (found, after) = scrub(file)

        assertTrue(found)
        assertErased(file, after, loci, "loci")
    }

    @Test
    fun aPosicaoNoUdtaDeUmaTrilhaViraFree() {
        val xyz = Mp4.xyz()
        val file = Mp4.ftyp() + Mp4.box("moov", Mp4.box("trak", Mp4.box("tkhd", ByteArray(80)), Mp4.box("udta", xyz))) + Mp4.mdat()

        val (found, after) = scrub(file)

        assertTrue(found)
        assertErased(file, after, xyz, "©xyz")
    }

    @Test
    fun moovDepoisDoMdatComDuasLocalizacoesApagaAsDuas() {
        val moov = Mp4.box("moov", Mp4.box("udta", Mp4.xyz(), Mp4.loci()))
        val file = Mp4.ftyp() + Mp4.mdat(5000) + moov

        val (found, after) = scrub(file)

        assertTrue(found)
        assertFalse(Mp4.contains(after, Mp4.POSITION))
        assertEquals(file.size, after.size)
        // O ftyp e o mdat, que vêm antes do moov, ficaram como estavam.
        val before = file.size - moov.size
        assertContentEquals(file.copyOfRange(0, before), after.copyOfRange(0, before))
    }

    @Test
    fun semLocalizacaoNadaMuda() {
        val file = Mp4.ftyp() + Mp4.box("moov", Mp4.box("mvhd", ByteArray(100)), Mp4.box("udta", Mp4.box("name", "camera".encodeToByteArray()))) + Mp4.mdat()

        val (found, after) = scrub(file)

        assertFalse(found)
        assertContentEquals(file, after)
    }

    @Test
    fun oQueNaoEMp4OuEVazioNaoMuda() {
        val empty = ByteArray(0)
        assertFalse(scrubMp4Location(empty))
        val jpegLike = byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70, 0, 1, 1, 0, 0, 1)
        val (found, after) = scrub(jpegLike)
        assertFalse(found)
        assertContentEquals(jpegLike, after)
    }

    @Test
    fun umMdatComBytesQueParecemALocalizacaoNaoETocado() {
        val file = Mp4.ftyp() + Mp4.box("mdat", Mp4.xyz(), Mp4.loci()) + Mp4.box("moov", Mp4.box("mvhd", ByteArray(100)))

        val (found, after) = scrub(file)

        assertFalse(found)
        assertContentEquals(file, after)
    }

    @Test
    fun arquivoCortadoNoMeioDaPosicaoApagaOQueHaDela() {
        val xyz = Mp4.xyz()
        val whole = Mp4.ftyp() + Mp4.box("moov", Mp4.box("udta", xyz)) + Mp4.mdat()
        val start = Mp4.startOf(whole, "©xyz")
        val cut = whole.copyOf(start + 8 + 6) // os tamanhos de moov e udta passam do que sobrou

        val (found, after) = scrub(cut)

        assertTrue(found)
        assertContentEquals(free, after.copyOfRange(start + 4, start + 8))
        assertContentEquals(ByteArray(6), after.copyOfRange(start + 8, start + 14))
        assertEquals(cut.size, after.size)
    }

    @Test
    fun cabecalhoCortadoNaoLancaENaoMuda() {
        val whole = Mp4.ftyp() + Mp4.box("moov", Mp4.box("udta", Mp4.xyz()))
        val start = Mp4.startOf(whole, "©xyz")
        for (size in start until start + 8) {
            val cut = whole.copyOf(size)
            val (found, after) = scrub(cut)
            assertFalse(found, "cortado em $size")
            assertContentEquals(cut, after)
        }
        // Um `size` 1 sem espaço para o `largesize`.
        val large = Mp4.ftyp() + Mp4.u32(1) + Mp4.type("moov") + ByteArray(4)
        assertFalse(scrub(large).first)
    }

    @Test
    fun tamanhoQueEstouraOuPassaDoArquivoValeAteOFim() {
        val xyz = Mp4.xyz()
        for (declared in listOf(0xFFFFFFFFL, 0x80000000L, 9_999_999L)) {
            val file = Mp4.ftyp() + Mp4.box("moov", Mp4.u32(declared) + Mp4.type("udta") + xyz)

            val (found, after) = scrub(file)

            assertTrue(found, "tamanho $declared")
            assertFalse(Mp4.contains(after, Mp4.POSITION), "tamanho $declared")
            assertEquals(file.size, after.size)
        }
    }

    @Test
    fun largesizeValidoEOCabecalhoDeDezesseisBytesNaoEZerado() {
        val xyz = Mp4.xyz()
        val bigUdta = Mp4.ftyp() + Mp4.largeBox("moov", Mp4.largeBox("udta", xyz))
        val (foundInside, afterInside) = scrub(bigUdta)
        assertTrue(foundInside)
        assertErased(bigUdta, afterInside, xyz, "©xyz")

        // A própria posição com cabeçalho de 16 bytes: o `largesize` fica, o resto vira zero.
        val largeXyz = Mp4.largeBox("©xyz", byteArrayOf(0, 18, 21, -57), Mp4.POSITION)
        val file = Mp4.ftyp() + Mp4.box("moov", Mp4.box("udta", largeXyz))
        val (found, after) = scrub(file)
        assertTrue(found)
        assertErased(file, after, largeXyz, "©xyz", header = 16)
        val start = Mp4.startOf(after, "free")
        assertContentEquals(Mp4.u32(1), after.copyOfRange(start, start + 4))
    }

    @Test
    fun largesizeQueNaoCabeNemEntraNoPercurso() {
        val xyz = Mp4.xyz()
        // 2^63 ou mais é negativo como Long; 2^63 - 1 passa do arquivo e vale até o fim.
        val negative = Mp4.ftyp() + Mp4.box("moov", Mp4.u32(1) + Mp4.type("udta") + Mp4.u64(-1L) + xyz)
        val (foundNegative, afterNegative) = scrub(negative)
        assertFalse(foundNegative)
        assertContentEquals(negative, afterNegative)

        val huge = Mp4.ftyp() + Mp4.box("moov", Mp4.u32(1) + Mp4.type("udta") + Mp4.u64(Long.MAX_VALUE) + xyz)
        val (foundHuge, afterHuge) = scrub(huge)
        assertTrue(foundHuge)
        assertFalse(Mp4.contains(afterHuge, Mp4.POSITION))

        // `largesize` menor que o próprio cabeçalho.
        val tiny = Mp4.ftyp() + Mp4.box("moov", Mp4.u32(1) + Mp4.type("udta") + Mp4.u64(10) + xyz)
        val (foundTiny, afterTiny) = scrub(tiny)
        assertFalse(foundTiny)
        assertContentEquals(tiny, afterTiny)
    }

    @Test
    fun tamanhoZeroVaiAteOFimDeQuemAContem() {
        val xyz = Mp4.xyz()
        val moovToEnd = Mp4.ftyp() + Mp4.boxToEnd("moov", Mp4.box("udta", xyz))
        val (foundMoov, afterMoov) = scrub(moovToEnd)
        assertTrue(foundMoov)
        assertErased(moovToEnd, afterMoov, xyz, "©xyz")

        // A própria posição de tamanho 0, a última do udta: o conteúdo todo até o fim do udta é zerado.
        val xyzToEnd = Mp4.boxToEnd("©xyz", byteArrayOf(0, 18, 21, -57), Mp4.POSITION)
        val file = Mp4.ftyp() + Mp4.box("moov", Mp4.box("udta", xyzToEnd)) + Mp4.mdat()
        val (found, after) = scrub(file)
        assertTrue(found)
        assertErased(file, after, xyzToEnd, "©xyz")
    }

    @Test
    fun tamanhoMenorQueOCabecalhoEncerraONivelSemTravar() {
        val xyz = Mp4.xyz()
        for (declared in listOf(2L, 4L, 7L)) {
            // Dali em diante não há como achar a caixa seguinte: nada é tocado e o percurso acaba.
            val file = Mp4.ftyp() + Mp4.box("moov", Mp4.u32(declared) + Mp4.type("udta") + xyz)

            val (found, after) = scrub(file)

            assertFalse(found, "tamanho $declared")
            assertContentEquals(file, after)
        }
    }

    @Test
    fun aDescidaTemTetoDeNiveis() {
        val xyz = Mp4.xyz()
        // moov (nível 1) + k udta: a posição fica no nível k + 1; o teto é 8.
        val atLimit = Mp4.ftyp() + Mp4.nested(levels = 7, inner = xyz)
        assertTrue(scrub(atLimit).first)

        val past = Mp4.ftyp() + Mp4.nested(levels = 8, inner = xyz)
        val (found, after) = scrub(past)
        assertFalse(found)
        assertContentEquals(past, after)

        // Um aninhamento hostil de milhares de níveis não estoura a pilha.
        var deep = xyz
        repeat(5_000) { deep = Mp4.box("udta", deep) }
        val hostile = Mp4.box("moov", deep)
        assertFalse(scrubMp4Location(hostile.copyOf()))
    }

    @Test
    fun muitasCaixasPequenasTerminam() {
        val small = Mp4.box("free")
        val file = ByteArray(small.size * 100_000) { small[it % small.size] }
        assertFalse(scrubMp4Location(file))
    }

    @Test
    fun bytesAlteradosAoAcasoNuncaLancamENuncaMudamOTamanho() {
        val valid = Mp4.ftyp() +
            Mp4.box("moov", Mp4.box("mvhd", ByteArray(100)), Mp4.box("udta", Mp4.xyz(), Mp4.loci()), Mp4.isoMeta(Mp4.hdlr(), Mp4.box("ilst", Mp4.ilstXyz()))) +
            Mp4.mdat()
        val random = Random(20261130)
        repeat(5_000) {
            val file = valid.copyOf(if (random.nextInt(4) == 0) random.nextInt(valid.size + 1) else valid.size)
            repeat(random.nextInt(1, 9)) { if (file.isNotEmpty()) file[random.nextInt(file.size)] = random.nextInt().toByte() }
            val size = file.size

            scrubMp4Location(file)

            assertEquals(size, file.size)
        }
    }
}
