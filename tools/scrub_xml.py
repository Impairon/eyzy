#!/usr/bin/env python3
"""Convert raw UIAutomator XML into a structure-only JSON fixture."""
import json,re,sys,xml.etree.ElementTree as ET
ID=re.compile(r"^[A-Za-z0-9_.]+:id/[A-Za-z0-9_]+$");CLS=re.compile(r"^[A-Za-z0-9_.$]{1,120}$");PKG=re.compile(r"^[A-Za-z0-9_.]{1,120}$")
BOUNDS=re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
def flag(v):return v=="true"
def shape(n):return(n["pkg"],n["className"],n["viewId"],n["visible"],n["clickable"],n["scrollable"],n["enabled"],n["focusable"],tuple(shape(c) for c in n["children"]))
def collapse(ns,keep=2):
 out=[];i=0
 while i<len(ns):
  j=i
  while j+1<len(ns) and shape(ns[j+1])==shape(ns[i]):j+=1
  run=ns[i:j+1];out.extend(run[:keep])
  if len(run)>keep:out[-1]["repeat"]=len(run)
  i=j+1
 return out
def convert(e):
 m=BOUNDS.fullmatch(e.get("bounds",""));l,t,r,b=map(int,m.groups()) if m else(0,0,0,0);bounds={"left":l,"top":t,"right":r,"bottom":b}
 if flag(e.get("password")):return{"pkg":"","className":"<password-field>","viewId":None,"bounds":bounds,"visible":True,"clickable":False,"scrollable":False,"enabled":False,"focusable":False,"children":[]}
 rid=e.get("resource-id","");cls=e.get("class","");pkg=e.get("package","")
 return{"pkg":pkg if PKG.fullmatch(pkg) else"","className":cls if CLS.fullmatch(cls) else"<redacted-class>","viewId":rid if ID.fullmatch(rid) else(None if not rid else"<redacted-id>"),"bounds":bounds,"visible":True,"clickable":flag(e.get("clickable")),"scrollable":flag(e.get("scrollable")),"enabled":flag(e.get("enabled")),"focusable":flag(e.get("focusable")),"children":collapse([convert(c) for c in e if c.tag=="node"])}
def main(src,dst):
 root=ET.parse(src).getroot();first=next(root.iter("node"))
 doc={"schemaVersion":2,"source":"uiautomator-scrubbed","privacy":"Structure only. No text, descriptions, hints, labels, or user-authored content.","root":convert(first)}
 with open(dst,"w",encoding="ascii") as f:json.dump(doc,f,separators=(",",":"),ensure_ascii=True)
if __name__=="__main__":
 if len(sys.argv)!=3:raise SystemExit("usage: scrub_xml.py input.xml output.json")
 main(sys.argv[1],sys.argv[2])
