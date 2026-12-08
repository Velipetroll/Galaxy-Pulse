package me.ecogaming.heartratemonitor.database

import android.annotation.SuppressLint
import java.text.SimpleDateFormat
import java.util.Date

class HeartRateHistoryEntry(
    val dateTime: Date,
    val heartRateValue: Int,
    val id: Long = -1L
) {

    companion object {
        @SuppressLint("SimpleDateFormat")
        fun createWithString(
            dateTimeString: String,
            heartRateValue: Int,
            id: Long = -1L
        ): HeartRateHistoryEntry {
            val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
            val date: Date = format.parse(dateTimeString) as Date
            return HeartRateHistoryEntry(date, heartRateValue, id)
        }
    }

    @SuppressLint("SimpleDateFormat")
    fun getDateTimeString(): String {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
        return format.format(dateTime)
    }

    @SuppressLint("SimpleDateFormat")
    override fun toString(): String {
        val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm")
        val formattedDate = dateFormat.format(dateTime)
        return "$formattedDate - $heartRateValue bpm"
    }
}
