/**
 * Executable checks over the Android-free product logic.
 *
 * Run with tools/domain_check/run.sh. Failures here are real product findings,
 * not harness noise - see the FAIL lines and README.md for scope.
 */
import com.inspira.app.data.*
import com.inspira.app.domain.*
import kotlin.system.exitProcess

var fails = 0
fun check(name: String, ok: Boolean, detail: String = "") {
    if (ok) println("  ok    $name")
    else { fails++; println("  FAIL  $name ${if (detail.isNotEmpty()) "-> $detail" else ""}") }
}

fun main() {
    println("=== корпус поиска против отображаемой библиотеки ===")
    val shown = ReferenceFixtureRepository.savedLibrary.map { it.id.value }.toSet()
    val home = ReferenceFixtureRepository.saved.map { it.id.value }.toSet()
    val union = shown + home
    println("  Сохранённое показывает: ${shown.size} -> $shown")
    println("  Home показывает:        ${home.size} -> $home")
    println("  объединение по id:      ${union.size} -> $union")
    println("  только в Home:          ${home - shown}")
    println("  только в Сохранённом:   ${shown - home}")

    println()
    println("=== поиск: базовое ===")
    val d = LocalLibrarySearch.search("дизайн")
    println("  'дизайн' -> материалов ${d.materials.size}, тем ${d.topics.size}")
    d.materials.forEach { println("      ${it.id.value}: ${it.tags.map(Tag::value)}") }
    check("'дизайн' находит материалы", d.materials.isNotEmpty())
    check("'дизайн' находит тему Дизайн", d.topics.any { it.name == "Дизайн" })

    println()
    println("=== поиск: возвращает ли он невидимые пользователю материалы ===")
    val all = LocalLibrarySearch.search("и")   // широкий запрос
    val reachable = LocalLibrarySearch.search("а").materials.map { it.id.value }.toSet() +
                    all.materials.map { it.id.value }.toSet()
    val ghosts = reachable - shown
    println("  достижимо поиском: $reachable")
    println("  НЕ показано в Сохранённом: $ghosts")
    check("поиск не выдаёт материалы вне библиотеки", ghosts.isEmpty(), "призраки: $ghosts")

    println()
    println("=== поиск: русская морфология ===")
    val cases = listOf(
        "дизайн" to true, "дизайна" to true, "дизайну" to true,
        "дизайном" to true, "дизайне" to true,
        "горы" to true, "гора" to true, "горах" to true,
        "рецепты" to true, "рецептов" to true,
    )
    for ((q, expect) in cases) {
        val n = LocalLibrarySearch.search(q).let { it.materials.size + it.topics.size }
        val got = n > 0
        check("'$q' что-то находит", got == expect, "результатов $n")
    }

    println()
    println("=== фильтры Сохранённого ===")
    val lib = ReferenceFixtureRepository.savedLibrary
    for (f in SavedLibraryFilter.entries) {
        val r = filterSavedLibrary(lib, f)
        println("  ${f.labelRu.padEnd(18)} ${r.size} -> ${r.map { it.id.value }}")
    }
    val sum = SavedLibraryFilter.entries.filter { it != SavedLibraryFilter.ALL }
        .sumOf { filterSavedLibrary(lib, it).size }
    println("  сумма непустых фильтров = $sum, всего в библиотеке = ${lib.size}")
    check("ALL возвращает всё", filterSavedLibrary(lib, SavedLibraryFilter.ALL).size == lib.size)
    check("Карусели непусты", filterSavedLibrary(lib, SavedLibraryFilter.CAROUSEL).isNotEmpty())

    println()
    println("=== сортировка ===")
    val newest = sortSavedLibrary(lib, SavedLibrarySort.NEWEST_FIRST).map { it.id.value }
    val oldest = sortSavedLibrary(lib, SavedLibrarySort.OLDEST_FIRST).map { it.id.value }
    check("OLDEST_FIRST инвертирует", oldest == newest.reversed())
    check("toggled() возвращается к себе", SavedLibrarySort.NEWEST_FIRST.toggled().toggled() == SavedLibrarySort.NEWEST_FIRST)
    check("колонок в сетке 2..3", savedLibraryColumns(SavedLibraryView.GRID) in 2..3,
          "GRID=${savedLibraryColumns(SavedLibraryView.GRID)} LIST=${savedLibraryColumns(SavedLibraryView.LIST)}")


    // ---- индексы тегов и похожих материалов ----

    val idxLib = ReferenceFixtureRepository.savedLibrary
    val idxHome = ReferenceFixtureRepository.saved
    val idxLibIds = idxLib.map { it.id.value }.toSet()

    println("=== три разных корпуса в трёх файлах ===")
    val searchCorpus = (idxLib + idxHome).map { it.id.value }.distinct()
    val tagCorpus = (idxLib + idxHome).map { it.id.value }.distinct()
    println("  LocalLibrarySearch:   ${searchCorpus.size} материалов (savedLibrary + saved)")
    println("  TagLibraryIndex:      ${tagCorpus.size} материалов (savedLibrary + saved)")
    println("  RelatedMaterialIndex: ${idxLib.size} материалов (только savedLibrary)")
    check("все три используют один корпус", searchCorpus.size == idxLib.size,
          "поиск/теги видят ${searchCorpus.size}, похожие — ${idxLib.size}")

    println()
    println("=== счётчики тегов: не раздуты ли дубликатами ===")
    val sums = TagLibraryIndex.summaries()
    sums.take(8).forEach { println("  ${it.tag.padEnd(18)} ${it.materialCount}") }
    // #эстетика есть у morning (Home) и morning-coffee (Сохранённое) — это один материал
    val aesthetic = sums.firstOrNull { it.tag == "#эстетика" }
    val aestheticInLib = idxLib.count { m -> m.tags.any { it.value == "#эстетика" } }
    println("  #эстетика: индекс говорит ${aesthetic?.materialCount}, в библиотеке реально $aestheticInLib")
    check("счётчик #эстетика равен числу материалов в библиотеке",
          aesthetic?.materialCount == aestheticInLib,
          "индекс ${aesthetic?.materialCount} vs библиотека $aestheticInLib")

    val inflated = sums.filter { s ->
        val real = idxLib.count { m -> m.tags.any { "#" + it.value.removePrefix("#").lowercase() == s.tag } }
        s.materialCount > real
    }
    println("  теги с завышенным счётчиком: ${inflated.map { it.tag + "=" + it.materialCount }}")
    check("ни один счётчик не завышен", inflated.isEmpty(), "${inflated.size} тегов")

    println()
    println("=== materialsFor возвращает только материалы библиотеки ===")
    val tagGhosts = sums.flatMap { s -> TagLibraryIndex.materialsFor(s.tag).map { it.id.value } }
        .distinct().filterNot { it in idxLibIds }
    println("  призраки из тегов: $tagGhosts")
    check("теги не ведут на материалы вне библиотеки", tagGhosts.isEmpty(), "$tagGhosts")

    println()
    println("=== похожие материалы: для каждой карточки библиотеки ===")
    var empties = 0
    idxLib.forEach { m ->
        val rel = RelatedMaterialIndex.forMaterial(m)
        if (rel.isEmpty()) empties++
        println("  ${m.id.value.padEnd(16)} -> ${rel.size}: ${rel.map { it.id.value }}")
    }
    check("у каждого материала есть похожие (Detail рисует 2 карточки)", empties == 0,
          "$empties материалов без похожих")

    println()
    println("=== поиск по тегу из экрана Теги реально что-то находит ===")
    val broken = sums.filter { LocalLibrarySearch.search(it.tag).materials.isEmpty() }
    println("  теги, по которым поиск пуст: ${broken.map { it.tag }}")
    check("каждый тег из индекса находится поиском", broken.isEmpty(), "${broken.size} тегов")
    println()
    println(if (fails == 0) "ИТОГ: все проверки прошли" else "ИТОГ: провалов $fails")
    if (fails > 0) exitProcess(1)
}
