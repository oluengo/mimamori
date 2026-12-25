package io.github.oluengo.mimamori

import android.content.Context
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Dates and times as they are written in the phone's language, always with seconds. */
object Dates {
    /** "17:42:07" */
    fun time(context: Context, at: Long) = format(context, if (DateFormat.is24HourFormat(context)) "Hms" else "hms", at)

    /** "Friday, December 25, 2026" */
    fun day(context: Context, at: Long) = format(context, "EEEEdMMMMyyyy", at).replaceFirstChar { it.titlecase(locale(context)) }

    /** "Dec 25" */
    fun shortDay(context: Context, at: Long) = format(context, "dMMM", at)

    /** What is written on the recordings: "25/12/2026  17:42:07". */
    fun stamp(context: Context) = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale(context), "ddMMyyyy") + "  HH:mm:ss", locale(context))

    private fun locale(context: Context): Locale = context.resources.configuration.locales[0]

    private fun format(context: Context, parts: String, at: Long): String =
        SimpleDateFormat(DateFormat.getBestDateTimePattern(locale(context), parts), locale(context)).format(Date(at))
}
