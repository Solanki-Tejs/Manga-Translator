package com.example.mangatranslator.core.modelmanager

import android.os.StatFs
import java.io.File

/**
 * Reports available internal storage space in bytes for pre-download checks.
 */
fun interface StorageSpaceProvider {
    fun availableBytes(directory: File): Long
}

class AndroidStorageSpaceProvider : StorageSpaceProvider {
    override fun availableBytes(directory: File): Long {
        val target = if (directory.exists()) directory else directory.parentFile ?: directory
        target.mkdirs()
        return StatFs(target.absolutePath).availableBytes
    }
}
