from pathlib import Path
import unittest

HERE = Path(__file__).resolve().parent
_CANDIDATES = [
    HERE.parent / 'project/src/com/nova/agent',
    HERE.parent / 'src/com/nova/agent',
    HERE.parent / 'apps/phone-android/src/com/nova/agent',
]
SRC = next((p for p in _CANDIDATES if p.exists()), _CANDIDATES[0])


class Phase2StabilityContract(unittest.TestCase):
    """Source contracts for the Phase-2 stability fixes (canonical nova and combine phone copy)."""

    def read(self, name):
        return (SRC / name).read_text()

    def test_composer_stop_reaches_delegated_runs_and_automation(self):
        chat = self.read('NovaChat.kt')
        sub = self.read('NovaSubAgents.kt')
        # owner STOP stops this chat's sub-agent/workflow runs (and only this chat's)
        self.assertIn('NovaSubAgents.Registry.requestStopChat(NovaStore.store().optString("activeChatId", ""))', chat)
        self.assertIn('fun requestStopChat(chatId: String): Int', sub)
        self.assertIn('if (r.state == State.RUNNING && r.chatId == chatId && !r.stopRequested)', sub)
        # runs carry their chat and the owning turn's stop flag
        self.assertIn('run.chatId = ctx.chatId', chat)
        self.assertIn('run.stopPredicate = { ctx.stopRequested }', chat)
        self.assertIn('stopPredicate?.invoke() == true', sub)
        # STOP still fans out to the automation registry (screen control / recovery roads)
        self.assertIn('NovaAutoRun.stopAllUnsettled()', chat)

    def test_pause_gate_cannot_sleep_forever_and_focus_listener_is_released(self):
        wb = self.read('NovaWorkBoard.kt')
        self.assertIn('while (ctx.turnId in paused && !ctx.isStopRequested() && !ctx.stale()) {', wb)
        self.assertIn('removeOnWindowFocusChangeListener(focusListener)', wb)
        # every worker/clock is shut down when the board is dismissed
        dismiss = wb.split('dialog.setOnDismissListener', 1)[1].split('\n', 1)[0]
        for call in ['stopFeed()', 'endTalk()', 'videoWorker.shutdownNow()', 'conversation.shutdownNow()',
                     'endWatch()', 'worker.shutdownNow()', 'stopListening()', 'body.removeCallbacks(refresh)', 'resume()']:
            self.assertIn(call, dismiss)

    def test_durable_jobs_reconcile_on_start_without_replay(self):
        jobs = self.read('NovaJobs.kt')
        main = self.read('NovaMainActivity.kt')
        self.assertIn('fun reconcileOnStart(): ReconcileReport', jobs)
        self.assertIn('job.put("state", JobState.INTERRUPTED.name)', jobs)
        self.assertIn('never auto-replay', jobs.replace('NEVER auto-replay', 'never auto-replay').replace('never\n     * replayed', 'never auto-replay'))
        self.assertIn('NovaJobs.reconcileOnStart()', main)
        # pending orders may be superseded by a new owner ORDER (task switch)
        chat = self.read('NovaChat.kt')
        self.assertIn('t.supersededBySwitch = true', chat)
        self.assertIn('t.stopRequested = true', chat)


if __name__ == '__main__':
    unittest.main()
