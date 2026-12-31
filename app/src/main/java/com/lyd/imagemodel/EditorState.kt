package com.lyd.imagemodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.*

enum class TraceMode { WHITE, AI, MANUAL }
class EditorState(app: Application): AndroidViewModel(app) {
    var stage by mutableIntStateOf(0); private set
    var scan by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    var raw by mutableStateOf<Bitmap?>(null); private set
    var lens by mutableStateOf<Bitmap?>(null); private set
    var working by mutableStateOf<Bitmap?>(null); private set
    var distortion by mutableFloatStateOf(0f)
    var appliedDistortion by mutableFloatStateOf(0f); private set
    var quad by mutableStateOf<List<Pt>>(emptyList())
    var rectWidth by mutableStateOf("100")
    var rectHeight by mutableStateOf("50")
    var rect by mutableStateOf<Rectification?>(null); private set
    var ruler by mutableStateOf<List<Pt>>(emptyList())
    var distance by mutableStateOf("100")
    var unit by mutableStateOf("mm")
    var rectScale by mutableStateOf(false)
    var fine by mutableFloatStateOf(0f)
    var mode by mutableStateOf(TraceMode.WHITE); private set
    var threshold by mutableFloatStateOf(220f)
    var confidence by mutableFloatStateOf(.5f)
    var simplification by mutableFloatStateOf(1.5f)
    var seed by mutableStateOf<Pt?>(null); private set
    var autoLoops by mutableStateOf<List<List<Pt>>>(emptyList()); private set
    var manual by mutableStateOf<List<Pt>>(emptyList())
    private var mask: IntArray?=null
    var model by mutableStateOf<Model?>(null); private set
    var views by mutableStateOf<List<Model>>(emptyList()); private set
    var fused by mutableStateOf<FusionResult?>(null); private set
    var pendingCapture by mutableStateOf<Uri?>(null)
    var pendingExport by mutableStateOf<Model?>(null)
    private var pixels: IntArray?=null

