package com.nova.agent

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * NovaJarvisSettings — the JARVIS settings surface: engine status and
 * managed lifecycle controls, plus JARVIS's own ElevenLabs voice picker
 * and preview. It lives under Settings → JARVIS and is also reachable
 * from the JARVIS screen's gear. Nova's own voice is never changed here;
 * the ElevenLabs key is reused through Nova's existing secure road.
 */
object NovaJarvisSettings {

    @Volatile var sampleStatus: String = ""
    @Volatile var engineStatus: String = "Engine status not checked yet."

    private fun voiceLabel(): String = NovaJarvisVoice.voiceName(NovaJarvisVoice.voiceId())

    /** Settings → JARVIS page. */
    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(
            act, inner,
            "JARVIS is Nova's God's Eye View live-intelligence interface: a full-screen 3D globe with live public aircraft, satellites, weather, news and disaster layers, simulated cockpit and visual modes, voice navigation and spoken briefings. The visualization engine is the MIT-licensed God's Eye View running on your Mac through the existing Nova-Powers connection — no new pairing."
        )
        NovaScreens.section(act, inner, "God's Eye engine")
        val engineTv = NovaUi.text(act, engineStatus, 13f, act.theme.text)
        inner.addView(engineTv)
        NovaScreens.secondaryButton(act, inner, "Check engine") {
            engineTv.text = "Checking JARVIS engine…"
            Thread {
                val r = NovaJarvis.engine("status")
                engineStatus = describeEngine(r)
                act.runOnUiThread { engineTv.text = engineStatus }
            }.start()
        }
        NovaScreens.actionButton(act, inner, "Open JARVIS") { NovaJarvis.open(act) }
        NovaScreens.secondaryButton(act, inner, "Start engine") { runEngine(act, "start", engineTv) }
        NovaScreens.secondaryButton(act, inner, "Restart engine") { runEngine(act, "restart", engineTv) }
        NovaScreens.secondaryButton(act, inner, "Recover engine") { runEngine(act, "recover", engineTv) }
        NovaScreens.secondaryButton(act, inner, "Stop engine") { runEngine(act, "stop", engineTv) }

