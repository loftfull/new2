package com.inspira.app.recovery

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

internal fun savedDayBounds(
    first: Long?,
    last: Long?,
    zone: ZoneId = ZoneId.systemDefault(),
): Pair<Long?, Long?> {
    fun boundary(pickerMillis: Long, extraDays: Long): Long = Instant.ofEpochMilli(pickerMillis)
        .atOffset(ZoneOffset.UTC).toLocalDate().plusDays(extraDays)
        .atStartOfDay(zone).toInstant().toEpochMilli()
    return first?.let { boundary(it, 0) } to last?.let { boundary(it, 1) }
}
