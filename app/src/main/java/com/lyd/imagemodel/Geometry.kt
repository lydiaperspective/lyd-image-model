package com.lyd.imagemodel

import java.util.Locale
import kotlin.math.*

data class Pt(val x: Double, val y: Double) {
    fun distance(other: Pt) = hypot(x - other.x, y - other.y)
}
data class Bounds(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width get() = right - left
    val height get() = bottom - top
}
fun bounds(points: List<Pt>): Bounds = Bounds(
    points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y }
)
fun area(points: List<Pt>): Double = points.indices.sumOf { i ->
    val a = points[i]; val b = points[(i + 1) % points.size]
    a.x * b.y - b.x * a.y
} / 2.0

fun validQuad(p: List<Pt>): Boolean {
    if (p.size != 4 || p.any { !it.x.isFinite() || !it.y.isFinite() } || abs(area(p)) < 100.0) return false
    val crosses = p.indices.map { i ->
        val a = p[i]; val b = p[(i+1)%4]; val c = p[(i+2)%4]
        (b.x-a.x)*(c.y-b.y)-(b.y-a.y)*(c.x-b.x)
    }
    // TL, TR, BR, BL in screen coordinates, with positive winding.
    return crosses.all { it > 1.0 } && p.indices.all { p[it].distance(p[(it+1)%4]) > 10 }
}

data class Calibration(val a: Pt, val b: Pt, val knownMm: Double, val factor: Double = 1.0) {
    val mmPerPixel get() = knownMm * factor / a.distance(b)
    val valid get() = knownMm.isFinite() && knownMm > 0 && factor.isFinite() && factor > 0 &&
        a.distance(b).isFinite() && a.distance(b) >= 5 && mmPerPixel.isFinite() && mmPerPixel > 0
}

