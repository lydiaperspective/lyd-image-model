package com.lyd.imagemodel

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.*

private val outlineColor=Color(0xFF00C8B1)
private val markerColor=Color(0xFFF9A825)
private data class Fit(val scale: Float, val origin: Offset) {
    fun screen(p: Pt)=origin+Offset((p.x*scale).toFloat(),(p.y*scale).toFloat())
    fun image(p: Offset)=Pt(((p.x-origin.x)/scale).toDouble(),((p.y-origin.y)/scale).toDouble())
}
private fun fit(w: Int,h: Int,bw: Int,bh: Int, zoom: Float, pan: Offset): Fit {
    val s=min(w.toFloat()/bw,h.toFloat()/bh)*zoom
    return Fit(s,Offset((w-bw*s)/2,(h-bh*s)/2)+pan)
}

@Composable
fun PhotoCanvas(
    bitmap: Bitmap, key: Int, points: List<Pt>, rings: List<List<Pt>>,
    closedPoints: Boolean, grid: Boolean, seed: Pt?, enabled: Boolean,
    onTap: (Pt)->Unit, onPoint: (Int,Pt)->Unit, modifier: Modifier=Modifier
) {
    val picture=remember(bitmap) { bitmap.asImageBitmap() }
    var zoom by remember(bitmap,key) { mutableFloatStateOf(1f) }
    var pan by remember(bitmap,key) { mutableStateOf(Offset.Zero) }
    val currentPoints by rememberUpdatedState(points)
    val tap by rememberUpdatedState(onTap)
    val move by rememberUpdatedState(onPoint)
    val active by rememberUpdatedState(enabled)
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp)).background(Color(0xFF172B30))
            .pointerInput(bitmap,key) {
                awaitEachGesture {
                    val first=awaitFirstDown(requireUnconsumed=false)
                    if(!active) return@awaitEachGesture
                    val start=first.position
                    var prev=start
                    var changed=false
                    var multitouch=false
                    var target=currentPoints.indices.minByOrNull {
                        fit(size.width,size.height,bitmap.width,bitmap.height,zoom,pan).screen(currentPoints[it]).minus(start).getDistance()
                    }?.takeIf {
                        fit(size.width,size.height,bitmap.width,bitmap.height,zoom,pan).screen(currentPoints[it]).minus(start).getDistance()<26.dp.toPx()
                    }
                    fun inside(p: Pt)=p.x>=0 && p.y>=0 && p.x<bitmap.width && p.y<bitmap.height
                    fun clamp(p: Pt)=Pt(p.x.coerceIn(0.0,bitmap.width-1.0),p.y.coerceIn(0.0,bitmap.height-1.0))
                    do {
                        val event=awaitPointerEvent()
                        if(!active) break
                        val pressed=event.changes.filter { it.pressed }
                        if(pressed.size>=2) {
                            val centroid=event.calculateCentroid(useCurrent=false)
                            val old=fit(size.width,size.height,bitmap.width,bitmap.height,zoom,pan)
                            val newZoom=(zoom*event.calculateZoom()).coerceIn(1f,8f)
                            if(centroid.x.isFinite() && centroid.y.isFinite()) {
                                val at=old.image(centroid)
                                zoom=newZoom
                                val centered=fit(size.width,size.height,bitmap.width,bitmap.height,zoom,Offset.Zero)
                                pan=centroid+event.calculatePan()-centered.screen(at)
                            }
                            if(zoom==1f) pan=Offset.Zero
                            multitouch=true; changed=true; target=null
                            event.changes.forEach { it.consume() }
                        } else if(!multitouch && pressed.size==1) {
                            val pos=pressed.first().position
                            if(!changed && (pos-start).getDistance()>viewConfiguration.touchSlop) changed=true
                            if(changed) {
                                if(target!=null && target in currentPoints.indices) {
                                    move(target,clamp(fit(size.width,size.height,bitmap.width,bitmap.height,zoom,pan).image(pos)))
                                } else if(zoom>1f) pan+=pos-prev
                                pressed.first().consume()
                            }
                            prev=pos
                        }
                    } while(event.changes.any { it.pressed })
                    if(!changed && !multitouch && active) {
                        val p=fit(size.width,size.height,bitmap.width,bitmap.height,zoom,pan).image(start)
                        if(inside(p)) {
                            if(target!=null) move(target, p) else tap(p)
                        }
                    }
                }
            }) {
            val f=fit(size.width.roundToInt(),size.height.roundToInt(),bitmap.width,bitmap.height,zoom,pan)
            drawImage(picture, dstOffset=IntOffset(f.origin.x.roundToInt(),f.origin.y.roundToInt()),
                dstSize=IntSize(max(1,(bitmap.width*f.scale).roundToInt()),max(1,(bitmap.height*f.scale).roundToInt())))
            if(grid) {
                val w=bitmap.width*f.scale; val h=bitmap.height*f.scale
                for(i in 1..7) {
                    val x=f.origin.x+w*i/8; val y=f.origin.y+h*i/8
                    drawLine(Color.White.copy(alpha=.65f),Offset(x,f.origin.y),Offset(x,f.origin.y+h),1.dp.toPx())
                    drawLine(Color.White.copy(alpha=.65f),Offset(f.origin.x,y),Offset(f.origin.x+w,y),1.dp.toPx())
                }
            }
            for(r in rings) {
                if(r.isEmpty()) continue
                val p=Path().apply { r.forEachIndexed { i,v -> val q=f.screen(v); if(i==0) moveTo(q.x,q.y) else lineTo(q.x,q.y) };close() }
                drawPath(p,outlineColor,style=Stroke(2.dp.toPx()))
            }
            for(i in 1 until points.size) drawLine(markerColor,f.screen(points[i-1]),f.screen(points[i]),2.dp.toPx())
            if(closedPoints && points.size>2) drawLine(markerColor,f.screen(points.last()),f.screen(points.first()),2.dp.toPx())
            for((i,p) in points.withIndex()) {
                val at=f.screen(p)
                drawCircle(Color.Black,10.dp.toPx(),at)
                drawCircle(markerColor,8.dp.toPx(),at)
                drawCircle(Color.Black,2.dp.toPx(),at)
                drawIntoCanvas { canvas ->
                    val paint=android.graphics.Paint(3).apply {
                        textSize=13.dp.toPx(); color=android.graphics.Color.WHITE
                        typeface=android.graphics.Typeface.DEFAULT_BOLD
                        setShadowLayer(2f,0f,0f,android.graphics.Color.BLACK)
                    }
                    canvas.nativeCanvas.drawText((i+1).toString(),at.x+11.dp.toPx(),at.y-9.dp.toPx(),paint)
                }
            }
            seed?.let { drawCircle(outlineColor,6.dp.toPx(),f.screen(it),style=Stroke(2.dp.toPx())) }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Text("Pinch to zoom • drag markers",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick={zoom=1f;pan=Offset.Zero}) { Text("Reset view") }
        }
    }
}

