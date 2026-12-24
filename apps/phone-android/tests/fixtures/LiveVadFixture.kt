package com.nova.agent

import kotlin.system.exitProcess

object LiveVadFixture {
    private var checks = 0
    private var failures = 0

    private fun check(name: String, ok: Boolean) {
        checks++
        if (ok) println("PASS $name") else {
            failures++
            println("FAIL $name")
        }
    }

    private fun pcm(value: Short, bytes: Int = 2048): ByteArray {
        val out = ByteArray(bytes)
        var i = 0
        while (i + 1 < bytes) {
            out[i] = value.toByte()
            out[i + 1] = (value.toInt() shr 8).toByte()
            i += 2
        }
        return out
    }

    @JvmStatic
    fun main(args: Array<String>) {
        check("rms.silence", NovaLiveAudio.rmsPcm16(pcm(0)) == 0)
        check("rms.full-scale", NovaLiveAudio.rmsPcm16(pcm(Short.MAX_VALUE)) > 32000)
        check("vad.silence", NovaLiveAudio.Vad().accept(pcm(0)) == NovaLiveAudio.VadEvent.SILENCE)

        val vad = NovaLiveAudio.Vad()
        check("vad.opens-on-speech", vad.accept(pcm(5000)) == NovaLiveAudio.VadEvent.SPEECH_START)
        repeat(3) { vad.accept(pcm(0)) }
        check("vad.waits-for-endpoint", vad.inSpeech())
        repeat(10) { vad.accept(pcm(0)) }
        check("vad.endpoint-emits-once", !vad.inSpeech() && vad.lastSegment.isNotEmpty())
        check("vad.endpoint-clears", vad.accept(pcm(0)) == NovaLiveAudio.VadEvent.SILENCE)

        val short = NovaLiveAudio.Vad(endpointMs = 64, minSpeechMs = 250)
        short.accept(pcm(5000))
        check("vad.short-speech-discarded", short.accept(pcm(0)) == NovaLiveAudio.VadEvent.SEGMENT_READY && short.lastSegment.isEmpty())

        val cap = NovaLiveAudio.Vad(maxSegmentMs = 192)
        cap.accept(pcm(5000))
        cap.accept(pcm(5000))
        check("vad.cap-flags-continuation", cap.accept(pcm(5000)) == NovaLiveAudio.VadEvent.SEGMENT_READY && cap.lastSegmentContinued)
        check("vad.cap-preserves-segment", cap.lastSegment.size == 3 * 2048)

        val wav = NovaLiveAudio.wavBytes(pcm(1, 8))
        check("wav.riff-header", String(wav.copyOfRange(0, 4)) == "RIFF" && String(wav.copyOfRange(8, 12)) == "WAVE")
        check("wav.data-size", wav.size == 52 && wav[40].toInt() == 8)

        println("LiveVadFixture: $checks checks, $failures failures")
        if (failures > 0) exitProcess(1)
    }
}
