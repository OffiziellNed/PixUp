package com.offiziellned.pixup

import android.graphics.Bitmap

fun interface ProgressListener {
    fun onProgress(done: Int, total: Int)
}

object Native {
    init {
        System.loadLibrary("pixup")
    }

    @JvmStatic external fun gpuCount(): Int

    @JvmStatic external fun upscale(
        paramPath: String,
        modelPath: String,
        scale: Int,
        prepadding: Int,
        maxTile: Int,
        input: Bitmap,
        output: Bitmap,
        listener: ProgressListener?
    ): Int
}
