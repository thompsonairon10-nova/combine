"""Run with Python 3, kotlinc, Java and JSON_JAR pointing at org.json."""
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
src = next(p for p in (root / 'project/src', root / 'src') if p.is_dir())
chat = (src / 'com/nova/agent/NovaChat.kt').read_text()
assert "This chat has grown heavy" not in chat
assert "hygieneFires" not in chat
assert "autoCompactIfNeeded(offeredTokens, assignment.model)" not in chat
assert "launchChatMaintenance(ctx.chatId)" in chat
assert "windowHistory(historyMessages(ctx.chatId)" in chat
settings = (src / 'com/nova/agent/NovaSettings.kt').read_text()
assert settings.count('val mannerCard =') == 1
assert 'NovaPhoneHands.setSavedLive(on)' in settings
assert 'NovaSettingMode.setSavedLive(on)' in settings

def section(start, end):
    pos = chat.index(start)
    return chat[pos:chat.index(end, pos)]

# Exercise the production lock, snapshot commit and worker with isolated dependencies.
prefix = r'''import org.json.*
import java.util.concurrent.*
import java.io.File
object NovaStore {
 val root=JSONObject()
 @Synchronized fun <T> mutate(f:()->T)=f()
 fun settings()=root
 fun store()=root
 fun saveSoon(){}
 fun saveNow(){}
 fun saveNowVerified()=true
}
object NovaJournal {fun logAction(a:String,b:String){}}
object NovaMemoryVault {
 fun writeRecordNote(d:File,r:JSONObject,k:String):File?=File.createTempFile("note","tmp").apply{writeText("ok");deleteOnExit()}
 class Note(val body:String)
 fun parseNote(s:String):Note?=Note(s)
}
object NovaFoldGraph {fun save(d:File,id:String,key:String,f:File)=true}
object NovaSkills {fun sha256Hex(s:String)="sha"}
object NovaBrains {val model="test"; fun assignForRole(ctx:Int,r:Int)=this}
object NovaTurnRegistry {
 fun runningTurnsFor(id:String)=emptyList<Int>()
 fun pendingFor(id:String)=emptyList<Int>()
}
object Chat {
 val c=JSONObject().put("id","one").put("messages",JSONArray().apply{repeat(20){put(JSONObject().put("text","item$it"))}})
 val compactLocks=ConcurrentHashMap.newKeySet<String>()
 val busy=false
 val appCtx=0
 val TURN_ROLE=1
 var compactProbe:(()->Unit)?=null
 var onTranscriptChanged:(()->Unit)?=null
 fun bumpHistoryEpoch(){}
 fun compactCooldownMs(n:Int)=60000L
 fun compactTranscript(a:JSONArray)="input"
 fun activeChat()=error("active chat lookup forbidden") as JSONObject
 fun chatById(id:String)=c
 fun busStoreDir()=File(".")
 fun compactCut(a:JSONArray):IntRange?=1..5
 fun isPcTaskMessage(m:JSONObject)=false
 fun isCompacting(id:String)=compactLocks.contains(id)
 fun refreshCompactAnchor(c:JSONObject){}
 fun offeredWindowTokens(a:Int,b:NovaBrains)=100L
 fun usageAnchor(c:JSONObject)=200L
 fun compactPrepareThreshold(v:Long)=20L
 fun autoCompactWindow(v:Long)=v
 fun autoCompactFor(c:JSONObject,v:Long,m:String)=performCompact(c,true)
 val entered=CountDownLatch(1)
 val release=CountDownLatch(1)
 var calls=0
 var fail=false
 fun compactSummarize(a:JSONArray):String? {
    calls++;entered.countDown();check(release.await(5,TimeUnit.SECONDS))
    return if(fail) null else "ok"
 }
'''
suffix = r''' fun waitDone(){repeat(500){if(maintenance.isEmpty())return;Thread.sleep(5)};error("stuck")}
 fun run(){
   launchChatMaintenance("one")
   check(entered.await(3,TimeUnit.SECONDS))
   repeat(20){launchChatMaintenance("one"); NovaStore.mutate { c.getJSONArray("messages").put(JSONObject().put("text","new$it")) }}
   check(!performCompact(c,false))
   release.countDown();waitDone()
   check(calls==1 && compactLocks.isEmpty())
   check(c.getJSONArray("messages").length()==40)
   check(c.getJSONArray("messages").getJSONObject(39).getString("text")=="new19")
   launchChatMaintenance("one");waitDone();check(calls==1)
   c.remove("compactCooldownUntil");fail=true
   launchChatMaintenance("one");waitDone();check(calls==2 && compactLocks.isEmpty())
   c.remove("compactCooldownUntil");fail=false
   launchChatMaintenance("one");waitDone();check(calls==3 && c.getJSONArray("messages").length()==35)
   println("PASS stalled provider, concurrent appends, stale discard, cooldown, provider failure, successful archive")
 }
}
fun main()=Chat.run()
'''
with tempfile.TemporaryDirectory() as tmp:
    source = Path(tmp) / 'CheckChat.kt'
    output = Path(tmp) / 'chat.jar'
    jar = os.environ.get('JSON_JAR', str(root / 'tests/json-20240303.jar'))
    source.write_text(prefix +
        section('    private fun performCompact(', '    fun compactChat(') +
        section('    private val maintenance =', '    private const val PC_TASK_PREFIX') +
        suffix)
    subprocess.run(['kotlinc', '-nowarn', '-cp', jar, source, '-include-runtime', '-d', output], check=True)
    subprocess.run(['java','-cp',str(output)+os.pathsep+jar,'CheckChatKt'],check=True,timeout=20)
