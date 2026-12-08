package me.ecogaming.heartratemonitor.database

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context

class HeartRateHistory(context: Context) {
    private var database: Storage

    init {
        database = Storage(context)
    }

    fun pushValue(heartRateHistoryEntry: HeartRateHistoryEntry): Long {
        val db = database.writableDatabase
        val values = ContentValues()
        values.put("dateTime", heartRateHistoryEntry.getDateTimeString())
        values.put("heartRateValue", heartRateHistoryEntry.heartRateValue)
        val rowId = db.insert("heartRateHistory", null, values)
        db.close()
        return rowId
    }

    @SuppressLint("Range")
    fun queryList(): ArrayList<HeartRateHistoryEntry> {
        val entries = ArrayList<HeartRateHistoryEntry>()
        val db = database.readableDatabase
        val cursor = db.query("heartRateHistory", null, null, null, null, null, "id DESC")
        while (cursor.moveToNext()) {
            val id = cursor.getLong(cursor.getColumnIndex("id"))
            val dateTimeString = cursor.getString(cursor.getColumnIndex("dateTime"))
            val heartRateValue = cursor.getInt(cursor.getColumnIndex("heartRateValue"))
            entries.add(HeartRateHistoryEntry.createWithString(dateTimeString, heartRateValue, id))
        }
        cursor.close()
        db.close()
        return entries
    }

    fun deleteEntry(id: Long) {
        if (id < 0L) return
        val db = database.writableDatabase
        db.delete("heartRateHistory", "id = ?", arrayOf(id.toString()))
        db.close()
    }

    fun clearList() {
        val db = database.writableDatabase
        db.delete("heartRateHistory", null, null)
        db.close()
    }
}
