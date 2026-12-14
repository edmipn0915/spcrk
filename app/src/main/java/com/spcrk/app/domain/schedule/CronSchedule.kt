package com.spcrk.app.domain.schedule

import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 5 欄位 cron（分 時 日 月 週），純 Kotlin、可單元測試。
 *
 * 支援：`*`、步長（`/n`）、`a-b`、`a-b/n`、`a,b,c`。週日可用 0 或 7。
 * 標準語義：日（DOM）與週（DOW）**同時受限**時取 OR，否則兩者都要符合。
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

    fun parse(expression: String): Parsed? {
        val fields = expression.trim().split(Regex("\\s+"))
        if (fields.size != 5) return null
        val sets = fields.mapIndexed { index, field -> parseField(field, DOMAIN[index]) ?: return null }
        val dow = sets[4].map { if (it == 7) 0 else it }.toSet()
        return Parsed(sets[0], sets[1], sets[2], sets[3], dow)
    }

    fun isValid(expression: String): Boolean = parse(expression) != null

    fun nextRun(
        expression: String,
        from: LocalDateTime,
        zone: ZoneId = ZoneId.systemDefault()
    ): LocalDateTime? {
        val cron = parse(expression) ?: return null
        var candidate = from.plusMinutes(1).withSecond(0).withNano(0)
        repeat(MAX_MINUTES) {
            if (matches(cron, candidate)) return candidate
            candidate = candidate.plusMinutes(1)
        }
        return null
    }

    fun nextRunEpochMillis(
        expression: String,
        fromEpochMillis: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): Long? {
        val from = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(fromEpochMillis), zone)
        return nextRun(expression, from, zone)?.atZone(zone)?.toInstant()?.toEpochMilli()
    }

    private fun matches(cron: Parsed, time: LocalDateTime): Boolean {
        if (time.minute !in cron.minutes) return false
        if (time.hour !in cron.hours) return false
        if (time.monthValue !in cron.months) return false
        val dom = time.dayOfMonth in cron.daysOfMonth
        val dow = (time.dayOfWeek.value % 7) in cron.daysOfWeek
        return if (cron.domRestricted && cron.dowRestricted) dom || dow else dom && dow
    }

    private fun parseField(field: String, domain: IntRange): Set<Int>? {
        val values = mutableSetOf<Int>()
        for (part in field.split(',')) {
            val stepSplit = part.split('/')
            if (stepSplit.size > 2) return null
            val step = if (stepSplit.size == 2) stepSplit[1].toIntOrNull() ?: return null else 1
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
                    value..value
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

    private const val MAX_MINUTES = 400 * 24 * 60
}
