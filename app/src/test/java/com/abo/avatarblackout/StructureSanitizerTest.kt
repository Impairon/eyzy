package com.abo.avatarblackout
import org.junit.Assert.*
import org.junit.Test
class StructureSanitizerTest{
 private fun n(id:String?,cls:String="android.widget.TextView")=NodeInfo("org.telegram.messenger",cls,id,NodeBounds(0,0,10,10),true)
 @Test fun redactsInvalidIds(){assertEquals("<redacted-id>",StructureSanitizer.sanitize(n("private contact name")).viewId)}
 @Test fun keepsValidIds(){assertEquals("com.whatsapp:id/contact_photo",StructureSanitizer.sanitize(n("com.whatsapp:id/contact_photo")).viewId)}
 @Test fun redactsInvalidClasses(){assertEquals("<redacted-class>",StructureSanitizer.sanitize(n(null,"Label: private name")).className)}
 @Test fun passwordMarkerHasNoIdentity(){val x=StructureSanitizer.sanitize(n("com.whatsapp:id/password","<password-field>"));assertEquals("",x.pkg);assertNull(x.viewId);assertEquals("<password-field>",x.className)}
 @Test fun collapsesIdenticalSiblingRows(){val x=StructureSanitizer.collapse(List(10){n("com.whatsapp:id/contact_photo")});assertEquals(2,x.size);assertEquals(10,x.last().repeat)}
 @Test fun detectionSanitizationPreservesEveryRepeatedRow(){val root=NodeInfo("com.whatsapp","android.widget.ListView",null,NodeBounds(0,0,100,500),true,children=List(5){n("com.whatsapp:id/contact_photo","android.widget.ImageView").copy(bounds=NodeBounds(0,it*80,60,it*80+60))});val safe=StructureSanitizer.sanitize(root,collapseIdenticalSiblings=false);assertEquals(5,safe.children.size)}
 @Test fun sanitizedJsonIsAscii(){val x=StructureSanitizer.sanitize(n("اسم","اسم")).toJson().toString();assertTrue(x.all{it.code<128})}
}