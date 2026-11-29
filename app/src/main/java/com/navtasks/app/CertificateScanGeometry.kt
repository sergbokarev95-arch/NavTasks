package com.navtasks.app

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

internal data class ScanPoint(val x: Float, val y: Float)
internal data class ScanQuad(val corners: List<ScanPoint>) {
    fun area(): Float = abs(corners.indices.sumOf { i ->
        val a = corners[i]; val b = corners[(i + 1) % corners.size]
        (a.x * b.y - b.x * a.y).toDouble()
    }.toFloat()) / 2f
    fun valid(): Boolean {
        if (corners.size != 4 || corners.any { !it.x.isFinite() || !it.y.isFinite() || it.x !in 0f..1f || it.y !in 0f..1f } || area() < .025f) return false
        return corners.indices.all { i ->
            val a = corners[i]; val b = corners[(i + 1) % 4]; val c = corners[(i + 2) % 4]
            (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > .002f
        }
    }
    fun moved(index: Int, p: ScanPoint): ScanQuad =
        ScanQuad(corners.mapIndexed { i, old -> if (i == index) ScanPoint(p.x.coerceIn(0f,1f), p.y.coerceIn(0f,1f)) else old })
            .takeIf { it.valid() } ?: this
}
internal fun fullScanQuad(inset: Float = 0f) = ScanQuad(listOf(
    ScanPoint(inset, inset), ScanPoint(1f-inset, inset), ScanPoint(1f-inset, 1f-inset), ScanPoint(inset, 1f-inset)))
internal fun sameScanQuad(a: ScanQuad?, b: ScanQuad?, tolerance: Float = .025f): Boolean =
    a != null && b != null && a.corners.zip(b.corners).all { (x,y) -> hypot(x.x-y.x, x.y-y.y) <= tolerance }
internal data class ScanGray(val width: Int, val height: Int, val data: IntArray) {
    val aspect: Float get() = width.toFloat() / height
}
/** A small upright luma frame, irrespective of sensor rotation. */
internal fun certScanGray(width: Int, height: Int, rotation: Int, sample: (Int, Int) -> Int): ScanGray {
    val turn = ((rotation % 360) + 360) % 360
    val rw = if (turn == 90 || turn == 270) height else width
    val rh = if (turn == 90 || turn == 270) width else height
    val factor = (180f / maxOf(rw, rh)).coerceAtMost(1f)
    val w = (rw*factor).roundToInt().coerceAtLeast(1)
    val h = (rh*factor).roundToInt().coerceAtLeast(1)
    val data = IntArray(w*h)
    for (y in 0 until h) for (x in 0 until w) {
        val u = ((x + .5f) * rw / w).toInt().coerceIn(0, rw-1)
        val v = ((y + .5f) * rh / h).toInt().coerceIn(0, rh-1)
        data[y*w+x] = when (turn) {
            90 -> sample(v, height-1-u)
            180 -> sample(width-1-u, height-1-v)
            270 -> sample(width-1-v, u)
            else -> sample(u,v)
        }.coerceIn(0,255)
    }
    return ScanGray(w,h,data)
}
/** Conservative offline paper/card detector. A bright connected region must be
 * entirely inside the frame, sufficiently contrasted, large, and convex.
 * Reject uncertain boundaries instead of auto-cropping them silently. */
internal fun detectScanQuad(gray: ScanGray): ScanQuad? {
    val w = gray.width; val h = gray.height; val data = gray.data
    if (w < 30 || h < 30 || data.size != w*h) return null
    val hist = IntArray(256)
    data.forEach { hist[it.coerceIn(0,255)]++ }
    val total = data.size
    val sum = hist.indices.sumOf { it.toLong()*hist[it] }
    var n0=0; var sum0=0L; var score=0.0; var threshold=0
    for (i in 0..254) {
        n0 += hist[i]; sum0 += i.toLong()*hist[i]
        val n1=total-n0
        if(n0==0 || n1==0) continue
        val delta=sum0.toDouble()/n0-(sum-sum0).toDouble()/n1
        val value=n0.toDouble()*n1*delta*delta
        if(value>score) { score=value; threshold=i }
    }
    val lowCount=hist.take(threshold+1).sum()
    val highCount=total-lowCount
    if(lowCount<total/12 || highCount<total/8) return null
    val lowSum=(0..threshold).sumOf { it.toLong()*hist[it] }
    if((sum-lowSum).toDouble()/highCount-lowSum.toDouble()/lowCount < 30) return null
    val cutoff=threshold.coerceAtLeast(55)
    val seen=BooleanArray(total)
    val queue=IntArray(total)
    var bestSize=0; var best: ScanQuad?=null
    for(start in data.indices) {
        if(seen[start] || data[start]<=cutoff) continue
        var head=0; var tail=1
        queue[0]=start; seen[start]=true
        var tl=start; var tr=start; var br=start; var bl=start
        var touches=false
        fun push(i:Int) { if(!seen[i] && data[i]>cutoff) { seen[i]=true; queue[tail++]=i } }
        while(head<tail) {
            val i=queue[head++]; val x=i%w; val y=i/w
            if(x<=1 || y<=1 || x>=w-2 || y>=h-2) touches=true
            if(x+y < tl%w+tl/w) tl=i
            if(x-y > tr%w-tr/w) tr=i
            if(x+y > br%w+br/w) br=i
            if(x-y < bl%w-bl/w) bl=i
            if(x>0) push(i-1); if(x<w-1) push(i+1)
            if(y>0) push(i-w); if(y<h-1) push(i+w)
        }
        if(touches || tail < total*.15 || tail <= bestSize || tail > total*.86) continue
        val quad=ScanQuad(listOf(tl,tr,br,bl).map { ScanPoint((it%w+.5f)/w,(it/w+.5f)/h) })
        if(!quad.valid() || quad.area()<.16f || quad.area()>.9f || tail.toFloat()/total/quad.area() !in .60f..1.15f) continue
        val spanX=quad.corners.maxOf{it.x}-quad.corners.minOf{it.x}
        val spanY=quad.corners.maxOf{it.y}-quad.corners.minOf{it.y}
        if(spanX<.32f || spanY<.32f) continue
        best=quad; bestSize=tail
    }
    return best
}
/** Require a stationary document for at least 650ms before requesting AF. */
internal class ScanStability {
    private var anchor: ScanQuad? = null
    private var since = 0L
    private var frames = 0
    fun update(quad: ScanQuad?, now: Long): Boolean {
        if (quad == null || !sameScanQuad(anchor, quad)) {
            anchor = quad; since = now; frames = if (quad == null) 0 else 1
            return false
        }
        frames++
        return frames >= 4 && now-since >= 650L
    }
    fun reset() { anchor=null; since=0; frames=0 }
}