data class Model(val loops: List<List<Pt>>) {
    init {
        require(loops.isNotEmpty() && loops.all { it.size >= 3 && abs(area(it)) > 1e-8 &&
            it.all { p -> p.x.isFinite() && p.y.isFinite() } })
    }
    val bounds = bounds(loops.flatten())
    val width get() = bounds.width
    val height get() = bounds.height
    fun normalized(): Model = Model(loops.map { loop -> loop.map { Pt(it.x-bounds.left, it.y-bounds.top) } })
    fun svg(): String {
        val m = normalized()
        val path = m.loops.joinToString(" ") { loop ->
            "M " + loop.joinToString(" L ") { "${fmt(it.x)} ${fmt(it.y)}" } + " Z"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<svg xmlns="http://www.w3.org/2000/svg" width="${fmt(m.width)}mm" height="${fmt(m.height)}mm" viewBox="0 0 ${fmt(m.width)} ${fmt(m.height)}">
  <path d="$path" fill="#000000" fill-rule="evenodd"/>
</svg>
"""
    }
    fun dxf(): String {
        val m = normalized()
        return buildString {
            fun pair(code: Int, value: Any) { append(code).append('\n').append(value).append('\n') }
            pair(0,"SECTION"); pair(2,"HEADER"); pair(9,"\$ACADVER"); pair(1,"AC1015")
            pair(9,"\$INSUNITS"); pair(70,4); pair(9,"\$MEASUREMENT"); pair(70,1)
            pair(0,"ENDSEC"); pair(0,"SECTION"); pair(2,"ENTITIES")
            for (loop in m.loops) {
                pair(0,"LWPOLYLINE"); pair(100,"AcDbEntity"); pair(8,"0"); pair(100,"AcDbPolyline")
                pair(90,loop.size); pair(70,1)
                for (p in loop) { pair(10,fmt(p.x)); pair(20,fmt(m.height-p.y)) }
            }
            pair(0,"ENDSEC"); pair(0,"EOF")
        }
    }
}
fun fmt(n: Double): String = String.format(Locale.US, "%.6f", n).trimEnd('0').trimEnd('.').let { if (it == "-0") "0" else it }
fun makeModel(loops: List<List<Pt>>, calibration: Calibration): Model {
    require(calibration.valid) { "Choose two ruler marks at least 5 image pixels apart and enter a positive distance." }
    return Model(loops.map { l -> l.map { p -> Pt(p.x*calibration.mmPerPixel, p.y*calibration.mmPerPixel) } })
}
private fun pointSegment(p: Pt, a: Pt, b: Pt): Double {
    val dx = b.x-a.x; val dy = b.y-a.y
    val len = dx*dx+dy*dy
    val t = if (len == 0.0) 0.0 else (((p.x-a.x)*dx+(p.y-a.y)*dy)/len).coerceIn(0.0,1.0)
    return hypot(p.x-a.x-t*dx, p.y-a.y-t*dy)
}
// Iterative Douglas-Peucker, split a closed ring into two open paths first.
private fun simplifyOpen(p: List<Pt>, tolerance: Double): List<Pt> {
    if (p.size <= 2) return p
    val keep = BooleanArray(p.size)
    keep[0] = true; keep[p.lastIndex] = true
    val stack = ArrayDeque<Pair<Int, Int>>()
    stack.add(0 to p.lastIndex)
    while (stack.isNotEmpty()) {
        val (a,b) = stack.removeLast()
        var far = tolerance; var index = -1
        for (i in a+1 until b) {
            val d = pointSegment(p[i],p[a],p[b])
            if (d > far) { far=d; index=i }
        }
        if (index >= 0) { keep[index]=true; stack.add(a to index); stack.add(index to b) }
    }
    return p.filterIndexed { i,_ -> keep[i] }
}
fun simplifyLoop(p: List<Pt>, tolerance: Double): List<Pt> {
    if (p.size < 4 || tolerance <= 0) return p
    val split = (1..p.lastIndex).maxBy { p[it].distance(p.first()) }
    val out = simplifyOpen(p.subList(0,split+1),tolerance).dropLast(1) +
        simplifyOpen(p.subList(split,p.size)+p.first(),tolerance).dropLast(1)
    return if (out.size >= 3 && abs(area(out)) > 0.1 && area(out)*area(p)>0) out else p
}

// Extract a single 4-connected foreground component, then its exterior and interior rings.
// Coordinates are on pixel edges rather than pixel centers; one pixel is one square unit.
fun traceComponent(argb: IntArray, w: Int, h: Int, seed: Pt, threshold: Int): List<List<Pt>> {
    require(w > 0 && h > 0 && argb.size == w*h && threshold in 0..255)
    val sx = floor(seed.x).toInt(); val sy = floor(seed.y).toInt()
    require(sx in 0 until w && sy in 0 until h) { "Tap inside the object." }
    fun isForeground(i: Int): Boolean {
        val c = argb[i]
        return (c ushr 24) >= 128 && minOf((c ushr 16) and 255,(c ushr 8) and 255,c and 255) < threshold
    }
    val start = sy*w+sx
    require(isForeground(start)) { "That pixel matches the background. Tap a darker part of the object or increase sensitivity." }
    val selected = BooleanArray(w*h)
    val queue = IntArray(w*h)
    var head=0; var tail=1
    queue[0]=start; selected[start]=true
    fun add(i: Int) { if (!selected[i] && isForeground(i)) { selected[i]=true; queue[tail++]=i } }
    while (head<tail) {
        val i=queue[head++]; val x=i%w; val y=i/w
        if (x>0) add(i-1)
        if (x<w-1) add(i+1)
        if (y>0) add(i-w)
        if (y<h-1) add(i+w)
    }
    require(tail >= 4) { "Selected region is too small." }
    val stride=w+1
    val edges=ByteArray(stride*(h+1))
    fun edge(x: Int,y: Int,d: Int) {
        val idx=y*stride+x
        edges[idx]=(edges[idx].toInt() or (1 shl d)).toByte()
    }
    for (n in 0 until tail) {
        val i=queue[n]; val x=i%w; val y=i/w
        if (y==0 || !selected[i-w]) edge(x,y,0)
        if (x==w-1 || !selected[i+1]) edge(x+1,y,1)
        if (y==h-1 || !selected[i+w]) edge(x+1,y+1,2)
        if (x==0 || !selected[i-1]) edge(x,y+1,3)
    }
    val delta=intArrayOf(1,stride,-1,-stride)
    val loops=mutableListOf<List<Pt>>()
    for (v in edges.indices) {
        while (edges[v].toInt()!=0) {
            val ring=mutableListOf<Pt>()
            var cur=v
            var d=Integer.numberOfTrailingZeros(edges[v].toInt())
            do {
                ring.add(Pt((cur%stride).toDouble(),(cur/stride).toDouble()))
                edges[cur]=(edges[cur].toInt() and (1 shl d).inv()).toByte()
                cur+=delta[d]
                if (cur==v) break
                val dirs=intArrayOf((d+1)%4,d,(d+3)%4,(d+2)%4)
                d=dirs.firstOrNull { (edges[cur].toInt() and (1 shl it))!=0 }
                    ?: error("Could not close the selected outline.")
            } while (true)
            if (ring.size>=4 && abs(area(ring))>=1.0) {
                // Remove collinear pixel edges without changing geometry.
                val corners=ring.filterIndexed { i,b ->
                    val a=ring[(i+ring.size-1)%ring.size]; val c=ring[(i+1)%ring.size]
                    (b.x-a.x)*(c.y-b.y)!=(b.y-a.y)*(c.x-b.x)
                }
                if (corners.size>=3) loops.add(corners)
            }
        }
    }
    require(loops.isNotEmpty()) { "No closed outline found." }
    require(loops.sumOf { it.size } < 250_000) { "Outline is very noisy; adjust sensitivity or trace manually." }
    return loops.sortedByDescending { abs(area(it)) }
}
