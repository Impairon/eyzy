package com.abo.avatarblackout
import org.json.JSONArray
import org.json.JSONObject
data class NodeBounds(val left:Int,val top:Int,val right:Int,val bottom:Int)
data class NodeInfo(
 val pkg:String,val className:String,val viewId:String?,val bounds:NodeBounds,val visible:Boolean,
 val children:List<NodeInfo> = emptyList(),val clickable:Boolean = false,val scrollable:Boolean = false,
 val enabled:Boolean = false,val focusable:Boolean = false,val repeat:Int = 1
){
 fun toJson():JSONObject=JSONObject().apply{
  put("pkg",pkg);put("className",className);put("viewId",viewId?:JSONObject.NULL)
  put("bounds",JSONObject().apply{put("left",bounds.left);put("top",bounds.top);put("right",bounds.right);put("bottom",bounds.bottom)})
  put("visible",visible);put("clickable",clickable);put("scrollable",scrollable);put("enabled",enabled);put("focusable",focusable)
  if(repeat>1)put("repeat",repeat)
  put("children",JSONArray().apply{children.forEach{put(it.toJson())}})
 }
}