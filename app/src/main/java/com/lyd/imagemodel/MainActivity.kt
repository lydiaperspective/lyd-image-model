package com.lyd.imagemodel

import android.os.Bundle
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity: ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme=lightColorScheme(
                primary=Color(0xFF17695F),onPrimary=Color.White,
                primaryContainer=Color(0xFFD0EEE7),onPrimaryContainer=Color(0xFF0D433C),
                background=Color(0xFFF4F8F7),surface=Color(0xFFF4F8F7),
                secondaryContainer=Color(0xFFE0EBEC),onSurfaceVariant=Color(0xFF425653)
            )) { ImageModelApp(viewModel()) }
        }
    }
}

private val stepNames=listOf("Capture","Lens","Perspective","Scale","Outline","Review")
private val guides=listOf(
    "View 1 • directly overhead. Keep the ruler and rectangular reference visible.",
    "View 2 • move the camera slightly to the left, keeping the object and reference still.",
    "View 3 • move slightly to the right. Keep all four reference corners visible.",
    "Optional view • use another small angle or different diffuse lighting."
)
private fun guide(index:Int)=guides[index.coerceAtMost(guides.lastIndex)]

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageModelApp(s:EditorState) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var resetDialog by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val take=rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri=s.pendingCapture
        s.pendingCapture=null
        if(ok && uri!=null) s.load(uri) else if(ok) s.error="Capture could not be retrieved. Please try again."
    }
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { it?.let(s::load) }
    val saveSvg=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/svg+xml")) { uri ->
        val m=s.pendingExport
        if(uri!=null && m!=null) scope.launch {
            saving=true
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri,"wt")?.bufferedWriter()?.use { it.write(m.svg()) }
                        ?: error("Unable to open destination.")
                }
                saved="SVG saved"
            } catch(e:Exception) { s.error=e.message ?: "Could not save SVG." }
            finally { saving=false;s.pendingExport=null }
        } else s.pendingExport=null
    }
    val saveDxf=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val m=s.pendingExport
        if(uri!=null && m!=null) scope.launch {
            saving=true
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri,"wt")?.bufferedWriter()?.use { it.write(m.dxf()) }
                        ?: error("Unable to open destination.")
                }
                saved="DXF saved"
            } catch(e:Exception) { s.error=e.message ?: "Could not save DXF." }
            finally { saving=false;s.pendingExport=null }
        } else s.pendingExport=null
    }
    fun capture() {
        try {
            val dir=File(context.cacheDir,"captures").apply { mkdirs() }
            // A single temporary file suffices: every accepted frame is decoded immediately.
            val file=File(dir,"capture.jpg")
            file.delete()
            file.createNewFile()
            val uri=FileProvider.getUriForFile(context,"${context.packageName}.photos",file)
            s.pendingCapture=uri
            take.launch(uri)
        } catch(e:Exception) { s.error="Camera unavailable: ${e.message}";s.pendingCapture=null }
    }
    fun export(model:Model,dxf:Boolean) {
        s.pendingExport=model;saved=null
        try {
            if(dxf) saveDxf.launch("object-model.dxf") else saveSvg.launch("object-model.svg")
        } catch(e:Exception) { s.error=e.message ?: "Could not open file picker.";s.pendingExport=null }
    }
    val disabled=s.busy||saving
    BackHandler(enabled=s.stage!=0 || s.views.isNotEmpty() || disabled) { if(!disabled) s.back() }
    if(resetDialog) AlertDialog(onDismissRequest={resetDialog=false},title={Text("Start a new model?")},
        text={Text("Unsaved photos and scan outlines will be discarded. Export your model first if you want to keep it.")},
        confirmButton={TextButton(onClick={s.reset();saved=null;resetDialog=false}) { Text("Start over") }},
        dismissButton={TextButton(onClick={resetDialog=false}) { Text("Cancel") }})
    Scaffold(
        contentWindowInsets=WindowInsets.safeDrawing,
        topBar={
            TopAppBar(title={
                Column {
                    Text("LYD Image Model",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                    Text(if(s.scan) "Multi-photo scan · ${s.views.size} accepted" else "Scaled 2D modelling",style=MaterialTheme.typography.labelSmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },navigationIcon={
                if(s.stage!=0 || s.views.isNotEmpty()) TextButton(onClick={s.back()},enabled=!disabled) { Text("Back") }
            },actions={
                if(s.stage!=0 || s.views.isNotEmpty()) TextButton(onClick={resetDialog=true},enabled=!disabled) { Text("New") }
            })
        }
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(s.stage in 1..5) {
                LinearProgressIndicator(progress={s.stage/5f},modifier=Modifier.fillMaxWidth())
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(stepNames[s.stage],style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text("${s.stage} / 5",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if(s.busy||saving) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if(saving) "Saving model…" else "Processing on device…",style=MaterialTheme.typography.bodySmall)
            }
            s.error?.let { msg ->
                Surface(color=MaterialTheme.colorScheme.errorContainer,shape=RoundedCornerShape(12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text(msg,Modifier.weight(1f),color=MaterialTheme.colorScheme.onErrorContainer,style=MaterialTheme.typography.bodySmall)
                        TextButton(onClick={s.error=null}) { Text("Dismiss") }
                    }
                }
            }
            saved?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary) }
            when(s.stage) {
                0 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(if(s.scan) "Capture scan view ${s.views.size+1}" else "Turn a photo into a model",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                    if(s.views.isEmpty()) {
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            ModeButton("Single photo",!s.scan,!disabled,{s.chooseScanMode(false)},Modifier.weight(1f))
                            ModeButton("Multi-photo",s.scan,!disabled,{s.chooseScanMode(true)},Modifier.weight(1f))
                        }
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            Text(if(s.scan) guide(s.views.size) else "Set up your photo",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                            Text(if(s.scan) "Use 3–9 views of the same flat object. Keep a measured rectangle (paper or ruler of known width and length) fixed beside it. Do not rotate or move the object between photos."
                            else "Place the object on a matte white background with a ruler alongside it. Keep the camera square to the measured surface.")
                            Text("Pixel 10: use the rear 1× camera. Avoid ultrawide, digital zoom, portrait blur and harsh shadows. Keep the entire object and reference in frame.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Button(onClick=::capture,enabled=!disabled && s.views.size<9,modifier=Modifier.fillMaxWidth().height(54.dp)) { Text("Take photo") }
                    OutlinedButton(onClick={pick.launch("image/*")},enabled=!disabled && s.views.size<9,modifier=Modifier.fillMaxWidth().height(50.dp)) { Text("Import photo") }
                    if(s.views.isNotEmpty()) TextButton(onClick={s.returnToScan()},enabled=!disabled,modifier=Modifier.fillMaxWidth()) { Text("Return to accepted views") }
                    Text("Photos and measurements stay on your device. Save SVG or DXF to use your outline in CAD, laser cutting or other design tools.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                1,2,3,4 -> {
                    val b=when(s.stage) { 1,2->s.lens;else->s.working }
                    val points=when(s.stage) { 2->s.quad;3->if(s.rectScale) emptyList() else s.ruler;4->if(s.mode==TraceMode.MANUAL) s.manual else emptyList();else->emptyList() }
                    val contours=remember(s.mode,s.autoLoops,s.simplification,s.manual) { s.contours }
                    val rings=if(s.stage==4 && s.mode!=TraceMode.MANUAL) contours else emptyList()
                    if(b!=null) PhotoCanvas(bitmap=b,key=s.stage,points=points,rings=rings,closedPoints=s.stage==2||s.stage==4,
                        grid=s.stage==1,seed=if(s.stage==4 && s.mode!=TraceMode.MANUAL) s.seed else null,
                        enabled=!disabled,onTap={p ->
                            when(s.stage) {
                                2 -> if(s.quad.size<4) s.quad=s.quad+p
                                3 -> if(!s.rectScale && s.ruler.size<2) s.ruler=s.ruler+p
                                4 -> s.trace(p)
                            }
                        },onPoint={i,p ->
                            fun replace(l:List<Pt>)=l.mapIndexed { j,v->if(i==j) p else v }
                            when(s.stage) { 2->s.quad=replace(s.quad);3->s.ruler=replace(s.ruler);4->s.manual=replace(s.manual) }
                        },modifier=Modifier.weight(1f).fillMaxWidth())
                    Column(Modifier.fillMaxWidth().weight(.95f).verticalScroll(rememberScrollState()),
                        verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        when(s.stage) {
                            1 -> {
                                Text("The camera's normal processing is retained. If a ruler edge looks curved, adjust residual lens distortion and compare with the grid.",style=MaterialTheme.typography.bodySmall)
                                SliderLabel("Radial correction",fmt(s.distortion.toDouble()),s.distortion,-0.25f..0.25f,!disabled,{s.distortion=it})
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick={s.distortion=0f;s.previewLens()},enabled=!disabled,modifier=Modifier.weight(1f)) { Text("Reset") }
                                    Button(onClick={s.previewLens()},enabled=!disabled && s.distortion!=s.appliedDistortion,modifier=Modifier.weight(1f)) { Text("Apply") }
                                }
                            }
                            2 -> {
                                Text(if(s.scan) "Required: mark the same physical corners of the stationary rectangle in each view. Tap top-left, top-right, bottom-right, bottom-left."
                                else "Optional: correct camera tilt using a known rectangle on the same plane as the object. Tap its corners clockwise from top-left.",style=MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    NumberField("Width (mm)",s.rectWidth,{s.rectWidth=it},!disabled && s.views.isEmpty(),Modifier.weight(1f))
                                    NumberField("Height (mm)",s.rectHeight,{s.rectHeight=it},!disabled && s.views.isEmpty(),Modifier.weight(1f))
                                }
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Text("${s.quad.size} / 4 corners",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                                    TextButton(onClick={s.quad=s.quad.dropLast(1)},enabled=!disabled && s.quad.isNotEmpty()) { Text("Undo") }
                                    TextButton(onClick={s.quad=emptyList()},enabled=!disabled && s.quad.isNotEmpty()) { Text("Clear") }
                                }
                                if(!s.scan) OutlinedButton(onClick={s.applyRect(true)},enabled=!disabled,modifier=Modifier.fillMaxWidth()) { Text("Skip — photo is overhead") }
                            }
                            3 -> {
                                if(s.rect!=null && !s.scan) Row(verticalAlignment=Alignment.CenterVertically) {
                                    Checkbox(checked=s.rectScale,onCheckedChange={s.rectScale=it},enabled=!disabled)
                                    Text("Use measured rectangle as scale")
                                }
                                if(s.rectScale) {
                                    Text(if(s.scan) "The rectangle sets a common scale and origin for every registered view."
                                        else "The measured rectangle sets the scale. Turn this off to calibrate from ruler marks.",style=MaterialTheme.typography.bodySmall)
                                } else {
                                    Text("Tap two widely separated ruler tick marks. Enter the actual distance between them (not the ending number). Drag either mark to refine.",style=MaterialTheme.typography.bodySmall)
                                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                                        NumberField("Known length",s.distance,{s.distance=it},!disabled,Modifier.weight(1f))
                                        for(u in listOf("mm","cm","in")) FilterChip(selected=s.unit==u,onClick={s.unit=u},label={Text(u)},enabled=!disabled)
                                    }
                                    TextButton(onClick={s.ruler=emptyList()},enabled=!disabled && s.ruler.isNotEmpty()) { Text("Clear ruler marks") }
                                }
                                if(!s.scan) SliderLabel("Fine scale adjustment","${fmt(s.fine.toDouble())}%",s.fine,-10f..10f,!disabled,{s.fine=it})
                                Text(s.mmPerPixel?.let { "${fmt(it)} mm / pixel" } ?: "Scale not set",style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary)
                            }
                            4 -> {
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                    ModeButton("White",s.mode==TraceMode.WHITE,!disabled,{s.chooseMode(TraceMode.WHITE)},Modifier.weight(1f))
                                    ModeButton("AI mask",s.mode==TraceMode.AI,!disabled,{s.chooseMode(TraceMode.AI)},Modifier.weight(1f))
                                    ModeButton("Manual",s.mode==TraceMode.MANUAL,!disabled,{s.chooseMode(TraceMode.MANUAL)},Modifier.weight(1f))
                                }
                                when(s.mode) {
                                    TraceMode.WHITE -> {
                                        Text("Tap inside the object, not the ruler. Adjust the sensitivity if shadows or light areas are included.",style=MaterialTheme.typography.bodySmall)
                                        SliderLabel("Foreground sensitivity",s.threshold.toInt().toString(),s.threshold,50f..254f,!disabled,{s.threshold=it},{s.retrace()})
                                    }
                                    TraceMode.AI -> {
                                        Text("Tap inside the object. Optional on-device subject segmentation may need a first-time Google Play services model download. If it misses details, use White or Manual.",style=MaterialTheme.typography.bodySmall)
                                        SliderLabel("AI confidence","${(s.confidence*100).toInt()}%",s.confidence,0.10f..0.90f,!disabled,{s.confidence=it},{s.retrace()})
                                    }
                                    TraceMode.MANUAL -> {
                                        Text("Tap around the object's edge in order; the last point will connect to the first. Drag points to refine.",style=MaterialTheme.typography.bodySmall)
                                        Row(verticalAlignment=Alignment.CenterVertically) {
                                            Text("${s.manual.size} points",Modifier.weight(1f))
                                            TextButton(onClick={s.manual=s.manual.dropLast(1)},enabled=!disabled && s.manual.isNotEmpty()) { Text("Undo") }
                                            TextButton(onClick={s.manual=emptyList()},enabled=!disabled && s.manual.isNotEmpty()) { Text("Clear") }
                                        }
                                    }
                                }
                                if(s.mode!=TraceMode.MANUAL) {
                                    SliderLabel("Edge simplification","${fmt(s.simplification.toDouble())} px",s.simplification,0f..8f,!disabled,{s.simplification=it})
                                    if(s.seed!=null) TextButton(onClick={s.retrace()},enabled=!disabled) { Text("Recalculate outline") }
                                }
                                if(contours.isNotEmpty()) {
                                    val scale=s.mmPerPixel ?: 1.0
                                    val bnd=bounds(contours.flatten())
                                    Text("${fmt(bnd.width*scale)} × ${fmt(bnd.height*scale)} mm",style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                    Button(onClick={
                        when(s.stage) { 1->s.nextLens();2->s.applyRect(false);3->s.nextScale();4->s.review() }
                    },enabled=!disabled && when(s.stage) { 1->s.distortion==s.appliedDistortion;2->s.quad.size==4;3->s.mmPerPixel!=null;4->contours.isNotEmpty();else->false },
                        modifier=Modifier.fillMaxWidth().height(50.dp)) {
                        Text(when(s.stage) { 1->"Continue to perspective";2->"Correct perspective";3->"Continue to outline";else->"Preview model" })
                    }
                    Spacer(Modifier.height(2.dp))
                }
                5 -> s.model?.let { m ->
                    ModelCanvas(m,Modifier.weight(1f).fillMaxWidth())
                    ModelDetails(m)
                    Text("Verify the measured dimensions against the real object before fabrication.",style=MaterialTheme.typography.bodySmall)
                    if(s.scan) Button(onClick={s.addView()},enabled=!disabled,modifier=Modifier.fillMaxWidth()) { Text("Accept view ${s.views.size+1}") }
                    else ExportButtons(!disabled){dxf->export(m,dxf)}
                    Spacer(Modifier.height(4.dp))
                }
                6 -> Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("Scan results",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                    LinearProgressIndicator(progress={ (s.views.size/3f).coerceAtMost(1f) },modifier=Modifier.fillMaxWidth())
                    Text("${s.views.size} accepted • 3 recommended, 9 maximum",style=MaterialTheme.typography.bodyMedium)
                    val result=s.fused
                    val preview=result?.model ?: s.views.lastOrNull()
                    if(preview!=null) ModelCanvas(preview,Modifier.weight(1f).fillMaxWidth(),if(result!=null) s.views else emptyList())
                    Column(Modifier.fillMaxWidth().weight(.9f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        if(result!=null) {
                            ModelDetails(result.model)
                            Text("View agreement: ${(result.agreement*100).toInt()}% • sampling grid ${fmt(result.gridMm)} mm",style=MaterialTheme.typography.bodySmall)
                            Text("Majority outline (coloured); individual registered views are shown as thin lines. Agreement is not a measurement-accuracy guarantee.",style=MaterialTheme.typography.bodySmall)
                            ExportButtons(!disabled){dxf->export(result.model,dxf)}
                        } else {
                            Text(if(s.views.size<3) "Capture at least 3 registered views to combine outlines. You can preview each view before accepting."
                            else "Check all references and try combining again, or remove the last view.",style=MaterialTheme.typography.bodySmall)
                            if(s.views.size>=3) OutlinedButton(onClick={s.fuse()},enabled=!disabled,modifier=Modifier.fillMaxWidth()) { Text("Combine views") }
                        }
                        if(s.views.size<9) Button(onClick={s.nextPhoto()},enabled=!disabled,modifier=Modifier.fillMaxWidth()) { Text("Capture next view") }
                        OutlinedButton(onClick={s.removeLast()},enabled=!disabled && s.views.isNotEmpty(),modifier=Modifier.fillMaxWidth()) { Text("Remove last view") }
                    }
                }
            }
        }
    }
}

@Composable private fun ModeButton(text:String,active:Boolean,enabled:Boolean,click:()->Unit,modifier:Modifier=Modifier) {
    if(active) Button(onClick=click,enabled=enabled,modifier=modifier,contentPadding=PaddingValues(horizontal=5.dp,vertical=8.dp)) { Text(text) }
    else OutlinedButton(onClick=click,enabled=enabled,modifier=modifier,contentPadding=PaddingValues(horizontal=5.dp,vertical=8.dp)) { Text(text) }
}
@Composable private fun NumberField(label:String,value:String,change:(String)->Unit,enabled:Boolean,modifier:Modifier=Modifier) {
    OutlinedTextField(value=value,onValueChange=change,enabled=enabled,label={Text(label)},singleLine=true,
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=modifier)
}
@Composable private fun SliderLabel(label:String,value:String,position:Float,range:ClosedFloatingPointRange<Float>,enabled:Boolean,
    change:(Float)->Unit,finished:(()->Unit)?=null) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Text(label,style=MaterialTheme.typography.labelLarge);Text(value,style=MaterialTheme.typography.labelLarge)
    }
    Slider(value=position,onValueChange=change,valueRange=range,enabled=enabled,onValueChangeFinished=finished)
}
@Composable private fun ModelDetails(m:Model) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text("Actual size",style=MaterialTheme.typography.labelMedium)
            Text("${fmt(m.width)} × ${fmt(m.height)} mm",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
            Text("${m.loops.size} closed contour(s) • ${m.loops.sumOf { it.size }} vertices",style=MaterialTheme.typography.bodySmall)
        }
    }
}
@Composable private fun ExportButtons(enabled:Boolean,export:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick={export(false)},enabled=enabled,modifier=Modifier.weight(1f)) { Text("Save SVG") }
        OutlinedButton(onClick={export(true)},enabled=enabled,modifier=Modifier.weight(1f)) { Text("Save DXF") }
    }
}
