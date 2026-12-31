package com.nova.agent

internal object NovaAvatarMode {
    // Match activity labels only, never the contents of a user's message.
    private val task = Regex("""\b(edit\w*|cod(e|ing)|diff\w*|writ(ing|e)|patch\w*|read\w*|build\w*|running|search\w*|test\w*|compil\w*|terminal|execut\w*|shell|command\w*|tools?|automat\w*|debug\w*|troubleshoot\w*|diagnos\w*|stacktrace|traceback|fixing|repair\w*|working)\b""", RegexOption.IGNORE_CASE)
    private val art = Regex("""\b((re)?design(ing|s|ed)?|paint(ing)?|illustrat\w*|drawing|mockups?|wireframes?|artwork|figma|graphics?|logo|poster|banner|canvas|layout|ui|ux|typography|wallpaper|image gen\w*)\b""",RegexOption.IGNORE_CASE)
    private val media = Regex("""\b(images?|pictures?|photos?|icons?|portraits?|art|visuals?)\b""",RegexOption.IGNORE_CASE)
    private val modifies = Regex("""\b(edit\w*|generat\w*|creat\w*|mak\w*|retouch\w*|render\w*|crop\w*|resiz\w*|recolor\w*|draw\w*|updat\w*|modify\w*)\b""",RegexOption.IGNORE_CASE)
    private val fileArt = Regex("""\.(png|jpe?g|gif|webp|svg|psd|fig|avif|xcf|kra|sketch|ai|css|scss)([?#].*)?$""",RegexOption.IGNORE_CASE)
    private val technical = Regex("""\b(terminal|shell|command|debug\w*|test\w*|compil\w*|automation|stacktrace|git|diff)\b""",RegexOption.IGNORE_CASE)
    fun designing(label:String, target:String=""):Boolean {
        val words=label.replace('_',' ').replace('-',' ')
        if(technical.containsMatchIn(words)) return false
        return art.containsMatchIn(words) || (modifies.containsMatchIn(words) &&
            (media.containsMatchIn(words) || fileArt.containsMatchIn(target) || fileArt.containsMatchIn(words)))
    }

    fun choose(speaking:Boolean, busy:Boolean, step:String, thinking:Boolean=false,
               streaming:Boolean=false, remote:Boolean=false,
               visibleLine:String="", visibleTool:Boolean=false, editing:Boolean=false,
               target:String="", heldDesign:Boolean=false):String {
        return when {
            step.isNotBlank() -> if(designing(step,target)) "paint" else "work"
            designing(visibleLine,target) || (heldDesign && visibleLine.isNotBlank()) -> "paint"
            visibleTool || editing || remote -> "work"
            task.containsMatchIn(visibleLine.replace('_',' ')) -> "work"
            speaking || streaming -> "chat"
            thinking -> "thinking"
            busy -> "chat"
            else -> "idle"
        }
    }
    fun atPlayback(levels:FloatArray,ms:Int):Float {
        if(ms<0 || ms/10 !in levels.indices) return 0f
        val i=ms/10
        return (levels[maxOf(0,i-1)]+2*levels[i]+levels[minOf(i+1,levels.lastIndex)])/4
    }
    fun level(rms:Double) = ((rms-170.0)/5600.0).coerceIn(0.0,1.0).toFloat()
}
