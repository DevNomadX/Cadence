package com.example.ui.screens

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.example.R
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.util.Calendar
import kotlin.math.abs

internal const val WELCOME_BACK_AWAY_DAYS_THRESHOLD = 7

/**
 * Coarse local time-of-day blocks keeping greetings calm and deterministic across each window.
 */
enum class GreetingTimeBlock {
    LATE_NIGHT, // 00:00..04:59
    MORNING,    // 05:00..11:59
    AFTERNOON,  // 12:00..16:59
    EVENING,    // 17:00..20:59
    NIGHT;      // 21:00..23:59

    companion object {
        fun fromHour(hourOfDay: Int): GreetingTimeBlock {
            val normalized = ((hourOfDay % 24) + 24) % 24
            return when (normalized) {
                in 0..4 -> LATE_NIGHT
                in 5..11 -> MORNING
                in 12..16 -> AFTERNOON
                in 17..20 -> EVENING
                else -> NIGHT
            }
        }
    }
}

/**
 * Snapshot of the local calendar date and hour used for deterministic greeting & subtitle selection.
 */
@Immutable
data class GreetingDateContext(
    val epochDay: Long,
    val hourOfDay: Int,
    val month: Int,       // 1..12
    val dayOfMonth: Int,  // 1..31
    val dayOfWeek: Int    // Calendar.MONDAY..Calendar.SUNDAY
) {
    val block: GreetingTimeBlock get() = GreetingTimeBlock.fromHour(hourOfDay)
    val isNewYearsDay: Boolean get() = month == 1 && dayOfMonth == 1
    val isFriday: Boolean get() = dayOfWeek == Calendar.FRIDAY
    val isWeekend: Boolean get() = dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY
}

@Immutable
internal data class ResolvedGreetingText(
    @StringRes val resId: Int,
    val formatArgs: List<Any> = emptyList()
)

internal fun currentLocalEpochDay(): Long {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        LocalDate.now().toEpochDay()
    } else {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 12)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        Math.floorDiv(cal.timeInMillis, 86_400_000L)
    }
}

internal fun currentGreetingDateContext(): GreetingDateContext {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val date = LocalDate.now()
        val time = LocalTime.now()
        val calDayOfWeek = when (date.dayOfWeek) {
            DayOfWeek.SUNDAY -> Calendar.SUNDAY
            DayOfWeek.MONDAY -> Calendar.MONDAY
            DayOfWeek.TUESDAY -> Calendar.TUESDAY
            DayOfWeek.WEDNESDAY -> Calendar.WEDNESDAY
            DayOfWeek.THURSDAY -> Calendar.THURSDAY
            DayOfWeek.FRIDAY -> Calendar.FRIDAY
            DayOfWeek.SATURDAY -> Calendar.SATURDAY
        }
        GreetingDateContext(
            epochDay = date.toEpochDay(),
            hourOfDay = time.hour,
            month = date.monthValue,
            dayOfMonth = date.dayOfMonth,
            dayOfWeek = calDayOfWeek
        )
    } else {
        val cal = Calendar.getInstance()
        GreetingDateContext(
            epochDay = currentLocalEpochDay(),
            hourOfDay = cal.get(Calendar.HOUR_OF_DAY),
            month = cal.get(Calendar.MONTH) + 1,
            dayOfMonth = cal.get(Calendar.DAY_OF_MONTH),
            dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        )
    }
}

internal fun sanitizeGreetingName(rawName: String): String {
    val firstLine = rawName
        .replace('\n', ' ')
        .replace('\r', ' ')
        .trim()
        .replace(Regex("\\s+"), " ")
    return firstLine.take(com.example.data.PreferencesRepository.MAX_DISPLAY_NAME_LENGTH)
}

internal fun deterministicSlotIndex(epochDay: Long, block: GreetingTimeBlock, poolSize: Int, salt: Long = 0L): Int {
    if (poolSize <= 1) return 0
    val raw = epochDay * 31L + block.ordinal * 17L + salt
    return (abs(raw) % poolSize.toLong()).toInt()
}