        NovaScreens.section(act, inner, "JARVIS voice")
        NovaScreens.bodyText(
            act, inner,
            "JARVIS speaks with its own ElevenLabs voice — separate from Nova's voice, which stays exactly as it is. The existing ElevenLabs key is reused securely through Nova's current voice road; no key is shown or stored here, and no credits are ever purchased."
        )
        val voiceInfo = NovaUi.text(
            act,
            "Nova's own voice (unchanged): ${NovaElevenLabs.freeVoiceName(NovaElevenLabs.voiceId()) ?: "current pick"}\nJARVIS voice: ${voiceLabel()}",
            13f, act.theme.text
        )
        inner.addView(voiceInfo)
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        inner.addView(box)
        fun rerender() {
            voiceInfo.text = "Nova's own voice (unchanged): ${NovaElevenLabs.freeVoiceName(NovaElevenLabs.voiceId()) ?: "current pick"}\nJARVIS voice: ${voiceLabel()}"
            buildVoiceSection(act, box) { rerender(); refresh() }
        }
        rerender()
        NovaScreens.mutedText(
            act, inner,
            "Preview uses the same ElevenLabs road Nova speaks through. If her Linux/voice job is unavailable the failure is named plainly — no substitute voice is used."
        )
    }

    private fun describeEngine(r: NovaJarvis.Result): String {
        if (!r.ok) return "Engine unavailable: ${r.error.ifEmpty { "error" }}"
        val eng = r.json?.optJSONObject("engine") ?: r.json?.optJSONObject("result") ?: return r.body.take(400)
        val healthy = eng.optBoolean("healthy", eng.optBoolean("ok", false))
        return buildString {
            append(if (healthy) "Engine: running" else "Engine: stopped")
            append(" · installed=").append(eng.optBoolean("installed", false))
            if (eng.optString("url", "").isNotEmpty()) append(" · ").append(eng.optString("url"))
            if (eng.optString("commit", "").isNotEmpty()) append(" · commit ").append(eng.optString("commit").take(10))
            append(" · ").append(eng.optString("license", "MIT"))
            val err = eng.optString("lastError", "")
            if (!healthy && err.isNotEmpty()) append("\n").append(err)
        }
    }

    private fun runEngine(act: Activity, action: String, tv: TextView? = null) {
        if (tv != null) tv.text = "Engine $action…"
        engineStatus = "Engine $action…"
        Thread {
            val r = NovaJarvis.engine(action)
            engineStatus = describeEngine(r)
            act.runOnUiThread {
                tv?.text = engineStatus
                try { NovaChat.surfaceNote("JARVIS engine $action: ${if (r.ok) "done" else r.error.ifEmpty { "failed" }}") } catch (e: Exception) { }
            }
        }.start()
    }

    /** Shared voice rows (page + dialog): selection writes ONLY jarvisVoiceId. */
    fun buildVoiceSection(act: Activity, parent: LinearLayout, refresh: () -> Unit) {
        parent.removeAllViews()
        val t = NovaTheme.of(act)
        // Follow Nova's current voice.
        val currentId = NovaJarvisVoice.voiceId()
        val follows = NovaJarvisVoice.followsNova()
        row(
            act, parent, t,
            "Follow Nova's current voice — ${NovaElevenLabs.freeVoiceName(NovaElevenLabs.voiceId()) ?: "current pick"}",
            follows,
            onPick = {
                NovaJarvisVoice.useNovaVoice()
                refresh()
            },
            onSample = { playSample(act, NovaElevenLabs.voiceId(), NovaElevenLabs.freeVoiceName(NovaElevenLabs.voiceId()) ?: "Nova's voice", refresh) }
        )
        for (voice in NovaElevenLabs.FREE_VOICES) {
            val picked = !follows && currentId == voice.id
            row(
                act, parent, t,
                voice.name + if (picked) " — JARVIS voice now" else "",
                picked,
                onPick = {
                    NovaJarvisVoice.setVoiceId(voice.id)
                    refresh()
                },
                onSample = { playSample(act, voice.id, voice.name, refresh) }
            )
        }
        // Custom existing Voice ID.
        val input = NovaUi.input(act, "Existing ElevenLabs Voice ID")
        input.setSingleLine(true)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 8)
        parent.addView(input, lp)
        val use = NovaUi.text(act, "Use this Voice ID", 13.5f, NovaTheme.primary(), bold = true)
        use.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 8), NovaUi.dp(act, 4), NovaUi.dp(act, 6))
        use.setOnClickListener {
            val id = input.text.toString().trim()
            if (!NovaJarvisVoice.validId(id)) {
                sampleStatus = "That Voice ID does not look right — use the ID from your ElevenLabs voice settings."
                refresh()
            } else if (NovaJarvisVoice.setVoiceId(id)) {
                sampleStatus = "JARVIS voice set to ${NovaJarvisVoice.voiceName(id)}."
                refresh()
            } else {
                sampleStatus = "That Voice ID could not be saved."
                refresh()
            }
        }
        parent.addView(use)
        if (sampleStatus.isNotEmpty()) {
            val st = NovaUi.text(act, sampleStatus, 12.5f, t.muted)
            st.setPadding(0, NovaUi.dp(act, 4), 0, NovaUi.dp(act, 4))
            parent.addView(st)
        }
    }

    private fun row(
        act: Activity, parent: LinearLayout, t: NovaTheme.Tokens,
        label: String, picked: Boolean, onPick: () -> Unit, onSample: () -> Unit
    ) {
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 6), NovaUi.dp(act, 4), NovaUi.dp(act, 6))
        r.minimumHeight = NovaUi.dp(act, 48)
        val name = NovaUi.text(act, label, 14.5f, t.text, bold = picked)
        name.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 6), NovaUi.dp(act, 8), NovaUi.dp(act, 6))
        name.setOnClickListener { onPick() }
        r.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sample = NovaUi.text(act, "Sample", 13f, NovaTheme.primary(), bold = true)
        sample.setPadding(NovaUi.dp(act, 8), NovaUi.dp(act, 6), NovaUi.dp(act, 8), NovaUi.dp(act, 6))
        sample.setOnClickListener { onSample() }
        r.addView(sample)
        parent.addView(r)
    }

    private fun playSample(act: Activity, voiceId: String, name: String, refresh: () -> Unit) {
        sampleStatus = "Playing $name's sample in JARVIS voice…"
        refresh()
        val app = act.applicationContext
        Thread {
            val ok = NovaJarvisVoice.preview(app, voiceId)
            sampleStatus = if (ok) {
                "That was $name (JARVIS voice)."
            } else {
                "$name's sample could not play — ${NovaJarvisVoice.lastError ?: "the ElevenLabs voice could not serve"}. No other voice was used."
            }
            try { act.runOnUiThread { refresh() } } catch (e: Exception) { }
        }.start()
    }

    /** Compact voice picker dialog for the JARVIS screen's gear. */
    fun openVoiceDialog(act: Activity, onChanged: () -> Unit) {
        val dlg = Dialog(act)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(act, 16), NovaUi.dp(act, 16), NovaUi.dp(act, 16), NovaUi.dp(act, 16))
        col.background = NovaUi.panelGround(act)
        col.addView(NovaUi.text(act, "JARVIS voice", 17f, NovaTheme.text(), bold = true))
        val info = NovaUi.text(act, "", 12.5f, NovaTheme.muted())
        col.addView(info)
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        col.addView(box)
        fun rerender() {
            info.text = "JARVIS voice: ${voiceLabel()} · Nova's voice is unchanged. ElevenLabs key reused securely; no credits purchased."
            buildVoiceSection(act, box) { rerender(); onChanged() }
        }
        rerender()
        val close = NovaUi.button(act, "Close", primary = true) { dlg.dismiss() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 12)
        col.addView(close, lp)
        val scroll = ScrollView(act)
        scroll.addView(col)
        dlg.setContentView(scroll)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dlg.show()
    }
}
