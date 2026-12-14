package com.jintse.smarthomework

import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

class MainActivity : Activity() {
  private lateinit var page: InkView
  private val imageFile by lazy { File(filesDir, "page.jpg") }
  private val inkFile by lazy { File(filesDir, "ink.json") }
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val toolbar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    fun button(label: String, action: () -> Unit) {
      toolbar.addView(Button(this).apply { text = label; setOnClickListener { action() } }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    page = InkView()
    button("Import") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }, 1) }
    button("Ink on/off") { page.showInk = !page.showInk; page.invalidate() }
    button("Pen/Eraser") { page.eraser = !page.eraser; Toast.makeText(this, if(page.eraser) "Eraser" else "Pen", Toast.LENGTH_SHORT).show() }
    button("Undo") { page.undo() }
    button("Redo") { page.redo() }
    root.addView(toolbar)
    root.addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
    setContentView(root)
    page.load()
  }
  @Deprecated("Activity result API kept for minimal dependency-free starter")
  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)
    if(requestCode == 1 && resultCode == RESULT_OK) {
      val uri: Uri = data?.data ?: return
      try {
        // Decode to a bounded bitmap before storing, to avoid large photo OOMs on 4GB devices.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while(bounds.outWidth / sample > 2200 || bounds.outHeight / sample > 2200) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
          ?: throw IllegalArgumentException("Unable to decode image")
        FileOutputStream(imageFile).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bmp.recycle()
        page.clearAll()
        page.load()
      } catch(e: Exception) { Toast.makeText(this, "Import failed: ${e.message}", Toast.LENGTH_LONG).show() }
    }
  }
  override fun onPause() { super.onPause(); page.save() }

  private data class Stroke(val points: MutableList<PointF> = mutableListOf(), val widths: MutableList<Float> = mutableListOf())
  private inner class InkView : View(this@MainActivity) {
    var showInk = true
    var eraser = false
    private val history = StrokeHistory<Stroke>()
    private var active: Stroke? = null
    private var erasingGesture = false
    private var bitmap: Bitmap? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLUE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val imageRect = RectF()
    private var scale = 1f
    override fun onDraw(canvas: Canvas) {
      super.onDraw(canvas)
      canvas.drawColor(Color.rgb(246,246,246))
      val bmp = bitmap
      if(bmp != null) {
        scale = min(width.toFloat()/bmp.width, height.toFloat()/bmp.height)
        val w=bmp.width*scale; val h=bmp.height*scale
        imageRect.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
        canvas.drawBitmap(bmp, null, imageRect, Paint(Paint.FILTER_BITMAP_FLAG))
      } else { imageRect.set(0f,0f,width.toFloat(),height.toFloat()); scale=1f }
      if(!showInk) return
      canvas.save(); canvas.clipRect(imageRect)
      history.strokes.forEach { drawStroke(canvas,it) }
      active?.let { drawStroke(canvas,it) }
      canvas.restore()
    }
    private fun drawStroke(canvas: Canvas, s: Stroke) {
      if(s.points.isEmpty()) return
      for(i in 1 until s.points.size) {
        paint.strokeWidth = (s.widths.getOrElse(i){3f} * scale).coerceAtLeast(1f)
        val a=s.points[i-1]; val b=s.points[i]
        canvas.drawLine(imageRect.left+a.x*scale,imageRect.top+a.y*scale,imageRect.left+b.x*scale,imageRect.top+b.y*scale,paint)
      }
      if(s.points.size==1) { val p=s.points[0]; canvas.drawCircle(imageRect.left+p.x*scale,imageRect.top+p.y*scale,2f*scale,paint) }
    }
    private fun mapped(event: MotionEvent) = PointF((event.x-imageRect.left)/scale,(event.y-imageRect.top)/scale)
    override fun onTouchEvent(event: MotionEvent): Boolean {
      // Accept stylus only, so palms/fingers do not draw. Samsung S Pen reports TOOL_TYPE_STYLUS.
      if(event.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) return false
      when(event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          if(!imageRect.contains(event.x,event.y)) return false
          erasingGesture = eraser
          if(erasingGesture) { history.beginErase(); erase(mapped(event)); return true }
          active=Stroke(); addPoint(event); invalidate(); return true
        }
        MotionEvent.ACTION_MOVE -> { if(erasingGesture) erase(mapped(event)) else addPoint(event); invalidate(); return true }
        MotionEvent.ACTION_UP -> { if(erasingGesture) { history.endErase(); erasingGesture=false } else { addPoint(event); active?.let { history.draw(it) }; active=null; save() }; invalidate(); return true }
        MotionEvent.ACTION_CANCEL -> { if(erasingGesture) { history.endErase(); erasingGesture=false }; active=null; invalidate(); return true }
      }
      return true
    }
    private fun addPoint(event: MotionEvent) {
      active?.apply { points.add(mapped(event)); widths.add(2f + 3f*event.pressure.coerceIn(0f,1f)) }
    }
    private fun erase(p: PointF) {
      // V0.1 eraser removes entire intersecting strokes, not individual stroke segments.
      val hit = history.strokes.indexOfLast { s -> s.points.any { q -> (q.x-p.x)*(q.x-p.x)+(q.y-p.y)*(q.y-p.y)<400f } }
      if(hit>=0) { history.eraseAt(hit); save(); invalidate() }
    }
    fun undo() { if(history.undo()) { save(); invalidate() } }
    fun redo() { if(history.redo()) { save(); invalidate() } }
    fun clearAll() { history.replace(emptyList()); active=null; save() }
    fun save() {
      val arr=JSONArray()
      history.strokes.forEach { s -> val points=JSONArray(); s.points.forEachIndexed { i,p -> points.put(JSONArray().put(p.x.toDouble()).put(p.y.toDouble()).put(s.widths[i].toDouble())) }; arr.put(points) }
      inkFile.writeText(arr.toString())
    }
    fun load() {
      bitmap?.recycle(); bitmap = if(imageFile.exists()) BitmapFactory.decodeFile(imageFile.path) else null
      val strokes = mutableListOf<Stroke>()
      try {
        if(inkFile.exists()) { val arr=JSONArray(inkFile.readText()); for(i in 0 until arr.length()) { val pts=arr.getJSONArray(i); val s=Stroke(); for(j in 0 until pts.length()) { val a=pts.getJSONArray(j); s.points.add(PointF(a.getDouble(0).toFloat(),a.getDouble(1).toFloat())); s.widths.add(a.getDouble(2).toFloat()) }; strokes.add(s) } }
      } catch(e: Exception) { Toast.makeText(this@MainActivity,"Ink load failed",Toast.LENGTH_SHORT).show() }
      history.replace(strokes)
      invalidate()
    }
  }
}
