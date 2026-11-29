package com.navtasks.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.math.roundToInt

private data class ScanFrame(val quad: ScanQuad?, val aspect: Float, val timestamp: Long = 0L)
private data class ScanShot(val bitmap: Bitmap, val detected: ScanQuad?)
private fun scanFrame(image: ImageProxy): ScanFrame {
    val plane = image.planes[0]; val buffer = plane.buffer
    val gray = certScanGray(image.width, image.height, image.imageInfo.rotationDegrees) { x,y ->
        buffer.get(y*plane.rowStride+x*plane.pixelStride).toInt() and 255
    }
    return ScanFrame(detectScanQuad(gray), gray.aspect, SystemClock.elapsedRealtime())
}
private fun scanDecode(jpeg: ByteArray, rotation: Int): ScanShot {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg,0,jpeg.size,bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0)
    var sample = 1
    while(maxOf(bounds.outWidth,bounds.outHeight)/sample > 3600) sample *= 2
    val raw = BitmapFactory.decodeByteArray(jpeg,0,jpeg.size,BitmapFactory.Options().apply { inSampleSize=sample }) ?: error("Invalid camera image")
    val upright = if (rotation == 0) raw else Bitmap.createBitmap(raw,0,0,raw.width,raw.height,Matrix().apply { postRotate(rotation.toFloat()) },true)
    if (upright !== raw) raw.recycle()
    val tiny = certScanGray(upright.width,upright.height,0) { x,y ->
        val pixel=upright.getPixel(x,y)
        ((pixel shr 16 and 255)*77+(pixel shr 8 and 255)*150+(pixel and 255)*29) shr 8
    }
    return ScanShot(upright,detectScanQuad(tiny))
}
/** Rectify four selected corners using a true projective transform, keeping color. */
internal fun rectifyCertificateScan(bitmap: Bitmap, quad: ScanQuad): Bitmap {
    require(quad.valid())
    val src=quad.corners.flatMap { listOf(it.x*bitmap.width,it.y*bitmap.height) }.toFloatArray()
    fun side(a:Int,b:Int)=hypot(src[2*a]-src[2*b],src[2*a+1]-src[2*b+1])
    val w=maxOf(side(0,1),side(2,3)).coerceAtLeast(1f)
    val h=maxOf(side(0,3),side(1,2)).coerceAtLeast(1f)
    val factor=(3000f/maxOf(w,h)).coerceAtMost(1f)
    val dw=(w*factor).roundToInt().coerceAtLeast(1)
    val dh=(h*factor).roundToInt().coerceAtLeast(1)
    val dst=floatArrayOf(0f,0f,dw.toFloat(),0f,dw.toFloat(),dh.toFloat(),0f,dh.toFloat())
    val transform=Matrix()
    check(transform.setPolyToPoly(src,0,dst,0,4))
    return Bitmap.createBitmap(dw,dh,Bitmap.Config.ARGB_8888).also {
        val canvas=android.graphics.Canvas(it)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(bitmap,transform,Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }
}
private fun scanFit(width: Float,height: Float,aspect: Float): Pair<Offset,Offset> {
    val w=minOf(width,height*aspect); val h=w/aspect
    return Offset((width-w)/2,(height-h)/2) to Offset(w,h)
}
@Composable
private fun ScanOutline(quad: ScanQuad, aspect: Float, modifier: Modifier, detected: Boolean,
    onChange: ((ScanQuad) -> Unit)? = null) {
    val latest by rememberUpdatedState(quad)
    val handler by rememberUpdatedState(onChange)
    val interaction=if(onChange==null) Modifier else Modifier.pointerInput(aspect) {
        var selected = -1
        detectDragGestures(onDragStart = { position ->
            val (origin,extent)=scanFit(size.width.toFloat(),size.height.toFloat(),aspect)
            selected=latest.corners.indices.minByOrNull { i ->
                val p=latest.corners[i]; (position-(origin+Offset(p.x*extent.x,p.y*extent.y))).getDistance()
            } ?: -1
        },onDragEnd={ selected=-1 },onDragCancel={ selected=-1 }) { change,_ ->
            if(selected>=0) {
                change.consume()
                val (origin,extent)=scanFit(size.width.toFloat(),size.height.toFloat(),aspect)
                if(extent.x>0 && extent.y>0) handler?.invoke(latest.moved(selected,ScanPoint(
                    (change.position.x-origin.x)/extent.x,(change.position.y-origin.y)/extent.y)))
            }
        }
    }
    Canvas(modifier.then(interaction)) {
        val (origin,extent)=scanFit(size.width,size.height,aspect)
        val pts=quad.corners.map { origin+Offset(it.x*extent.x,it.y*extent.y) }
        val ink=if(detected) Color(0xFFFF5533) else Color.White.copy(alpha=.8f)
        pts.indices.forEach { i -> drawLine(ink,pts[i],pts[(i+1)%4],strokeWidth=3.dp.toPx()) }
        if(onChange!=null) pts.forEach { pt ->
            drawCircle(Color.White,9.dp.toPx(),pt); drawCircle(ink,6.dp.toPx(),pt)
        }
    }
}
@Composable
internal fun CertificateScanner(p: NavPalette,lang: UiLanguage,onClose: ()->Unit,onScanned:(Bitmap)->Unit) {
    val context=LocalContext.current
    val owner=certActivity(context) as? ComponentActivity
    val scope=rememberCoroutineScope()
    val main=remember(context){ContextCompat.getMainExecutor(context)}
    val prefs=remember(context){context.getSharedPreferences("navtasks-certificate-scanner",Context.MODE_PRIVATE)}
    var auto by remember { mutableStateOf(prefs.getBoolean("auto",true)) }
    var permission by remember { mutableStateOf(ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) }
    val permissionLauncher=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){permission=it}
    LaunchedEffect(Unit) { if(!permission) permissionLauncher.launch(Manifest.permission.CAMERA) }
    var shot by remember { mutableStateOf<ScanShot?>(null) }
    var quad by remember { mutableStateOf(fullScanQuad()) }
    var frame by remember { mutableStateOf(ScanFrame(null, .75f)) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var taking by remember { mutableStateOf(false) }
    var focusing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var focusSerial by remember { mutableIntStateOf(0) }
    val stability=remember{ScanStability()}
    val view=remember(context){PreviewView(context).apply{
        implementationMode=PreviewView.ImplementationMode.COMPATIBLE
        scaleType=PreviewView.ScaleType.FIT_CENTER
    }}
    fun take() {
        val useCase=capture ?: return
        if(taking || shot!=null) return
        taking=true; focusing=false; focusSerial++; error=false
        try {
            useCase.takePicture(main,object:ImageCapture.OnImageCapturedCallback(){
                override fun onCaptureSuccess(image:ImageProxy){
                    val rotation=image.imageInfo.rotationDegrees
                    val jpeg=try { val b=image.planes[0].buffer; ByteArray(b.remaining()).also{b.get(it)} }
                        catch(_:Exception){null} finally { image.close() }
                    scope.launch {
                        val result=withContext(Dispatchers.Default){runCatching{scanDecode(jpeg ?: throw IllegalStateException("Empty capture"),rotation)}}
                        taking=false
                        result.onSuccess{ s -> quad=s.detected ?: fullScanQuad(); shot=s }.onFailure{error=true;stability.reset()}
                    }
                }
                override fun onError(exception:ImageCaptureException){taking=false;error=true;stability.reset()}
            })
        } catch(_:Exception){ taking=false;error=true;stability.reset() }
    }
    val ready=permission && owner!=null && shot==null
    if(ready) DisposableEffect(view,owner) {
        val active=AtomicBoolean(true)
        val worker=Executors.newSingleThreadExecutor()
        val future=ProcessCameraProvider.getInstance(context)
        var provider:ProcessCameraProvider?=null
        var boundPreview:Preview?=null
        var boundAnalysis:ImageAnalysis?=null
        var boundCapture:ImageCapture?=null
        var last=0L
        future.addListener({
            if(active.get()) try{
                val pvd=future.get(); provider=pvd
                val rotation=view.display?.rotation ?: android.view.Surface.ROTATION_0
                val pv=Preview.Builder().setTargetAspectRatio(AspectRatio.RATIO_4_3).setTargetRotation(rotation).build()
                val an=ImageAnalysis.Builder().setTargetAspectRatio(AspectRatio.RATIO_4_3).setTargetRotation(rotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                val cp=ImageCapture.Builder().setTargetAspectRatio(AspectRatio.RATIO_4_3).setTargetRotation(rotation)
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
                boundPreview=pv;boundAnalysis=an;boundCapture=cp
                pv.setSurfaceProvider(view.surfaceProvider)
                an.setAnalyzer(worker){ image ->
                    try{
                        val now=SystemClock.elapsedRealtime()
                        if(now-last>=130){
                            last=now
                            val found=scanFrame(image)
                            main.execute{if(active.get())frame=found}
                        }
                    } catch(_:Exception){} finally{image.close()}
                }
                camera=pvd.bindToLifecycle(owner!!,CameraSelector.DEFAULT_BACK_CAMERA,pv,an,cp)
                capture=cp; error=false
            }catch(_:Exception){error=true}
        },main)
        onDispose {
            active.set(false); focusSerial++; focusing=false; camera=null;capture=null
            boundAnalysis?.clearAnalyzer()
            val cases=listOfNotNull(boundPreview,boundAnalysis,boundCapture).toTypedArray()
            if(cases.isNotEmpty()) runCatching{provider?.unbind(*cases)}
            worker.shutdown(); stability.reset()
        }
    }
    LaunchedEffect(frame,auto,camera,taking,shot){
        val candidate=frame.quad
        if(!auto || shot!=null || taking || camera==null){stability.reset();return@LaunchedEffect}
        if(focusing || !stability.update(candidate,SystemClock.elapsedRealtime()) || candidate==null) return@LaunchedEffect
        val current=camera ?: return@LaunchedEffect
        if(view.width<=0 || view.height<=0) return@LaunchedEffect
        val center=ScanPoint(candidate.corners.map{it.x}.average().toFloat(),candidate.corners.map{it.y}.average().toFloat())
        val (origin,extent)=scanFit(view.width.toFloat(),view.height.toFloat(),frame.aspect)
        val point=view.meteringPointFactory.createPoint(origin.x+center.x*extent.x,origin.y+center.y*extent.y)
        val action=FocusMeteringAction.Builder(point,FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(3,TimeUnit.SECONDS).build()
        if(!current.cameraInfo.isFocusMeteringSupported(action)){stability.reset();return@LaunchedEffect}
        focusing=true
        val serial=++focusSerial
        try{
            val future=current.cameraControl.startFocusAndMetering(action)
            future.addListener({
                if(serial==focusSerial){
                    focusing=false
                    val focused=runCatching{future.get().isFocusSuccessful}.getOrDefault(false)
                    if(focused && auto && !taking && shot==null && SystemClock.elapsedRealtime()-frame.timestamp < 450 && sameScanQuad(candidate,frame.quad,.04f)) take()
                    else stability.reset()
                }
            },main)
        }catch(_:Exception){focusing=false;stability.reset()}
    }
    BackHandler { if(!taking)onClose() }
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
            ReferenceLiquidGlassAction(p,"back",localized("Назад","Back",lang)){if(!taking)onClose()}
            Spacer(Modifier.width(10.dp))
            Text(localized("Сканер документов","Document scanner",lang),color=p.text,fontSize=20.sp,modifier=Modifier.weight(1f))
        }
        if(!permission){
            ReferenceManualPanel(p){
                Text(localized("Нужен доступ к камере. Снимки хранятся только в приложении.","Camera access is required. Scans stay in the app.",lang),color=p.text)
                NavSettingsAction(localized("Разрешить камеру","Allow camera",lang),p,accent=true){permissionLauncher.launch(Manifest.permission.CAMERA)}
            }
        }else if(owner==null){
            Text(localized("Камера недоступна","Camera unavailable",lang),color=p.systemRed)
        }else if(shot==null){
            Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)){
                AndroidView(factory={view},modifier=Modifier.fillMaxSize())
                ScanOutline(frame.quad ?: fullScanQuad(.12f),frame.aspect,Modifier.fillMaxSize(),frame.quad!=null)
            }
            Text(when{
                error->localized("Камера или снимок недоступны. Попробуйте вручную.","Camera or capture unavailable. Try manual capture.",lang)
                taking->localized("Съёмка…","Capturing…",lang)
                focusing->localized("Фокусировка…","Focusing…",lang)
                frame.quad!=null->localized("Держите документ неподвижно","Hold the document still",lang)
                else->localized("Поместите документ в рамку на контрастном фоне","Place the document inside the frame on a contrasting background",lang)
            },color=if(error)p.systemRed else p.muted,fontSize=13.sp)
            ReferenceManualPanel(p){
                NavEventSwitchRow(localized("Автоматическая съёмка","Auto capture",lang),auto,p){
                    auto=it;focusSerial++;focusing=false;stability.reset();prefs.edit().putBoolean("auto",it).apply()
                }
                NavSettingsAction(localized("Сфотографировать","Capture",lang),p,enabled=capture!=null && !taking,accent=true){take()}
            }
        }else{
            val s=shot!!
            Text(localized("Проверьте углы документа. При необходимости перетащите их.","Check the document corners. Drag to adjust if needed.",lang),color=p.muted,fontSize=13.sp)
            Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)){
                Image(s.bitmap.asImageBitmap(),contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                ScanOutline(quad,s.bitmap.width.toFloat()/s.bitmap.height,Modifier.fillMaxSize(),true){if(!taking)quad=it}
            }
            if(error)Text(localized("Не удалось выровнять снимок","Could not rectify scan",lang),color=p.systemRed)
            ReferenceManualPanel(p){
                NavSettingsAction(localized("Сбросить обрезку","Keep full image",lang),p,enabled=!taking){quad=fullScanQuad()}
                NavSettingsAction(localized("Переснять","Retake",lang),p,enabled=!taking){shot=null;error=false;frame=ScanFrame(null,.75f);stability.reset()}
                NavSettingsAction(localized("Использовать скан","Use scan",lang),p,enabled=!taking,accent=true){
                    taking=true;error=false
                    val corners=quad
                    scope.launch {
                        val result=withContext(Dispatchers.Default){runCatching{rectifyCertificateScan(s.bitmap,corners)}}
                        taking=false
                        result.onSuccess{onScanned(it)}.onFailure{error=true}
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
