package com.arish.admin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.arish.admin.core.UploadFile
import java.io.ByteArrayOutputStream

object Images {
    private const val MAX_SIDE = 1800
    private const val MAX_PDF = 12 * 1024 * 1024

    /** Turns any picked photo into an upright JPEG well under the site's 4 MB limit. */
    fun photo(ctx: Context, uri: Uri, field: String, index: Int): UploadFile {
        val raw = read(ctx, uri, 60 * 1024 * 1024)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val src = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: error("That file is not a readable photo.")
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(src.width, src.height))
        val m = Matrix().apply { postScale(scale, scale); postRotate(ExifInterface(raw.inputStream()).rotationDegrees.toFloat()) }
        val turned = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        // JPEG has no transparency; put see-through covers on white instead of black.
        val flat = Bitmap.createBitmap(turned.width, turned.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(turned, 0f, 0f, null) }
        val out = ByteArrayOutputStream().also { flat.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return UploadFile(field, "photo$index.jpg", "image/jpeg", out.toByteArray())
    }

    fun pdf(ctx: Context, uri: Uri, field: String): UploadFile =
        UploadFile(field, "sample.pdf", "application/pdf", read(ctx, uri, MAX_PDF))

    fun name(ctx: Context, uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "Selected file"

    private fun read(ctx: Context, uri: Uri, limit: Int): ByteArray {
        val out = ByteArrayOutputStream(); val buf = ByteArray(64 * 1024)
        (ctx.contentResolver.openInputStream(uri) ?: error("Could not open the file.")).use { s ->
            while (true) {
                val n = s.read(buf); if (n < 0) break
                out.write(buf, 0, n)
                check(out.size() <= limit) { "That file is too large (limit ${limit / 1024 / 1024} MB)." }
            }
        }
        return out.toByteArray()
    }
}
