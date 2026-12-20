package com.inspira.app.recovery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class FilterDate(val zone: ZoneId, val today: LocalDate) {
    companion object {
        fun current(): FilterDate {
            val zone = ZoneId.systemDefault()
            return FilterDate(zone, LocalDate.now(zone))
        }
    }
}

@Composable
internal fun rememberFilterDate(): FilterDate {
    val date by produceState(FilterDate.current()) {
        while (true) {
            delay(30_000)
            value = FilterDate.current()
        }
    }
    return date
}

@Composable
internal fun rememberFilterQueryEngine(entries: List<LibraryEntry>, aliases: TagAliases): FilterQueryEngine? =
    if (entries.size < 400) remember(entries, aliases) { FilterQueryEngine(entries, aliases) } else key(entries, aliases) {
        produceState<FilterQueryEngine?>(null) {
            value = withContext(Dispatchers.Default) {
                val coroutine = currentCoroutineContext()
                FilterQueryEngine(entries, aliases, coroutine::ensureActive)
            }
        }.value
    }

@Composable
internal fun rememberFilterEvaluation(engine: FilterQueryEngine?, filters: MaterialFilters, date: FilterDate): FilterEvaluation? {
    val conditions = if (filters.sort == SortNewest) filters else filters.copy(sort = SortNewest)
    return when {
        engine == null -> null
        !engine.isLarge -> remember(engine, conditions, date) { engine.evaluate(conditions, date.zone, date.today) }
        else -> key(engine, conditions, date) {
            produceState<FilterEvaluation?>(null) {
                value = withContext(Dispatchers.Default) {
                    val coroutine = currentCoroutineContext()
                    engine.evaluate(conditions, date.zone, date.today, coroutine::ensureActive)
                }
            }.value
        }
    }
}

@Composable
internal fun rememberOrderedFilterResults(engine: FilterQueryEngine?, filters: MaterialFilters, date: FilterDate): List<LibraryEntry>? {
    fun results(engine: FilterQueryEngine) = filters.ordered(engine.matching(filters, date.zone, date.today))
    return when {
        engine == null -> null
        !engine.isLarge -> remember(engine, filters, date) { results(engine) }
        else -> key(engine, filters, date) {
            produceState<List<LibraryEntry>?>(null) {
                value = withContext(Dispatchers.Default) {
                    val coroutine = currentCoroutineContext()
                    filters.ordered(engine.matching(filters, date.zone, date.today, coroutine::ensureActive))
                }
            }.value
        }
    }
}
