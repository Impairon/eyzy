package com.abo.avatarblackout
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
object TreeCapture{
 private const val MAX_DEPTH=48
 private const val MAX_NODES=3000
 fun capture(root:AccessibilityNodeInfo)=captureNode(root,0,intArrayOf(0))?:NodeInfo("","<redacted-class>",null,NodeBounds(0,0,0,0),false)
 private fun captureNode(n:AccessibilityNodeInfo,depth:Int,count:IntArray):NodeInfo?{
  if(depth>MAX_DEPTH||count[0]>=MAX_NODES)return null
  count[0]++;val r=Rect();runCatching{n.getBoundsInScreen(r)}
  val b=NodeBounds(r.left,r.top,r.right,r.bottom);val visible=runCatching{n.isVisibleToUser}.getOrDefault(false)
  if(runCatching{n.isPassword}.getOrDefault(false))return NodeInfo("","<password-field>",null,b,visible)
  val children=ArrayList<NodeInfo>()
  if(depth<MAX_DEPTH&&count[0]<MAX_NODES){val size=runCatching{n.childCount}.getOrDefault(0);for(i in 0 until size){if(count[0]>=MAX_NODES)break;val c=runCatching{n.getChild(i)}.getOrNull()?:continue;try{captureNode(c,depth+1,count)?.let(children::add)}finally{recycle(c)}}}
  return NodeInfo(runCatching{n.packageName?.toString().orEmpty()}.getOrDefault(""),runCatching{n.className?.toString().orEmpty()}.getOrDefault(""),runCatching{n.viewIdResourceName}.getOrNull(),b,visible,children,runCatching{n.isClickable}.getOrDefault(false),runCatching{n.isScrollable}.getOrDefault(false),runCatching{n.isEnabled}.getOrDefault(false),runCatching{n.isFocusable}.getOrDefault(false))
 }
 @Suppress("DEPRECATION") private fun recycle(n:AccessibilityNodeInfo){if(Build.VERSION.SDK_INT<33)runCatching{n.recycle()}}
}