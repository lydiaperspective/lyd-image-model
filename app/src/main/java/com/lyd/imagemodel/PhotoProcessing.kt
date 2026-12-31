package com.lyd.imagemodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import kotlin.math.*

private const val MAX_SIDE=2400

fun loadPhoto(context: Context, uri: Uri): Bitmap {
    return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver,uri)) { decoder,info,_ ->
        // ImageDecoder respects orientation metadata; request a software bitmap for pixel analysis.
        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
        val w=info.size.width; val h=info.size.height
        val scale=min(1.0,MAX_SIDE.toDouble()/max(w,h))
        decoder.setTargetSize(max(1,(w*scale).roundToInt()),max(1,(h*scale).roundToInt()))
    }.let { if (it.config!=Bitmap.Config.ARGB_8888) (it.copy(Bitmap.Config.ARGB_8888,false) ?: error("Unable to decode image pixels.")) else it }
}
fun bitmapPixels(b: Bitmap) = IntArray(b.width*b.height).also { b.getPixels(it,0,b.width,0,0,b.width,b.height) }

// Manual radial correction on the already camera-processed image.
// k=0 is identity. Coordinates are normalized by half the image diagonal.
fun radialCorrect(b: Bitmap, k: Double): Bitmap {
    require(k.isFinite() && k in -0.25..0.25)
    if (abs(k)<0.000001) return b
    val w=b.width; val h=b.height; val cx=(w-1)/2.0; val cy=(h-1)/2.0
    val norm2=(cx*cx+cy*cy).coerceAtLeast(1.0)
    val input=bitmapPixels(b); val output=IntArray(input.size)
    for (y in 0 until h) for (x in 0 until w) {
        val dx=x-cx; val dy=y-cy; val factor=1+k*(dx*dx+dy*dy)/norm2
        val px=cx+dx*factor; val py=cy+dy*factor
        if (px<0 || py<0 || px>w-1 || py>h-1) { output[y*w+x]=Color.WHITE; continue }
        val x0=px.toInt(); val y0=py.toInt()
        val x1=min(w-1,x0+1); val y1=min(h-1,y0+1)
        val fx=px-x0; val fy=py-y0
        val a=input[y0*w+x0]; val c=input[y0*w+x1]; val d=input[y1*w+x0]; val e=input[y1*w+x1]
        fun chan(shift: Int): Int {
            val top=((a ushr shift) and 255)*(1-fx)+((c ushr shift) and 255)*fx
            val bot=((d ushr shift) and 255)*(1-fx)+((e ushr shift) and 255)*fx
            return (top*(1-fy)+bot*fy).roundToInt().coerceIn(0,255)
        }
        output[y*w+x]=Color.argb(chan(24),chan(16),chan(8),chan(0))
    }
    return Bitmap.createBitmap(output,w,h,Bitmap.Config.ARGB_8888)
}

data class Rectification(val bitmap: Bitmap, val mmPerPixel: Double, val origin: Pt)

// Use the same planar homography for every pixel, not just a crop of the reference.
fun rectify(b: Bitmap, quad: List<Pt>, widthMm: Double, heightMm: Double): Rectification {
    require(validQuad(quad)) { "Tap four distinct corners in clockwise order: top-left, top-right, bottom-right, bottom-left." }
    require(widthMm.isFinite() && heightMm.isFinite() && widthMm>0 && heightMm>0 && widthMm/heightMm in 0.01..100.0) {
        "Enter the actual rectangle width and height (mm)." }
    val pxPerMm=(quad[0].distance(quad[1])+quad[2].distance(quad[3]))/2/widthMm
    val dw=(widthMm*pxPerMm).toFloat(); val dh=(heightMm*pxPerMm).toFloat()
    require(dw>=5 && dh>=5 && dw.isFinite() && dh.isFinite()) { "Reference is too small or too narrow." }
    val matrix=Matrix()
    val src=quad.flatMap { listOf(it.x.toFloat(),it.y.toFloat()) }.toFloatArray()
    val dst=floatArrayOf(0f,0f,dw,0f,dw,dh,0f,dh)
    require(matrix.setPolyToPoly(src,0,dst,0,4)) { "Unable to compute perspective correction." }
    val corners=floatArrayOf(0f,0f,b.width.toFloat(),0f,b.width.toFloat(),b.height.toFloat(),0f,b.height.toFloat())
    val values=FloatArray(9).also { matrix.getValues(it) }
    val denominators=(0..3).map { i -> values[6]*corners[2*i]+values[7]*corners[2*i+1]+values[8] }
    require(denominators.all { it>0.02f } || denominators.all { it < -0.02f }) {
        "Perspective is too steep for this photo; take a more overhead picture." }
    matrix.mapPoints(corners)
    val minX=(0..3).minOf { corners[it*2] }; val maxX=(0..3).maxOf { corners[it*2] }
    val minY=(0..3).minOf { corners[it*2+1] }; val maxY=(0..3).maxOf { corners[it*2+1] }
    val w=maxX-minX; val h=maxY-minY
    require(w.isFinite() && h.isFinite() && w>0 && h>0 && max(w,h)/min(w,h)<100f &&
        max(w,h)<MAX_SIDE*30f) { "Correction would stretch the photo too far; retake it closer to overhead." }
    val scale=min(1f,MAX_SIDE/max(w,h))
    matrix.postTranslate(-minX,-minY)
    matrix.postScale(scale,scale)
    val output=Bitmap.createBitmap(max(1,ceil(w*scale).toInt()),max(1,ceil(h*scale).toInt()),Bitmap.Config.ARGB_8888)
    Canvas(output).apply {
        drawColor(Color.WHITE)
        drawBitmap(b,matrix,Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }
    val origin=floatArrayOf(quad[0].x.toFloat(),quad[0].y.toFloat())
    matrix.mapPoints(origin)
    return Rectification(output,1.0/(pxPerMm*scale),Pt(origin[0].toDouble(),origin[1].toDouble()))
}
