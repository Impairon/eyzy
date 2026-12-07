package com.abo.avatarblackout
import org.json.JSONObject
object Fixtures{
 data class Loaded(val density:Float,val width:Int,val height:Int,val root:NodeInfo)
 fun load(name:String):Loaded{
  val stream=Fixtures::class.java.classLoader!!.getResourceAsStream("fixtures/$name")?:error("Missing fixture: $name")
  val doc=stream.bufferedReader().use{it.readText()}.let(::JSONObject);val d=doc.getJSONObject("device")
  return Loaded(d.getDouble("density").toFloat(),d.getInt("widthPx"),d.getInt("heightPx"),parse(doc.getJSONObject("root")))
 }
 private fun parse(o:JSONObject):NodeInfo{
  val b=o.getJSONObject("bounds");val a=o.getJSONArray("children")
  return NodeInfo(o.getString("pkg"),o.getString("className"),if(o.isNull("viewId"))null else o.getString("viewId"),
   NodeBounds(b.getInt("left"),b.getInt("top"),b.getInt("right"),b.getInt("bottom")),o.getBoolean("visible"),
   (0 until a.length()).map{parse(a.getJSONObject(it))},o.optBoolean("clickable"),o.optBoolean("scrollable"),
   o.optBoolean("enabled"),o.optBoolean("focusable"),o.optInt("repeat",1))
 }
}