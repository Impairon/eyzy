package com.abo.avatarblackout
import org.junit.Assert.*
import org.junit.Test
class AccessibilityTreeSnapshotTest{
 @Test fun jsonPreservesStructureWithoutTextFields(){
  val node=NodeInfo("com.whatsapp","android.widget.FrameLayout","com.whatsapp:id/row",NodeBounds(1,2,30,40),true,
   children=listOf(NodeInfo("com.whatsapp","android.widget.ImageView","com.whatsapp:id/avatar",NodeBounds(2,3,20,21),true,clickable=true)))
  val json=node.toJson();assertEquals("com.whatsapp",json.getString("pkg"));assertEquals(1,json.getJSONObject("bounds").getInt("left"))
  assertFalse(json.has("text"));assertEquals("com.whatsapp:id/avatar",json.getJSONArray("children").getJSONObject(0).getString("viewId"))
 }
}