/**
 * Resolves the Home header greeting strictly via Android string resources,
 * deterministic per (local date, time block).
 *
 * Priority:
 * 1. New Year's Day (Jan 1)
 * 2. Welcome back (7+ days away since last recorded visit)
 * 3. Friday (afternoon/evening/night)
 * 4. Weekend (Saturday/Sunday)
 * 5. Time-of-day blocks (21:00–23:59 uses "Winding down?" family instead of "Good night!")
 */
internal fun resolveHomeGreetingRes(
    context: GreetingDateContext,
    displayName: String = "",
    daysSinceLastVisit: Int = 0
): ResolvedGreetingText {
    val cleanName = sanitizeGreetingName(displayName)
    val hasName = cleanName.isNotEmpty()
    val block = context.block

    if (context.isNewYearsDay) {
        return if (hasName) {
            ResolvedGreetingText(R.string.home_greeting_new_year_named, listOf(cleanName))
        } else {
            ResolvedGreetingText(R.string.home_greeting_new_year)
        }
    }

    if (daysSinceLastVisit >= WELCOME_BACK_AWAY_DAYS_THRESHOLD) {
        return if (hasName) {
            ResolvedGreetingText(R.string.home_greeting_welcome_back_named, listOf(cleanName))
        } else {
            ResolvedGreetingText(R.string.home_greeting_welcome_back)
        }
    }

    if (context.isFriday && block != GreetingTimeBlock.LATE_NIGHT && block != GreetingTimeBlock.MORNING) {
        if (hasName) {
            return ResolvedGreetingText(R.string.home_greeting_friday_named, listOf(cleanName))
        }
        val pool = listOf(
            ResolvedGreetingText(R.string.home_greeting_friday),
            ResolvedGreetingText(R.string.home_greeting_friday_2)
        )
        return pool[deterministicSlotIndex(context.epochDay, block, pool.size)]
    }

    if (context.isWeekend && block != GreetingTimeBlock.LATE_NIGHT) {
        if (hasName) {
            return ResolvedGreetingText(R.string.home_greeting_weekend_named, listOf(cleanName))
        }
        val pool = listOf(
            ResolvedGreetingText(R.string.home_greeting_weekend),
            ResolvedGreetingText(R.string.home_greeting_weekend_2)
        )
        return pool[deterministicSlotIndex(context.epochDay, block, pool.size)]
    }

    if (hasName) {
        val namedResId = when (block) {
            GreetingTimeBlock.LATE_NIGHT -> R.string.home_greeting_late_night_named
            GreetingTimeBlock.MORNING -> R.string.home_greeting_morning_named
            GreetingTimeBlock.AFTERNOON -> R.string.home_greeting_afternoon_named
            GreetingTimeBlock.EVENING -> R.string.home_greeting_evening_named
            GreetingTimeBlock.NIGHT -> R.string.home_greeting_night_named
        }
        return ResolvedGreetingText(namedResId, listOf(cleanName))
    }

    val pool = when (block) {
        GreetingTimeBlock.LATE_NIGHT -> listOf(
            ResolvedGreetingText(R.string.home_greeting_late_night),
            ResolvedGreetingText(R.string.home_greeting_late_night_2),
            ResolvedGreetingText(R.string.home_greeting_late_night_3)
        )
        GreetingTimeBlock.MORNING -> listOf(
            ResolvedGreetingText(R.string.home_greeting_morning),
            ResolvedGreetingText(R.string.home_greeting_morning_2),
            ResolvedGreetingText(R.string.home_greeting_morning_3)
        )
        GreetingTimeBlock.AFTERNOON -> listOf(
            ResolvedGreetingText(R.string.home_greeting_afternoon),
            ResolvedGreetingText(R.string.home_greeting_afternoon_2),
            ResolvedGreetingText(R.string.home_greeting_afternoon_3)
        )
        GreetingTimeBlock.EVENING -> listOf(
            ResolvedGreetingText(R.string.home_greeting_evening),
            ResolvedGreetingText(R.string.home_greeting_evening_2),
            ResolvedGreetingText(R.string.home_greeting_evening_3)
        )
        GreetingTimeBlock.NIGHT -> listOf(
            ResolvedGreetingText(R.string.home_greeting_night),
            ResolvedGreetingText(R.string.home_greeting_night_2),
            ResolvedGreetingText(R.string.home_greeting_night_3)
        )
    }
    return pool[deterministicSlotIndex(context.epochDay, block, pool.size)]
}

