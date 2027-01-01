package com.nova.agent

fun main() {
    val voice = NovaFailureVoice
    val ask = "Check the integrity of the source"
    val denial = voice.explain("shell", "Shell command failed — permission denied /secret", ask)
    check("permission" in denial && "hashes" in denial && "secret" !in denial)
    val failed = voice.explain("shell", """{"status":"FAILED","exitCode":1,"stdout":"permission denied secret"}""", "rebuild")
    check("exit code 1" in failed && "permission" !in failed && "secret" !in failed)
    check("worked" in voice.explain("shell", """{"status":"SUCCESS","stdout":"access denied"}""",ask))
    check("still running" in voice.explain("shell", """{"status":"RUNNING"}""",ask))
    check("canceled" in voice.explain("shell", """{"status":"CANCELLED"}""",ask))
    check("time" in voice.explain("read_file","",ask,timeout=true))
    check("same result" in voice.explain("read_file","unchanged",ask))
    check("same result" !in voice.explain("read_file","unknown",ask,repeated=false))
    check("couldn't tell why" in voice.explain("shell","Shell command failed — e","go"))
    val a = NovaAutoResume
    val chain = a.noteAttempt(a.newChain("id","chat",ask,1L,true),a.KIND_HARNESS_PARK,"Checking files",emptyList(),denial,2L)
    check(a.shouldAutoResume(chain))
    check("announce a restart" in a.resumeNote(chain,2))
    check(a.lastAttempt(chain)?.optString("settleLine")==denial)
    for(outcome in listOf(a.OUTCOME_FINISHED,a.OUTCOME_PARKED_BOUND,a.OUTCOME_PARKED_OWNER,a.OUTCOME_BRAIN)){
        val reply = a.reportFor(chain,outcome)
        check(listOf("parked","watchdog","Loop harness","Try 1","tool calls").none { it in reply })
    }
    println(denial)
    println(failed)
    println("Conversational recovery checks passed")
}