    val mmPerPixel: Double?
        get() {
            if(rectScale) return rect?.mmPerPixel?.times(1+fine/100.0)
            if(ruler.size!=2) return null
            val known=positive(distance)?.times(when(unit) { "cm"->10.0; "in"->25.4; else->1.0 }) ?: return null
            return Calibration(ruler[0],ruler[1],known,1+fine/100.0).takeIf { it.valid }?.mmPerPixel
        }
    val contours: List<List<Pt>> get() = if(mode==TraceMode.MANUAL) {
        if(manual.size>=3 && abs(area(manual))>1e-8) listOf(manual) else emptyList()
    } else autoLoops.map { simplifyLoop(it,simplification.toDouble()) }
    private fun positive(text: String) = text.replace(',','.').toDoubleOrNull()?.takeIf { it.isFinite() && it>0 && it<=100_000 }
    private fun task(block: suspend () -> Unit) {
        if(busy) return
        busy=true; error=null
        viewModelScope.launch {
            try { block() }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { error=e.message ?: "Something went wrong. Try again." }
            finally { busy=false }
        }
    }
    fun chooseScanMode(value: Boolean) {
        if(views.isNotEmpty() && !value) return
        scan=value
    }
    fun load(uri: Uri) = task {
        val photo=withContext(Dispatchers.IO) { loadPhoto(getApplication(),uri) }
        raw=photo; lens=photo; working=photo; appliedDistortion=0f; distortion=0f
        quad=emptyList(); rect=null; clearScale(); stage=1
    }
    fun previewLens() = task {
        val b=raw ?: return@task
        val k=distortion
        val corrected=withContext(Dispatchers.Default) { radialCorrect(b,k.toDouble()) }
        lens=corrected; appliedDistortion=k; quad=emptyList(); rect=null; working=corrected; clearScale()
    }
    fun nextLens() {
        if(distortion!=appliedDistortion) {
            error="Apply the lens adjustment before continuing."; return
        }
        stage=2; error=null
    }
    fun applyRect(skip: Boolean) = task {
        val b=lens ?: return@task
        if(skip && scan) error("Registered scan views need four reference corners.")
        val was=rect
        if(skip) {
            if(was!=null || working!==b) { working=b; rect=null; clearScale() }
        } else {
            val w=positive(rectWidth) ?: error("Enter the rectangle width in millimetres.")
            val h=positive(rectHeight) ?: error("Enter the rectangle height in millimetres.")
            val result=withContext(Dispatchers.Default) { rectify(b,quad,w,h) }
            rect=result; working=result.bitmap; clearScale(); rectScale=true
        }
        stage=3
    }
    private fun clearScale() {
        ruler=emptyList(); rectScale=false; fine=0f; clearTrace()
    }
    private fun clearTrace() {
        manual=emptyList(); autoLoops=emptyList(); model=null; seed=null; mask=null; pixels=null
    }
    fun nextScale() {
        if(mmPerPixel==null || mmPerPixel!! <= 0 || !mmPerPixel!!.isFinite()) {
            error="Set a valid scale using the ruler or reference rectangle."; return
        }
        stage=4; error=null
    }
    fun chooseMode(value: TraceMode) {
        if(mode==value) return
        mode=value; autoLoops=emptyList(); seed=null; manual=emptyList(); model=null; error=null
    }
    fun trace(p: Pt) {
        if(mode==TraceMode.MANUAL) { manual=manual+p; return }
        seed=p; autoLoops=emptyList(); model=null
        task {
            val b=working ?: return@task
            val kind=mode; val t=if(kind==TraceMode.AI) ((1f-confidence)*255).roundToInt().coerceIn(1,254) else threshold.roundToInt()
            val data=if(kind==TraceMode.AI) {
                mask ?: withContext(Dispatchers.Default) { aiMask(b) }.also { mask=it }
            } else pixels ?: withContext(Dispatchers.Default) { bitmapPixels(b) }.also { pixels=it }
            autoLoops=withContext(Dispatchers.Default) { traceComponent(data,b.width,b.height,p,t) }
        }
    }
    fun retrace() { seed?.let(::trace) }
    fun review() {
        val scale=mmPerPixel ?: return
        try {
            val loops=contours
            require(loops.isNotEmpty()) { "Trace a closed outline first." }
            val origin=rect?.origin ?: Pt(0.0,0.0)
            model=Model(loops.map { l -> l.map { p -> Pt((p.x-origin.x)*scale,(p.y-origin.y)*scale) } })
            stage=5; error=null
        } catch(e:Exception) { error=e.message ?: "Invalid outline." }
    }
    fun addView() {
        if(!scan || views.size>=9 || rect==null || !rectScale) return
        val m=model ?: return
        views=views+m; fused=null
        clearPhoto(); stage=6
        if(views.size>=3) fuse()
    }
    fun fuse() = task {
        val list=views
        fused=withContext(Dispatchers.Default) { fuseViews(list) }
    }
    fun removeLast() {
        if(views.isEmpty()) return
        views=views.dropLast(1); fused=null; error=null
        if(views.size>=3) fuse()
    }
    private fun clearPhoto() {
        raw=null; lens=null; working=null; quad=emptyList(); rect=null; clearScale(); pendingCapture=null
    }
    fun nextPhoto() { clearPhoto(); stage=0; error=null }
    fun reset() {
        clearPhoto(); views=emptyList(); fused=null; scan=false; stage=0; error=null
        rectWidth="100"; rectHeight="50"
    }
    fun back() {
        if(busy) return
        error=null
        when(stage) {
            1 -> { clearPhoto(); stage=if(views.isEmpty()) 0 else 6 }
            2 -> stage=1
            3 -> stage=2
            4 -> stage=3
            5 -> stage=4
            6 -> stage=0
            else -> if(views.isNotEmpty()) stage=6
        }
    }
    fun returnToScan() { if (views.isNotEmpty()) stage=6 }
}
