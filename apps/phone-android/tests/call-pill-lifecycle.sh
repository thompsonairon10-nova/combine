#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
src=src/com/nova/agent/NovaMainActivity.kt
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
{
cat <<'KT'
object NovaLiveService {
    var active=false
    var starts=0
    fun isLive()=active
    fun start(owner:Any){starts++;active=true}
}
object NovaMicRoad { const val PERMISSION="mic" }
object NovaRealtimeClient { fun lastError():String?=null }
object NovaChat { fun surfaceNote(message:String):Nothing=error(message) }
class Harness {
    var screen="chat"
    var granted=false
    var asks=0
    lateinit var delayed:()->Unit
    fun postDelayed(callback:()->Unit, delay:Int){delayed=callback}
    fun checkSelfPermission(name:String)=if(granted) 0 else -1
    fun requestPermissions(names:Array<String>,code:Int){check(code==9102);asks++}
    fun openCallPill(){callPillOpen=true}
    fun closeCallPill(){callPillOpen=false}
KT
sed -n '/private var callPillOpen:/p; /private var callPillRevision =/p; /fun toggleCallPill()/,/private fun openCallPill()/{ /private fun openCallPill()/!p; }' "$src" |
  sed 's/android.content.pm.PackageManager.PERMISSION_GRANTED/0/g;s/android.os.Handler(android.os.Looper.getMainLooper()).postDelayed/postDelayed/'
cat <<'KT'
    fun run(){
        toggleCallPill()
        check(asks==1 && NovaLiveService.starts==0)
        granted=true
        startLiveSessionAndPill()
        startLiveSessionAndPill()
        check(NovaLiveService.starts==1)
        repeat(20){
            toggleCallPill()
            check(callPillOpen==(it%2==0) && NovaLiveService.active)
        }
        delayed()
        check(!callPillOpen && NovaLiveService.starts==1)
        NovaLiveService.active=false
        toggleCallPill()
        delayed()
        check(callPillOpen && NovaLiveService.starts==2)
        println("Call pill lifecycle passed")
    }
}
fun main(){Harness().run()}
KT
} > "$tmp/Pill.kt"
kotlinc "$tmp/Pill.kt" -include-runtime -d "$tmp/pill.jar"
java -jar "$tmp/pill.jar"
