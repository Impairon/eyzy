package com.abo.avatarblackout
data class AvatarCandidate(val mask:Box,val clip:Box?=null)
object AvatarDetectionEngine{
 private const val LINKEDIN_PACKAGE="com.linkedin.android"
 private val avatarId=Regex("photo|avatar|picture|profile|portrait|headshot|actor_image|initials|group_image")
 fun classify(packageName:String,viewId:String?,className:String,bounds:Box,density:Float,screenHeight:Int):AvatarCandidate?{
  val w=bounds.width;val h=bounds.height;if(w<=0||h<=0||density<=0f)return null
  val id=viewId.orEmpty().lowercase()
  val byId=avatarId.containsMatchIn(id)&&w>=16*density&&w<=160*density
  val bySize=className.contains("ImageView")&&packageName==LINKEDIN_PACKAGE&&w>=28*density&&w<=110*density
  if(!byId&&!bySize)return null
  if(w.toFloat()/h in 0.8f..1.25f)return AvatarCandidate(bounds)
  val textOnly=className.contains("TextView")&&!id.contains("initials")
  if(!byId||textOnly)return null
  val g=AvatarGeometry.forPartiallyVisibleAvatar(bounds,screenHeight)?:return null
  return AvatarCandidate(g.mask,g.clip)
 }
 fun detectAll(root:NodeInfo,density:Float,screenHeight:Int):List<AvatarCandidate>{
  val found=ArrayList<AvatarCandidate>()
  fun visit(n:NodeInfo){if(!n.visible)return
   classify(n.pkg,n.viewId,n.className,Box(n.bounds.left,n.bounds.top,n.bounds.right,n.bounds.bottom),density,screenHeight)?.let(found::add)
   n.children.forEach(::visit)
  }
  // Preserve repeated visible rows in live scans; collapsing is export-only.
  visit(StructureSanitizer.sanitize(root, collapseIdenticalSiblings = false));return found.distinctBy{it.mask}
 }
}