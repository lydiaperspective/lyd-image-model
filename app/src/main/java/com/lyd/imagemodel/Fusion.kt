package com.lyd.imagemodel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.*

data class FusionResult(val model: Model, val gridMm: Double, val agreement: Double)

// Each view is already projected onto the same reference plane in millimetres,
// with the reference's physical top-left as the shared origin.
fun fuseViews(views: List<Model>): FusionResult {
    require(views.size in 3..9)
    val b=bounds(views.flatMap { it.loops.flatten() })
    val step=max(0.05,max(b.width,b.height)/1500.0)
    val w=ceil(b.width/step).toInt()+4; val h=ceil(b.height/step).toInt()+4
    require(w>=5 && h>=5 && w.toLong()*h<3_000_000) { "Invalid scan extent." }
    val count=IntArray(w*h)
    val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    val canvas=Canvas(bitmap)
    val paint=Paint().apply { color=Color.BLACK; style=Paint.Style.FILL; isAntiAlias=false }
    for (view in views) {
        canvas.drawColor(Color.WHITE)
        val path=Path().apply { fillType=Path.FillType.EVEN_ODD }
        for (loop in view.loops) {
            loop.forEachIndexed { i,p ->
                val x=((p.x-b.left)/step+2).toFloat(); val y=((p.y-b.top)/step+2).toFloat()
                if(i==0) path.moveTo(x,y) else path.lineTo(x,y)
            }
            path.close()
        }
        canvas.drawPath(path,paint)
        val pixels=bitmapPixels(bitmap)
        for (i in pixels.indices) if (pixels[i]==Color.BLACK) count[i]++
    }
    bitmap.recycle()
    val votes=views.size/2+1
    val union=count.count { it>0 }; val unanimous=count.count { it==views.size }
    val pixels=IntArray(count.size) { if(count[it]>=votes) Color.BLACK else Color.WHITE }
    // Find the largest supported connected region instead of a stray mask pixel.
    val seen=BooleanArray(count.size)
    val queue=IntArray(count.size)
    var best=-1; var bestCount=0; var consensusCount=0
    for (i in pixels.indices) {
        if (pixels[i]!=Color.BLACK || seen[i]) continue
        var head=0; var tail=1; queue[0]=i; seen[i]=true
        fun add(j: Int) { if(!seen[j] && pixels[j]==Color.BLACK) { seen[j]=true; queue[tail++]=j } }
        while(head<tail) {
            val p=queue[head++]; val x=p%w; val y=p/w
            if(x>0) add(p-1); if(x<w-1) add(p+1); if(y>0) add(p-w); if(y<h-1) add(p+w)
        }
        consensusCount+=tail
        if(tail>bestCount) { best=i; bestCount=tail }
    }
    require(bestCount>=4 && unanimous>0 && bestCount>=0.85*consensusCount) {
        "Views do not align into one object. Check reference corners, dimensions and selected outlines."
    }
    val loops=traceComponent(pixels,w,h,Pt((best%w).toDouble()+.5,(best/w).toDouble()+.5),128)
        .map { simplifyLoop(it,0.8).map { p -> Pt((p.x-2)*step+b.left,(p.y-2)*step+b.top) } }
    return FusionResult(Model(loops),step,unanimous.toDouble()/union)
}
