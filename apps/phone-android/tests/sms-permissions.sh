#!/usr/bin/env bash
set -eu
src="$(dirname "$0")/../src/com/nova/agent/NovaSmsPermissions.java"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp "$src" "$tmp/"
cd "$tmp"
echo 'package android.content.pm; public class PackageManager { public static final int PERMISSION_GRANTED=0; }' > PackageManager.java
echo 'package android.content; public class Context {
 public String grant="";
 public int checkSelfPermission(String p) {
  if(grant==null) throw new SecurityException();
  return p.equals(grant)?0:-1;
 }
}' > Context.java
cat > Activity.java <<'JAVA'
package android.app;
public class Activity extends android.content.Context {
 public Runnable queued;
 public int requests;
 public boolean fail;
 public boolean isFinishing(){return false;}
 public boolean isDestroyed(){return false;}
 public void runOnUiThread(Runnable r){queued=r;}
 public void requestPermissions(String[] p,int code){
  if(fail) throw new IllegalStateException();
  requests++;
 }
}
JAVA
cat > Test.java <<'JAVA'
import android.app.Activity;
import static com.nova.agent.NovaSmsPermissions.*;
class Test {
 public static void main(String[] args){
  Activity a=new Activity();
  a.grant="read";
  assert blocked(a,null,"read",1)==null;
  assert blocked(a,null,"send",2)!=null;
  assert blocked(a,a,"send",2)!=null;
  Runnable first=a.queued;
  assert blocked(a,a,"receive",3).contains("pending");
  assert first==a.queued;
  a.grant="send";
  first.run();
  assert a.requests==0;
  a.grant=null;
  assert blocked(a,a,"read",1).contains("verify");
  assert a.queued==first;
  a.grant="";
  assert firstRun(a,new String[]{"read"});
  assert blocked(a,a,"read",1).contains("pending");
  finish(a,1001);
  blocked(a,a,"read",1);
  a.queued.run();
  assert a.requests==2;
  finish(a,2);
  assert blocked(a,a,"read",1).contains("pending");
  finish(a,1);
  a.fail=true;
  blocked(a,a,"receive",3);
  a.queued.run();
  a.fail=false;
  blocked(a,a,"send",2);
  a.queued.run();
  assert a.requests==3;
  finish(a,2);
  a.grant="send";
  assert blocked(a,a,"send",2)==null;
  System.out.println("SMS permission checks passed");
 }
}
JAVA
javac -d . *.java
java -ea Test
