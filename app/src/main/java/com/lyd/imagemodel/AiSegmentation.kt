package com.lyd.imagemodel

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.roundToInt

// Google Play services downloads the model when needed. No photo is sent to a server by this app.
// Encode confidence as inverted grayscale so the exact same seeded contour algorithm can be used.
suspend fun aiMask(bitmap: Bitmap): IntArray {
    val client=SubjectSegmentation.getClient(
        SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
    )
    try {
        val result=client.process(InputImage.fromBitmap(bitmap,0)).await()
        val mask=result.foregroundConfidenceMask ?: error("AI model is not ready. Try again after its download.")
        val count=bitmap.width*bitmap.height
        require(mask.capacity()>=count) { "AI returned an unsupported mask size." }
        return IntArray(count) { i ->
            val v=((1f-mask.get(i).coerceIn(0f,1f))*255f).roundToInt()
            (0xff shl 24) or (v shl 16) or (v shl 8) or v
        }
    } finally { client.close() }
}
