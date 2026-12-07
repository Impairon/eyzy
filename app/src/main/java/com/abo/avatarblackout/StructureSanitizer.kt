package com.abo.avatarblackout
object StructureSanitizer{
 private val id=Regex("^[A-Za-z0-9_.]+:id/[A-Za-z0-9_]+$")
 private val cls=Regex("^[A-Za-z0-9_.$]{1,120}$")
 private val pkg=Regex("^[A-Za-z0-9_.]{1,120}$")
 fun sanitize(n:NodeInfo)=n.copy(
  pkg=if(pkg.matches(n.pkg))n.pkg else "",
  className=when{n.className=="<password-field>"->n.className;cls.matches(n.className)->n.className;else->"<redacted-class>"},
  viewId=when{n.viewId==null->null;id.matches(n.viewId)->n.viewId;else->"<redacted-id>"},
  children=collapse(n.children.map(::sanitize))
 )
 private fun signature(n:NodeInfo):String {
  val own=listOf(n.pkg,n.className,n.viewId.orEmpty(),n.visible,n.clickable,n.scrollable,n.enabled,n.focusable).joinToString("|")
  val nested=n.children.joinToString(",", "[", "]"){child->signature(child)}
  return own+nested
 }
 fun collapse(nodes:List<NodeInfo>,keep:Int=2):List<NodeInfo>{
  require(keep>=1);val out=ArrayList<NodeInfo>();var i=0
  while(i<nodes.size){val s=signature(nodes[i]);var j=i;while(j+1<nodes.size&&signature(nodes[j+1])==s)j++;val count=j-i+1
   for(k in 0 until minOf(keep,count))out+=nodes[i+k]
   if(count>keep)out[out.lastIndex]=out.last().copy(repeat=count)
   i=j+1
  };return out
 }
}