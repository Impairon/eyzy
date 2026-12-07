#!/usr/bin/env python3
"""Reject raw or potentially private UI dumps from committed fixture directories."""
import json,os,re,sys
ID=re.compile(r"^[A-Za-z0-9_.]+:id/[A-Za-z0-9_]+$");CLS=re.compile(r"^[A-Za-z0-9_.$]{1,120}$");PKG=re.compile(r"^[A-Za-z0-9_.]{1,120}$")
NODE={"pkg","className","viewId","bounds","visible","clickable","scrollable","enabled","focusable","children","repeat"}
TOP={"schemaVersion","source","privacy","device","root"};errors=[]
def fail(p,m):errors.append(f"{p}: {m}")
def check_node(p,n,depth=0):
 if depth>48:fail(p,"tree exceeds maximum depth");return
 if not isinstance(n,dict):fail(p,"node must be an object");return
 extra=set(n)-NODE
 if extra:fail(p,f"unexpected node keys {sorted(extra)}")
 if "text" in n:fail(p,"text field is forbidden, even when null")
 pkg=n.get("pkg","")
 if pkg and not PKG.fullmatch(pkg):fail(p,"invalid package identifier")
 cls=n.get("className","")
 if cls not in("<password-field>","<redacted-class>") and not CLS.fullmatch(cls):fail(p,"invalid class name")
 rid=n.get("viewId")
 if rid not in(None,"<redacted-id>") and(not isinstance(rid,str) or not ID.fullmatch(rid)):fail(p,"invalid resource ID")
 if not isinstance(n.get("bounds"),dict):fail(p,"missing bounds")
 kids=n.get("children",[])
 if not isinstance(kids,list):fail(p,"children must be a list");return
 for c in kids:check_node(p,c,depth+1)
def check_file(p):
 if p.endswith(".xml"):fail(p,"raw XML dumps are forbidden; run scrub_xml.py");return
 if not p.endswith(".json"):return
 raw=open(p,"rb").read()
 try:raw.decode("ascii")
 except UnicodeDecodeError:fail(p,"non-ASCII bytes");return
 try:d=json.loads(raw)
 except Exception as e:fail(p,f"invalid JSON: {e}");return
 if set(d)-TOP:fail(p,f"unexpected top-level keys {sorted(set(d)-TOP)}")
 if d.get("schemaVersion")!=2:fail(p,"fixture must use schemaVersion 2")
 if "capturedAt" in d:fail(p,"precise capture timestamp is forbidden")
 check_node(p,d.get("root"))
for arg in sys.argv[1:]:
 if os.path.isdir(arg):
  for root,_,files in os.walk(arg):
   for name in files:check_file(os.path.join(root,name))
 elif os.path.isfile(arg):check_file(arg)
 else:fail(arg,"path does not exist")
if errors:print("\n".join(errors));sys.exit(1)
print("fixtures OK")
