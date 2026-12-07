package com.abo.avatarblackout
import org.junit.Assert.*
import org.junit.Test
class AvatarDetectionFixtureTest{
 private val reviewed=setOf("com.whatsapp:id/parent_group_profile_photo","com.whatsapp:id/contact_photo","com.whatsapp:id/wds_profile_picture","com.whatsapp:id/community_announcement_group_photo","com.whatsapp:id/parent_stack_photo","com.whatsapp:id/photo")
 private val candidate=Regex("photo|avatar|picture|profile|portrait|headshot|actor_image|initials|group_image",RegexOption.IGNORE_CASE)
 @Test fun whatsappFixturesProduceUniquePlausibleCandidates(){
  listOf("whatsapp-structure-335.json","whatsapp-structure-333.json","whatsapp-structure-431.json").forEach{name->
   val f=Fixtures.load(name);val all=AvatarDetectionEngine.detectAll(f.root,f.density,f.height)
   assertTrue("$name has no candidates",all.isNotEmpty());assertEquals(all.size,all.map{it.mask}.toSet().size)
   all.forEach{assertTrue(it.mask.left>=0);assertTrue(it.mask.right<=f.width);assertTrue(it.mask.width in (16*f.density).toInt()..(160*f.density).toInt())}
  }
 }
 @Test fun telegramFixturesDoNotInventResourceIdCandidates(){
  listOf("telegram-structure-71.json","telegram-structure-109.json").forEach{name->val f=Fixtures.load(name);assertTrue(AvatarDetectionEngine.detectAll(f.root,f.density,f.height).isEmpty())}
 }
 @Test fun avatarLikeIdsAreReviewed(){
  val found=mutableSetOf<String>()
  fun visit(n:NodeInfo){n.viewId?.takeIf{candidate.containsMatchIn(it)}?.let(found::add);n.children.forEach(::visit)}
  listOf("whatsapp-structure-335.json","whatsapp-structure-333.json","whatsapp-structure-431.json","telegram-structure-71.json","telegram-structure-109.json").forEach{visit(Fixtures.load(it).root)}
  assertTrue("Unexpected IDs: ${found-reviewed}",reviewed.containsAll(found));assertTrue(found.isNotEmpty())
 }

 @Test fun telegramContactsFixturePreservesAvatarRowStructure(){
  val f=Fixtures.load("telegram-contacts-structure.json")
  val rows=mutableListOf<NodeInfo>()
  fun visit(n:NodeInfo){
   if(n.pkg=="org.telegram.messenger"&&n.className=="android.widget.CheckBox")rows.add(n)
   n.children.forEach(::visit)
  }
  visit(f.root)
  assertTrue("Telegram contact rows missing",rows.isNotEmpty())
  val row=rows.first()
  val avatar=row.children.single{it.className=="android.view.View"}
  assertTrue((avatar.bounds.right - avatar.bounds.left) in (32*f.density).toInt()..(56*f.density).toInt())
  assertEquals(2,row.children.count{it.className=="android.widget.TextView"&&it.bounds.bottom>it.bounds.top})
  assertTrue(row.children.any{it.className=="android.widget.Switch"})
  assertTrue("Repeated contact rows were not preserved",rows.any{it.repeat>=2})
 }

}