@Composable
fun ModelCanvas(model: Model, modifier: Modifier=Modifier, comparison: List<Model> = emptyList()) {
    val colors=listOf(Color(0xFF78909C),Color(0xFFD09B56),Color(0xFF818AB5))
    Canvas(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFFF8FBFA))) {
        val b=if(comparison.isEmpty()) model.bounds else bounds(comparison.flatMap { it.loops.flatten() }+model.loops.flatten())
        val pad=28.dp.toPx()
        val s=min((size.width-2*pad).coerceAtLeast(1f)/b.width,(size.height-2*pad).coerceAtLeast(1f)/b.height).toFloat()
        val off=Offset((size.width-(b.width*s).toFloat())/2,(size.height-(b.height*s).toFloat())/2)
        fun xy(p: Pt)=off+Offset(((p.x-b.left)*s).toFloat(),((p.y-b.top)*s).toFloat())
        val aim=30.dp.toPx()/s
        val power=10.0.pow(floor(log10(aim.toDouble())))
        val step=power*listOf(1,2,5,10).first { it*power>=aim }
        var gx=ceil(b.left/step)*step
        while(gx<=b.right) { val x=xy(Pt(gx,b.top)).x; drawLine(Color(0xFFD7E7E5),Offset(x,0f),Offset(x,size.height));gx+=step }
        var gy=ceil(b.top/step)*step
        while(gy<=b.bottom) { val y=xy(Pt(b.left,gy)).y;drawLine(Color(0xFFD7E7E5),Offset(0f,y),Offset(size.width,y));gy+=step }
        fun shape(m:Model)=Path().apply {
            fillType=PathFillType.EvenOdd
            for(l in m.loops) {
                l.forEachIndexed { i,p -> val q=xy(p); if(i==0) moveTo(q.x,q.y) else lineTo(q.x,q.y) };close()
            }
        }
        val p=shape(model)
        drawPath(p,Color(0xFFB1DFD5))
        comparison.forEachIndexed { i,m -> drawPath(shape(m),colors[i%colors.size].copy(alpha=.5f),style=Stroke(1.dp.toPx())) }
        drawPath(p,Color(0xFF225C55),style=Stroke(1.5.dp.toPx()))
        drawIntoCanvas { canvas ->
            val paint=android.graphics.Paint(3).apply { color=android.graphics.Color.DKGRAY; textSize=12.dp.toPx() }
            canvas.nativeCanvas.drawText("Grid: ${fmt(step)} mm",10.dp.toPx(),size.height-10.dp.toPx(),paint)
        }
    }
}
