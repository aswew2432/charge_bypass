package com.chargeseparation.service

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Ring buffer of the last 50 engine events shown in the collapsible "Log"
 * section of the main screen, so the user can see why bypass turned on or off.
 *
 * Logged: foreground package changes, session start/end, bypass ON/OFF with
 * the reason, root write failures and every restoreNormal() call.
 */
object EventLog {

    data class Entry(val time: String, val message: String)

    private const val MAX_ENTRIES = 50

    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    fun log(message: String) {
        synchronized(this) {
            val entry = Entry(timeFormat.format(Date()), message)
            _entries.value = (_entries.value + entry).takeLast(MAX_ENTRIES)
        }
    }

    /** All entries as "HH:mm:ss.SSS  message" lines (used by "Copy log"). */
    fun format(): String = synchronized(this) {
        _entries.value.joinToString("\n") { "${it.time}  ${it.message}" }
    }
}
