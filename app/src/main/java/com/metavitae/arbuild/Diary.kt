package com.metavitae.arbuild

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** what happened, in plain words: logcat (tag ARBUILD) and a small text file the tests can read */
object Diary {
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    @Synchronized fun write(ctx: Context, line: String) {
        Log.i("ARBUILD", line)
        runCatching {
            val f = File(ctx.getExternalFilesDir(null), "diary.txt")
            if (f.length() > 200_000) f.delete()
            f.appendText(fmt.format(Date()) + "  " + line + "\n")
        }
    }
}
