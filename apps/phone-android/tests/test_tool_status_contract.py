"""Source contract checks for structured tool-result status (run_command).

The PC's run_command/debug_run/verify results carry a structured JSON state
(status: RUNNING/SUCCESS/FAILED/TIMEOUT/CANCELLED/UNKNOWN, exitCode, …).
NovaPhone reads that state FIRST: success/failure comes from the process
outcome, never from words inside stdout (an individual TAP "ok 9" line or a
"failed:" inside output must not decide it). Plain-text phone tool results
keep the existing wording checks; RUNNING/CANCELLED are neutral.

This matches the installed NovaPhone APK 342 classifier behaviour for plain
results (verified against the decompiled vc342 classes) and extends it with
the structured state the PC now emits.
"""
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
_SRC_CANDIDATES = [
    HERE.parent / 'project/src/com/nova/agent',
    HERE.parent / 'src/com/nova/agent',
    HERE.parent / 'apps/phone-android/src/com/nova/agent',
]
SRC = next((p for p in _SRC_CANDIDATES if p.exists()), _SRC_CANDIDATES[0])


def read(name: str) -> str:
    return (SRC / name).read_text()


class ToolStatusContract(unittest.TestCase):
    def test_status_reader_exists(self):
        status = read('NovaToolStatus.kt')
        self.assertIn('object NovaToolStatus', status)
        for state in ('RUNNING', 'SUCCESS', 'FAILED', 'TIMEOUT', 'CANCELLED', 'UNKNOWN'):
            self.assertIn(state, status)
        self.assertIn('fun read(resultText: String): Reading?', status)
        self.assertIn('fun isNeutral(resultText: String): Boolean', status)

    def test_harness_reads_structured_status_before_text_heuristics(self):
        harness = read('NovaLoopHarness.kt')
        fk = harness[harness.index('fun failureKind(resultText: String): String'):]
        fk = fk[:fk.index('fun isRefusal')]
        # structured read happens first — before any text-based pattern check
        self.assertLess(fk.index('NovaToolStatus.read(resultText)'), fk.index('NovaTurnWall.kindFor(resultText)'))
        self.assertIn('NovaToolStatus.State.SUCCESS -> ""', fk)
        self.assertIn('NovaToolStatus.State.TIMEOUT ->', fk)
        self.assertIn('NovaToolStatus.State.FAILED ->', fk)
        # RUNNING and CANCELLED are neutral refusals for the harness
        refusal = harness[harness.index('fun isRefusal'):]
        refusal = refusal[:refusal.index('fun normalizeData')]
        self.assertIn('NovaToolStatus.isNeutral(resultText)', refusal)

    def test_outcome_classifiers_prefer_structured_status(self):
        loop = read('NovaLoop.kt')
        ok = loop[loop.index('fun outcomeOk(resultText: String): Boolean'):]
        ok = ok[:ok.index('\n    }')]
        self.assertIn('NovaToolStatus.read(resultText)', ok)
        self.assertIn('it.state == NovaToolStatus.State.SUCCESS', ok)
        wiring = read('NovaEngineWiring.kt')
        wok = wiring[wiring.index('fun outcomeOk(resultText: String): Boolean'):]
        wok = wok[:wok.index('\n    }')]
        self.assertIn('NovaToolStatus.read(resultText)', wok)
        self.assertIn('it.state == NovaToolStatus.State.SUCCESS', wok)


if __name__ == '__main__':
    unittest.main()