/**
 * Resolves the concise 1-line real-data subtitle strictly via Android string resources,
 * deterministic per (local date, time block).
 */
internal fun resolveHomeSubtitleRes(
    context: GreetingDateContext,
    trackCount: Int = 0,
    losslessCount: Int = 0,
    favoriteCount: Int = 0,
    daysSinceLastVisit: Int = 0
): ResolvedGreetingText {
    if (context.isNewYearsDay) {
        return ResolvedGreetingText(R.string.home_subtitle_new_year)
    }
    if (daysSinceLastVisit >= WELCOME_BACK_AWAY_DAYS_THRESHOLD) {
        return ResolvedGreetingText(R.string.home_subtitle_welcome_back_days, listOf(daysSinceLastVisit))
    }

    val hasLossless = losslessCount > 0
    val candidates = when (context.block) {
        GreetingTimeBlock.LATE_NIGHT -> buildList {
            add(ResolvedGreetingText(R.string.home_subtitle_late_night_1))
            add(ResolvedGreetingText(R.string.home_subtitle_late_night_2))
            add(ResolvedGreetingText(R.string.home_subtitle_late_night_3))
            if (hasLossless) add(ResolvedGreetingText(R.string.home_subtitle_late_night_lossless))
        }
        GreetingTimeBlock.MORNING -> buildList {
            if (trackCount > 0) add(ResolvedGreetingText(R.string.home_subtitle_tracks_ready, listOf(trackCount)))
            if (favoriteCount > 0) add(ResolvedGreetingText(R.string.home_subtitle_favorites_count, listOf(favoriteCount)))
            add(ResolvedGreetingText(R.string.home_subtitle_morning_1))
            add(ResolvedGreetingText(R.string.home_subtitle_morning_2))
            add(ResolvedGreetingText(R.string.home_subtitle_morning_3))
        }
        GreetingTimeBlock.AFTERNOON -> buildList {
            if (trackCount > 0) add(ResolvedGreetingText(R.string.home_subtitle_offline_ready, listOf(trackCount)))
            if (losslessCount > 0) add(ResolvedGreetingText(R.string.home_subtitle_lossless_count, listOf(losslessCount)))
            if (context.isFriday) add(ResolvedGreetingText(R.string.home_subtitle_friday))
            if (context.isWeekend) add(ResolvedGreetingText(R.string.home_subtitle_weekend))
            add(ResolvedGreetingText(R.string.home_subtitle_afternoon_1))
            add(ResolvedGreetingText(R.string.home_subtitle_afternoon_2))
        }
        GreetingTimeBlock.EVENING -> buildList {
            if (losslessCount > 0) add(ResolvedGreetingText(R.string.home_subtitle_lossless_count, listOf(losslessCount)))
            if (trackCount > 0) add(ResolvedGreetingText(R.string.home_subtitle_offline_ready, listOf(trackCount)))
            if (context.isFriday) add(ResolvedGreetingText(R.string.home_subtitle_friday))
            if (context.isWeekend) add(ResolvedGreetingText(R.string.home_subtitle_weekend))
            add(ResolvedGreetingText(R.string.home_subtitle_evening_1))
            add(ResolvedGreetingText(R.string.home_subtitle_evening_2))
        }
        GreetingTimeBlock.NIGHT -> buildList {
            add(ResolvedGreetingText(R.string.home_subtitle_night_1))
            add(ResolvedGreetingText(R.string.home_subtitle_night_2))
            if (hasLossless) add(ResolvedGreetingText(R.string.home_subtitle_night_lossless))
            else add(ResolvedGreetingText(R.string.home_subtitle_night_3))
        }
    }
    val idx = deterministicSlotIndex(context.epochDay, context.block, candidates.size, salt = 13L)
    return candidates[idx]
}
