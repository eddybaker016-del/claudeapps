package com.example.dashcam
import android.media.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.*
class JoinTest {
  private fun info(f: File): Pair<Map<String,Int>, Long> { val ex=MediaExtractor(); ex.setDataSource(f.path); val n=mutableMapOf<String,Int>(); var d=0L
    for(i in 0 until ex.trackCount){ d=maxOf(d,ex.getTrackFormat(i).getLong(MediaFormat.KEY_DURATION)); ex.selectTrack(i)}
    while(ex.sampleTrackIndex>=0){ val k=ex.getTrackFormat(ex.sampleTrackIndex).getString("mime")!!; n[k]=(n[k]?:0)+1; ex.advance()}; ex.release(); return n to d }
  @Test fun join() { val ctx=InstrumentationRegistry.getInstrumentation().targetContext
    val dir=Clips.dir(ctx)
    for (cam in listOf("back","front")) { val files=dir.listFiles()!!.filter{it.name.endsWith("_$cam.mp4")}.sortedBy{it.name}
      val plan=FullVideo.plan(files + File(dir,"broken.bin").apply{writeText("x")}); assertEquals(1, plan.size); assertEquals(3, plan[0].size)
      val out=FullVideo.forSharing(ctx, files, {}, {false}).single(); val (n,d)=info(out); val src=files.map{info(it)}
      println("JOIN $cam $n $d from $src")
      n.forEach{(k,v)-> assertEquals(src.sumOf{it.first[k]!!}, v)}
      assertTrue(kotlin.math.abs(d-src.sumOf{it.second})<200_000)
      out.copyTo(File(ctx.getExternalFilesDir(null),"$cam.mp4"),true)
      assertEquals(1, Clips.exportJoined(ctx, files, {}, {false}))
    } } }
