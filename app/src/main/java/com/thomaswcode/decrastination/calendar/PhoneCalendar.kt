package com.thomaswcode.decrastination.calendar

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import com.thomaswcode.decrastination.learn.CalendarReader
import java.time.ZoneId

/**
 * The calendar provider on the phone, as [CalendarWriter] uses it (NF-07): the app's events, known by their URI
 * ([AppEvents]): the deadlines' all-day events written (D-174), and the app's events taken out of a calendar still to clear
 * with the copies a sync brought back of them (D-43); and the calendar watched for changes. Events are written free (so a
 * read never counts them busy, though the calendar's left out of reading anyway, DX-13), with no reminders of their own,
 * in one batch.
 */
class PhoneCalendar(private val context: Context) : CalendarProvider {
    /** A calendar on the phone, and whether events can be added to it. */
    data class DeviceCalendar(val id: Long, val name: String, val account: String, val writable: Boolean)

    override fun allowed(): Boolean = allowed(context)

    override fun apply(calendarId: Long, zone: ZoneId, inserts: List<AppEvents.Desired>, updates: List<Pair<Long, AppEvents.Desired>>, deletes: List<Long>, copies: List<AppEvents.Existing>) {
        val ops = ArrayList<ContentProviderOperation>()
        inserts.forEach { ops += ContentProviderOperation.newInsert(Events.CONTENT_URI).withValues(values(calendarId, it, zone)).build() }
        updates.forEach { (id, want) ->
            ops += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(Events.CONTENT_URI, id)).withValues(values(calendarId, want, zone)).build()
        }
        deletes.forEach {
            ops += ContentProviderOperation.newDelete(Events.CONTENT_URI).withSelection(
                "${Events._ID} = ? AND ${Events.CALENDAR_ID} = ? AND ${Events.CUSTOM_APP_PACKAGE} = ?",
                arrayOf(it.toString(), calendarId.toString(), context.packageName),
            ).build()
        }
        // A note added between the query and this batch belongs to the owner.
        copies.forEach {
            ops += ContentProviderOperation.newDelete(Events.CONTENT_URI).withSelection(
                "${Events._ID} = ? AND ${Events.CALENDAR_ID} = ? AND ${Events.CUSTOM_APP_PACKAGE} IS NULL AND ${Events.CUSTOM_APP_URI} IS NULL " +
                    "AND ${Events.TITLE} = ? AND ${Events.DESCRIPTION} = ? AND ${Events.DTSTART} = ? AND ${Events.DTEND} = ?",
                arrayOf(it.id.toString(), calendarId.toString(), it.title, it.description, it.start.toString(), it.end.toString()),
            ).build()
        }
        if (ops.isNotEmpty()) context.contentResolver.applyBatch(CalendarContract.AUTHORITY, ops)
    }

    override fun existing(calendarId: Long): List<AppEvents.Existing> {
        val projection = arrayOf(Events._ID, Events.CUSTOM_APP_URI, Events.DTSTART, Events.DTEND, Events.TITLE, Events.DESCRIPTION)
        val selection = "${Events.CALENDAR_ID} = ? AND ${Events.CUSTOM_APP_PACKAGE} = ? AND ${Events.DELETED} = 0"
        val found = mutableListOf<AppEvents.Existing>()
        context.contentResolver.query(Events.CONTENT_URI, projection, selection, arrayOf(calendarId.toString(), context.packageName), null)?.use { c ->
            while (c.moveToNext()) found += AppEvents.Existing(c.getLong(0), c.getString(1).orEmpty(), c.getLong(2), c.getLong(3), c.getString(4).orEmpty(), c.getString(5).orEmpty())
        }
        return found
    }

    override fun deleteOwn(calendarId: Long) {
        context.contentResolver.delete(Events.CONTENT_URI, "${Events.CALENDAR_ID} = ? AND ${Events.CUSTOM_APP_PACKAGE} = ?", arrayOf(calendarId.toString(), context.packageName))
    }

    override fun unmarked(calendarId: Long): List<AppEvents.Existing> {
        val projection = arrayOf(Events._ID, Events.DTSTART, Events.DTEND, Events.TITLE, Events.DESCRIPTION)
        val selection = "${Events.CALENDAR_ID} = ? AND ${Events.CUSTOM_APP_PACKAGE} IS NULL AND ${Events.CUSTOM_APP_URI} IS NULL AND ${Events.DELETED} = 0"
        val found = mutableListOf<AppEvents.Existing>()
        context.contentResolver.query(Events.CONTENT_URI, projection, selection, arrayOf(calendarId.toString()), null)?.use { c ->
            while (c.moveToNext()) {
                val description = c.getString(4).orEmpty()
                if (AppEvents.looksWritten(description)) found += AppEvents.Existing(c.getLong(0), "", c.getLong(1), c.getLong(2), c.getString(3).orEmpty(), description, marked = false)
            }
        }
        return found
    }

    override fun watch(onChange: () -> Unit): Boolean {
        if (!CalendarReader.allowed(context)) return false
        context.contentResolver.registerContentObserver(
            Events.CONTENT_URI,
            true,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = onChange()
            },
        )
        return true
    }

    private fun values(calendarId: Long, want: AppEvents.Desired, zone: ZoneId) = ContentValues().apply {
        put(Events.CALENDAR_ID, calendarId)
        put(Events.TITLE, want.title)
        put(Events.DESCRIPTION, want.description)
        put(Events.DTSTART, want.start)
        put(Events.DTEND, want.end)
        // An all-day event's times are its day's midnights in UTC, and the calendar wants UTC as its zone (D-174).
        put(Events.ALL_DAY, if (want.allDay) 1 else 0)
        put(Events.EVENT_TIMEZONE, if (want.allDay) "UTC" else zone.id)
        put(Events.AVAILABILITY, if (want.busy) Events.AVAILABILITY_BUSY else Events.AVAILABILITY_FREE)
        put(Events.HAS_ALARM, 0)
        put(Events.CUSTOM_APP_PACKAGE, context.packageName)
        put(Events.CUSTOM_APP_URI, want.uri)
    }

    companion object {
        fun allowed(context: Context): Boolean = context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

        /** The phone's calendars, by name, with whether each can be written to. */
        fun calendars(context: Context): List<DeviceCalendar> {
            if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptyList()
            val projection = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.CALENDAR_ACCESS_LEVEL)
            val found = mutableListOf<DeviceCalendar>()
            context.contentResolver.query(Calendars.CONTENT_URI, projection, null, null, "${Calendars.CALENDAR_DISPLAY_NAME} ASC")?.use { c ->
                while (c.moveToNext()) found += DeviceCalendar(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getInt(3) >= Calendars.CAL_ACCESS_CONTRIBUTOR)
            }
            return found
        }
    }
}
