"""Compile the Console catalog with offline HTTP fixtures. Set ANDROID_JAR to a JVM-capable Android jar for org.json."""
from pathlib import Path
import os, subprocess, tempfile

root = Path(__file__).resolve().parents[1]
src = root / 'src/com/nova/agent'
main = (src / 'NovaMainActivity.kt').read_text()
settings = (src / 'NovaSettingsPicker.kt').read_text()
for text in (main, settings):
    assert 'NovaOpenCodeConsole.shouldRefresh()' in text
    assert 'NovaOpenCodeConsole.status()' in text
assert 'scroll.addView(models)' in main
assert 'models.addView(row)' in main
assert 'NovaChat.setChatProvider(activeId, false)\n                    NovaBrains.setPick("opencode", entry.id)' in main
assert 'NovaChat.setChatProvider(activeId, false)\n                    NovaBrains.setPick(provider, entry.id)' in settings
with tempfile.TemporaryDirectory() as temp:
    tmp = Path(temp)
    (tmp/'Context.kt').write_text("""
package android.content
import java.io.File
class Context(val filesDir: File, val assets: Assets)
class Assets(val dir: File) { fun open(path:String) = File(dir,path).inputStream() }
""")
    (tmp/'Check.kt').write_text(r'''
package com.nova.agent
import java.io.File
import android.content.*
import java.net.*
import org.json.*
object NovaVault {
    var key = ""
    fun plainKey(s:String)=key
    fun keyUsable(s:String)=key.isNotEmpty()
}
object NovaBrains {
    fun pick()="opencode" to "opencode/test"
    data class ModelEntry(val provider:String,val id:String,val name:String,val ctx:Long,val priceClass:String?,
        val promptPrice:Double?,val completionPrice:Double?,val family:String,val category:String,val status:String,
        val vision:Boolean?,val deprecated:Boolean,val fromKey:Boolean,val inputs:List<String>,val outputs:List<String>,
        val tools:Boolean,val reasoning:Boolean)
}
fun main(args:Array<String>){
    val ctx=Context(File("."),Assets(File(args[0])))
    val oc=NovaOpenCodeConsole
    val snapshot=ctx.assets.open("opencode-chat.json").bufferedReader().use { it.readText() }
    var payload=snapshot
    var code=200
    URL.setURLStreamHandlerFactory { protocol -> if(protocol!="https") null else object:URLStreamHandler(){
        override fun openConnection(url:URL)=object:HttpURLConnection(url){
            override fun connect(){}
            override fun disconnect(){}
            override fun usingProxy()=false
            override fun getResponseCode():Int {
                if(NovaVault.key.isEmpty()) {
                    check(url.path=="/inference/v1/models")
                    check(getRequestProperty("Authorization")==null)
                } else {
                    check(url.path=="/console/api/v1/models")
                    check(getRequestProperty("Authorization")=="Bearer fixture")
                }
                return code
            }
            override fun getInputStream()=payload.byteInputStream()
        }
    }}
    val cache=File("nova_opencode_console_models_v1.json")
    if(args.size>1)cache.writeText("broken")
    val list=oc.entries(ctx)
    check(list.size==92 && list.count { it.priceClass=="free" }==10)
    check(list.none { it.fromKey || oc.isSelectable(it.id) })
    check(oc.shouldRefresh() && !oc.shouldRefresh())
    check(oc.refresh(ctx).contains("preview"))
    code=503
    check(oc.refresh(ctx).contains("failed") && oc.entries(ctx).size==92)
    NovaVault.key="fixture"
    check(oc.shouldRefresh())
    code=200
    payload="""{"opencode":{"models":{"test":{"name":"Test","type":"chat","api":{"chat-completions":{}}},"other":{"type":"chat","api":{"messages":{}}},"image":{"type":"image"}}},"opencode-go":{"models":{"go":{"type":"chat"}}}}"""
    oc.refresh(ctx)
    check(oc.entries(ctx).size==3 && oc.isSelectable("opencode/test"))
    check(oc.isSelectable("opencode-go/go") && !oc.isSelectable("opencode/other"))
    val good=cache.readText()
    payload="{}"
    check(oc.refresh(ctx).contains("failed") && oc.entries(ctx).size==3 && cache.readText()==good)
    check("fixture" !in good)
    cache.delete()
    println("Catalog, preview, refresh, workspace and cache checks passed")
}
''')
    jar = str(Path(os.environ['ANDROID_JAR']).resolve())
    subprocess.run(['kotlinc','-nowarn','-cp',jar,str(src/'NovaOpenCodeConsole.kt'),'Context.kt','Check.kt','-include-runtime','-d','test.jar'],cwd=tmp,check=True)
    for extra in ([],['corrupt']):
        subprocess.run(['java','-cp','test.jar'+os.pathsep+jar,'com.nova.agent.CheckKt',str(root/'assets'),*extra],cwd=tmp,check=True)
