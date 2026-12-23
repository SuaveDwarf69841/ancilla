package com.ancilla.core

import android.content.Context
import java.io.File

/**
 * Photos you show Leaf. They can't go in the encrypted databases, because the camera and the model need plain
 * files, so each one is deleted as soon as Leaf has answered. This is Leaf's own copy; your gallery isn't touched.
 */
object Photos {
    private fun dir(ctx: Context) = File(ctx.cacheDir, "photos")

    fun fresh(ctx: Context) = File(dir(ctx).apply { mkdirs() }, "leaf-${System.currentTimeMillis()}.jpg")

    /** Clears up after a question that never finished. A new photo is left alone: the camera may still be writing it. */
    fun tidy(ctx: Context) {
        val old = System.currentTimeMillis() - 60 * 60_000L
        dir(ctx).listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
    }
}
