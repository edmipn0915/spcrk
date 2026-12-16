package com.spcrk.app.domain.schedule

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 5 欄位 cron（分 時 日 月 週），純 Kotlin、可單元測試。
 *
 * 支援：`*`、步長（`/n`）、`a-b`、`a-b/n`、`a/n`（從 a 到欄位上限、步長 n）、`a,b,c`。
 * 週日可用 0 或 7。標準語義：日（DOM）與週（DOW）**同時受限**時取 OR，否則兩者都要符合。
 */
object CronSchedule {

    data class Parsed(
        val minutes: Set<Int>,
        val hours: Set<Int>,
        val daysOfMonth: Set<Int>,
        val months: Set<Int>,
        val daysOfWeek: Set<Int>
    ) {
        val domRestricted: Boolean get() = daysOfMonth.size != 31
        val dowRestricted: Boolean get() = daysOfWeek.size != 7
    }

    private val DOMAIN = listOf(0..59, 0..23, 1..31, 1..12, 0..7)

    /** 搜尋上限：5 年，足以找到閏年 2 月 29 日的年度 cron（例如 2025-03-01 → 2028-02-29）。 */
    private const val HORIZON_YEARS = 5L

    /** DST 重複小時最多需要往後推進幾個「本地」候選（正常 1～2 次即結束，僅作保險）。 */
    private const val MAX_EPOCH_ADVANCES = 10_000

    fun parse(expression: String): Parsed? {
        val fields = expression.trim().split(Regex("\\s+"))
        if (fields.size != 5) return null
        val sets = fields.mapIndexed { index, field -> parseField(field, DOMAIN[index]) ?: return null }
        val dow = sets[4].map { if (it == 7) 0 else it }.toSet()
        return Parsed(sets[0], sets[1], sets[2], sets[3], dow)
    }

    fun isValid(expression: String): Boolean = parse(expression) != null

    /**
     * 下一個本地執行時間（嚴格晚於 [from]）。以「逐日 + 當日取最早符合的時:分」計算，
     * 不再逐分鐘掃描，因此可以把搜尋範圍拉長到 [HORIZON_YEARS] 年而不浪費 CPU。
     */
    fun nextRun(
        expression: String,
        from: LocalDateTime,
        zone: ZoneId = ZoneId.systemDefault()
    ): LocalDateTime? {
        val cron = parse(expression) ?: return null
        return nextLocalRun(cron, from)
    }

    /**
     * 下一個執行的 epoch millis，**保證嚴格大於 [fromEpochMillis]**。
     *
     * 日光節約秋季回撥時本地時間重複一小時：`atZone` 預設把模糊的本地時間解讀成較早的
     * 偏移（第一輪），若 [from] 已落在第二輪，換算出的 epoch 可能 <= from。
     * 此時繼續往後找下一個本地候選，直到 epoch > from 為止。
     */
    fun nextRunEpochMillis(
        expression: String,
        fromEpochMillis: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): Long? {
        val cron = parse(expression) ?: return null
        val from = LocalDateTime.ofInstant(Instant.ofEpochMilli(fromEpochMillis), zone)
        var candidate = nextLocalRun(cron, from) ?: return null
        repeat(MAX_EPOCH_ADVANCES) {
            val zoned = candidate.atZone(zone)
            val epoch = zoned.toInstant().toEpochMilli()
            if (epoch > fromEpochMillis) return epoch
            // 模糊的本地時間（DST 秋季回撥）：atZone 預設選較早偏移；若「同一本地時間的較晚偏移」
            // 仍大於 from，就回傳它，不要無故跳過這一輪。
            val later = zoned.withLaterOffsetAtOverlap()
            val laterEpoch = later.toInstant().toEpochMilli()
            if (laterEpoch != epoch && laterEpoch > fromEpochMillis) return laterEpoch
            candidate = nextLocalRun(cron, candidate) ?: return null
        }
        return null
    }

    private fun nextLocalRun(cron: Parsed, from: LocalDateTime): LocalDateTime? {
        val start = from.plusMinutes(1).withSecond(0).withNano(0)
        val startDate = start.toLocalDate()
        val startMinuteOfDay = start.hour * 60 + start.minute
        val lastDate = startDate.plusYears(HORIZON_YEARS)
        val hours = cron.hours.sorted()
        val minutes = cron.minutes.sorted()
        var date = startDate
        while (!date.isAfter(lastDate)) {
            if (matchesDate(cron, date)) {
                val earliestMinuteOfDay = if (date == startDate) startMinuteOfDay else 0
                for (hour in hours) {
                    for (minute in minutes) {
                        if (hour * 60 + minute >= earliestMinuteOfDay) return date.atTime(hour, minute)
                    }
                }
            }
            date = date.plusDays(1)
        }
        return null
    }

    private fun matchesDate(cron: Parsed, date: LocalDate): Boolean {
        if (date.monthValue !in cron.months) return false
        val dom = date.dayOfMonth in cron.daysOfMonth
        val dow = (date.dayOfWeek.value % 7) in cron.daysOfWeek
        return if (cron.domRestricted && cron.dowRestricted) dom || dow else dom && dow
    }

    private fun parseField(field: String, domain: IntRange): Set<Int>? {
        if (field.isEmpty()) return null
        val values = mutableSetOf<Int>()
        for (part in field.split(',')) {
            if (part.isEmpty()) return null
            val stepSplit = part.split('/')
            if (stepSplit.size > 2) return null
            val hasStep = stepSplit.size == 2
            val step = if (hasStep) stepSplit[1].toIntOrNull() ?: return null else 1
            if (step <= 0) return null
            val base = stepSplit[0]
            val range = when {
                base == "*" -> domain
                base.contains('-') -> {
                    val bounds = base.split('-')
                    if (bounds.size != 2) return null
                    val start = bounds[0].toIntOrNull() ?: return null
                    val end = bounds[1].toIntOrNull() ?: return null
                    start..end
                }
                else -> {
                    val value = base.toIntOrNull() ?: return null
                    // 標準 cron：`a/n` = 從 a 到欄位上限、步長 n；只有 `a`（無步長）才是 {a}
                    if (hasStep) value..domain.last else value..value
                }
            }
            if (range.first < domain.first || range.last > domain.last || range.first > range.last) return null
            var value = range.first
            while (value <= range.last) {
                values += value
                value += step
            }
        }
        return values.takeIf { it.isNotEmpty() }
    }
}
