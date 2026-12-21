"""Source contract checks for the JARVIS / God's Eye View integration.

Phone side: the full-screen NovaJarvisActivity (WebView hosting the managed
MIT God's Eye View engine in embed mode + native HUD with layers, simulated
visual modes, cockpit, briefings, voice commands/settings), the existing
Nova-Powers auth reuse (no new pairing), and Nova's `jarvis` tool / chat door.
"""
import json
import re
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
_SRC_CANDIDATES = [
    HERE.parent / 'project/src/com/nova/agent',
    HERE.parent / 'src/com/nova/agent',
    HERE.parent / 'apps/phone-android/src/com/nova/agent',
]
SRC = next((p for p in _SRC_CANDIDATES if p.exists()), _SRC_CANDIDATES[0])
PROJ = SRC.parents[3]


def read(name: str) -> str:
    return (SRC / name).read_text()


class JarvisPhoneContract(unittest.TestCase):
    def test_dedicated_full_screen_activity_uses_existing_auth(self):
        manifest = (PROJ / 'AndroidManifest.xml').read_text()
        self.assertIn('android:name=".NovaJarvisActivity"', manifest)
        block = manifest.split('android:name=".NovaJarvisActivity"', 1)[1].split('</activity>', 1)[0]
        self.assertIn('android:exported="false"', block)
        act = read('NovaJarvisActivity.kt')
        self.assertIn('embed = true', act)
        self.assertIn('"gev:view"', act)
        self.assertIn("window.postMessage", act)
        self.assertIn('NovaJarvis.pageUrl(', act)
        self.assertIn('WebView', act)
        self.assertIn("class NovaJarvisActivity : Activity()", act)
        client = read('NovaJarvis.kt')
        self.assertIn('SESSION_PATH = "/jarvis/session"', client)
        self.assertIn('NovaMcp.BAKED_SISTER_URL', client)
        self.assertIn('NovaMcp.BAKED_SISTER_TOKEN', client)
        self.assertIn('X-Nova-Jarvis-Session', client)
        self.assertNotIn('pairing', client.lower().replace('no new pairing', ''))

    def test_globe_layers_modes_cockpit_and_simulation_labels(self):
        act = read('NovaJarvisActivity.kt')
        code = act + read('NovaJarvis.kt')
        for layer in ('flights', 'satellites', 'earthquakes', 'weather-radar', 'weather-cyclones', 'news', 'fire-perimeters', 'recent-imagery'):
            self.assertIn(layer, code)
        for style in ('"surveillance"', '"thermal"', '"noir"', '"normal"'):
            self.assertIn(style, act)
        self.assertIn('SIMULATION: NIGHT VISION (NVG)', act)
        self.assertIn('SIMULATION: THERMAL (FLIR)', act)
        self.assertIn('toggleCockpit', act)
        self.assertIn('simulated cockpit', act.lower())
        self.assertIn('esri-imagery', act)
        self.assertIn('requestBrief', act)
        self.assertIn('LIVE INTELLIGENCE BRIEF', act)

    def test_no_action_cards_in_jarvis(self):
        for name in ('NovaJarvis.kt', 'NovaJarvisActivity.kt', 'NovaJarvisSettings.kt', 'NovaJarvisVoice.kt'):
            text = read(name)
            for banned in ('NovaCards', 'NovaCardRegistry', 'ActionCard'):
                self.assertNotIn(banned, text, name + ': ' + banned)

    def test_elevenlabs_jarvis_voice_is_separate_and_reuses_existing_road(self):
        voice = read('NovaJarvisVoice.kt')
        self.assertIn('const val KEY = "jarvisVoiceId"', voice)
        self.assertIn('NovaElevenLabs.VOICE_ID_KEY', voice)  # read-only fallback to Nova's voice
        self.assertNotIn('put(NovaElevenLabs.VOICE_ID_KEY', voice)
        self.assertIn('NovaVoiceStack.speakInVoice', voice)
        self.assertIn('NovaVoiceStack.stopPlayback', voice)
        self.assertIn('fun speakStreaming', voice)
        self.assertIn('fun preview', voice)
        self.assertIn('fun stop()', voice)
        self.assertNotIn('api.elevenlabs.io', voice)
        self.assertNotIn('credits', voice.lower().replace('credits are never purchased', '').replace('no credits', ''))
        settings = read('NovaJarvisSettings.kt')
        self.assertIn('buildVoiceSection', settings)
        self.assertIn('Existing ElevenLabs Voice ID', settings)
        self.assertIn('NovaJarvisVoice.setVoiceId', settings)
        self.assertIn('Sample', settings)
        self.assertIn("Nova's own voice (unchanged)", settings)

    def test_voice_commands_briefings_and_interruption(self):
        act = read('NovaJarvisActivity.kt')
        self.assertIn('SpeechRecognizer', act)
        self.assertIn('RecognizerIntent.ACTION_RECOGNIZE_SPEECH', act)
        self.assertIn('RECORD_AUDIO', act)
        self.assertIn('NovaJarvisVoice.speakStreaming', act)
        self.assertIn('NovaJarvisVoice.stop()', act)
        self.assertIn('handleTranscript', act)
        self.assertIn('NovaJarvis.command(text, ctx, "voice")', act)

    def test_nova_tool_and_chat_door(self):
        brains = read('NovaBrains.kt')
        names = re.search(r'val ALL_TOOL_NAMES: List<String> = listOf\((.*?)\n    \)', brains, re.S)
        self.assertIsNotNone(names)
        self.assertIn('"jarvis"', names.group(1))
        self.assertIn('"jarvis" -> NovaJarvis.toolOaJarvis()', brains)
        self.assertIn('"jarvis" -> NovaJarvis.toolGJarvis()', brains)
        self.assertIn('"jarvis" -> {', read('NovaChat.kt'))
        self.assertIn('NovaJarvis.runTool(args)', read('NovaChat.kt'))
        doors = read('NovaChatDoors.kt')
        self.assertIn('NovaJarvisActivity::class.java', doors)
        self.assertIn("low in setOf(\"jarvis\"", doors)
        settings = read('NovaSettings.kt')
        self.assertIn('Category("jarvis"', settings)
        self.assertIn('"jarvis" -> NovaJarvisSettings.page(act, inner, refresh)', settings)
        self.assertIn('"jarvis" -> "JARVIS"', settings)


if __name__ == '__main__':
    unittest.main()
