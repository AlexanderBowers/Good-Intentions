package com.example.goodintentions.ui.routines

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.example.goodintentions.config.Routine
import java.io.File
import java.io.FileOutputStream

/**
 * File: app/src/main/java/com/example/goodintentions/ui/routines/RoutineIcons.kt
 *
 * Pictures used as routine icons. A picked photo is cropped to a centered square,
 * shrunk to [SIZE] px and kept in the app's files; the routine stores the file name in
 * [Routine.iconImage]. Places that only show text keep using the routine's emoji.
 */
object RoutineIcons {

    private const val DIR  = "routine_icons"
    private const val SIZE = 256

    private fun dir(context: Context) = File(context.filesDir, DIR)

    fun load(context: Context, name: String?): Bitmap? {
        if (name.isNullOrBlank()) return null
        val file = File(dir(context), name)
        return if (file.isFile) BitmapFactory.decodeFile(file.path) else null
    }

    /** Shows [routine]'s picture in [image] if it has one, otherwise its emoji in [text]. */
    fun bind(text: TextView, image: ImageView, routine: Routine) =
        bind(text, image, routine.emoji, load(text.context, routine.iconImage))

    fun bind(text: TextView, image: ImageView, emoji: String, picture: Bitmap?) {
        text.text = if (picture == null) emoji else ""
        image.setImageBitmap(picture)
        image.visibility = if (picture == null) View.GONE else View.VISIBLE
    }

    /** Copies the picture at [uri] in as an icon. Returns its name, or null if it can't be read. */
    fun importPicture(context: Context, uri: Uri): String? = runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        // Camera photos are often stored sideways with a rotation tag
        val degrees = resolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90  -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        val side = minOf(decoded.width, decoded.height)
        val scale = SIZE.toFloat() / side
        val matrix = Matrix().apply { postScale(scale, scale); postRotate(degrees) }
        val square = Bitmap.createBitmap(
            decoded, (decoded.width - side) / 2, (decoded.height - side) / 2, side, side, matrix, true
        )

        val name = "icon_${System.currentTimeMillis()}.jpg"
        dir(context).mkdirs()
        FileOutputStream(File(dir(context), name)).use { square.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        name
    }.getOrNull()

    /** Deletes stored pictures that no routine uses (replaced, removed, or never saved). */
    fun deleteUnused(context: Context, routines: List<Routine>) {
        val used = routines.mapNotNull { it.iconImage }.toSet()
        dir(context).listFiles()?.filter { it.name !in used }?.forEach { it.delete() }
    }
}
