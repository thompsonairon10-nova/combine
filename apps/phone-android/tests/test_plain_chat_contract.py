"""Source contract checks for the plain-chat replacement of action cards.

The action-card system is removed: no in-chat option/decision/choice
cards, sheets, pull-up overlays, card renderers or obsolete card
classes. Approvals are posted as plain chat messages and answered by
typing Yes / Always / No / Never; STOP withdraws a waiting ask with the
stopped-at-the-gate verdict. Connector setup lives on the connector
settings pages as ordinary rows.
"""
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


def read(name: str) -> str:
    return (SRC / name).read_text()


class PlainChatContract(unittest.TestCase):
    def test_approval_is_plain_chat_with_typed_answers(self):
        gate = read('NovaGate.kt')
        self.assertIn('fun approvalRequestText(', gate)
        self.assertIn('Reply Yes (this time only), Always', gate)
        self.assertIn('Or press STOP to cancel.', gate)
        self.assertIn('fun parseDecision(', gate)
        self.assertIn('"always"', gate)
        self.assertIn('"never"', gate)
        self.assertIn('fun answerFromWords(', gate)
        self.assertIn('announceAsk(ask)', gate)
        self.assertIn('postPlain("note", answerNote(ask, decision))', gate)
        chat = read('NovaChat.kt')
        self.assertIn('NovaGate.answerFromWords(text)', chat)

    def test_stop_withdraws_waiting_asks(self):
        gate = read('NovaGate.kt')
        self.assertIn('fun withdrawAllForStop(): Int', gate)
        self.assertIn('ask.verdict = Verdict.DENY_STOPPED', gate)
        chat = read('NovaChat.kt')
        self.assertGreaterEqual(chat.count('NovaGate.withdrawAllForStop()'), 2)
        self.assertIn('the pending approval request was withdrawn; nothing was approved.', chat)

    def test_waiting_registry_is_requests_not_cards(self):
        self.assertTrue((SRC / 'NovaPendingRequests.kt').exists())
        self.assertIn('object NovaPendingRequests', read('NovaPendingRequests.kt'))
        self.assertIn('NovaPendingRequests.register(', read('NovaGate.kt'))

    def test_no_obsolete_card_classes_remain(self):
        for name in (
            'NovaCardRegistry.kt', 'NovaCards.kt', 'NovaConnectorCard.kt',
            'NovaPendingCard.kt', 'NovaPendingCards.kt', 'NovaPending.kt',
            'NovaJobCards.kt', 'NovaJobCardDoor.kt', 'NovaJobCardParse.java',
            'NovaJobCardView.kt', 'NovaHtmlCard.kt', 'NovaBookCard.kt',
            'NovaCalendarCard.kt', 'NovaLiveDisplayCard.kt',
        ):
            self.assertFalse((SRC / name).exists(), name + ' must be deleted')

    def test_no_dangling_card_wiring_in_sources(self):
        banned = re.compile(
            r'NovaCardRegistry|NovaCards\b|NovaConnectorCard|NovaPendingCards|'
            r'NovaPendingCard\b|NovaJobCard|NovaHtmlCard|NovaBookCard\b|'
            r'NovaCalendarCard|NovaLiveDisplayCard|actionSheetOverlay|'
            r'addOptionsRow|sheetActionFor|decisionActionCompleted|'
            r'\bsplitOptions\b|\bchooseOption\b|dismissDecisionAction|'
            r'dismissSecureCard|OPTIONS_PROMPT|linksCardJson|installCardJson'
        )
        hits = []
        for p in sorted(SRC.glob('*.kt')) + sorted(SRC.glob('*.java')):
            for i, line in enumerate(p.read_text().splitlines(), 1):
                if banned.search(line):
                    hits.append(f'{p.name}:{i}: {line.strip()[:120]}')
        self.assertEqual(hits, [])

    def test_choice_markup_is_only_stripped_for_legacy_messages(self):
        for p in sorted(SRC.glob('*.kt')) + sorted(SRC.glob('*.java')):
            if p.name == 'NovaGeneratedDocumentCatalog.kt':
                continue  # generated snapshot of historical documents
            text = p.read_text()
            if '[[options:' in text:
                self.assertEqual(p.name, 'NovaChat.kt', p.name)

    def test_secure_entry_and_preview_and_settings_rows_preserved(self):
        self.assertTrue((SRC / 'NovaSecureEntry.kt').exists())
        self.assertIn('NovaSecureEntry.view(this, tab)', read('NovaMainActivity.kt'))
        self.assertTrue((SRC / 'NovaHtmlPreview.kt').exists())
        self.assertIn('NovaHtmlPreview.open(this, m)', read('NovaMainActivity.kt'))
        github = read('NovaSettingsGithub.kt')
        self.assertIn('connectWithPat(', github)
        self.assertIn('patInput', github)
        plaid = read('NovaSettingsPlaid.kt')
        self.assertIn('connectWithCreds(', plaid)
        self.assertIn('clientIdInput', plaid)
        self.assertTrue((SRC / 'NovaLiveDisplayPanel.kt').exists())
        self.assertIn('NovaLiveDisplayPanel.view(act)', read('NovaScreens.kt'))
        self.assertNotIn('Open Live view', read('NovaSettings.kt'))
        self.assertNotIn('Share screen with paired computer', read('NovaLiveDisplayPanel.kt'))
        self.assertNotIn('Start sharing', read('NovaLiveDisplayPanel.kt'))
        self.assertNotIn('Live phone display', read('NovaScreens.kt'))

    def test_list_model_drops_card_items(self):
        model = read('NovaChatListModel.kt')
        for kind in ('ASK', 'SIZE', 'DEVICEPROOF'):
            self.assertNotIn('Kind.' + kind, model)
        for field in ('askIds', 'sizeCardKey', 'deviceProofKey'):
            self.assertNotIn(field, model)


if __name__ == '__main__':
    unittest.main()
