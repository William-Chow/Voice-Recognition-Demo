package com.kotlin.voice.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.kotlin.voice.R
import com.kotlin.voice.notes.Note
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.browser_not_found, Toast.LENGTH_SHORT).show()
    }
}

internal fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        "package:${context.packageName}".toUri(),
    )
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.speech_error, Toast.LENGTH_SHORT).show()
    }
}

internal fun shareText(context: Context, text: String) {
    if (text.isBlank()) return
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.share_via)))
}

/**
 * Writes every note into one .txt file and hands it to the share sheet (Drive, email, Files…).
 * The file lives in the cache, readable only through a one-off FileProvider grant.
 */
internal fun exportNotes(context: Context, notes: List<Note>) {
    if (notes.isEmpty()) {
        Toast.makeText(context, R.string.export_empty, Toast.LENGTH_SHORT).show()
        return
    }
    val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
    val body = notes.joinToString(separator = "\n\n----------\n\n") { note ->
        val date = DateUtils.formatDateTime(
            context,
            note.updatedAt,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME,
        )
        "$date\n\n${note.text.trim()}"
    }
    val uri = try {
        val dir = File(context.cacheDir, EXPORT_DIR).apply { mkdirs() }
        // One export at a time: older ones would only pile up in the cache.
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "tutur-notes-$stamp.txt")
        file.writeText(body, Charsets.UTF_8)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    } catch (_: IOException) {
        Toast.makeText(context, R.string.export_failed, Toast.LENGTH_SHORT).show()
        return
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "Tutur notes $stamp")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.export_notes)))
}

/** "14:05" for today, "3 Dec" this year, "3 Dec 2025" before that. */
internal fun formatNoteDate(context: Context, millis: Long, now: Long = System.currentTimeMillis()): String {
    val flags = when {
        DateUtils.isToday(millis) -> DateUtils.FORMAT_SHOW_TIME
        sameYear(millis, now) -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR
        else -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_YEAR
    }
    return DateUtils.formatDateTime(context, millis, flags)
}

private fun sameYear(a: Long, b: Long): Boolean {
    val format = SimpleDateFormat("yyyy", Locale.ROOT)
    return format.format(Date(a)) == format.format(Date(b))
}

private const val EXPORT_DIR = "exports"
