"""Message selection wiring. Touch behavior needs a device test."""
import unittest
from pathlib import Path

SOURCE = (Path(__file__).resolve().parents[1] /
          "src/com/nova/agent/NovaMainActivity.kt").read_text()


class SelectionContract(unittest.TestCase):
    def test_word_selection_not_intercepted(self):
        self.assertIn('tv.setTextIsSelectable(true)', SOURCE)
        for body in ('hisBody', 'herBody', 'sisBody', 'note'):
            self.assertNotIn(body + '.setOnLongClickListener', SOURCE)
            self.assertIn('messageSelection(' + body + ', m,', SOURCE)

    def test_system_copy_and_handles(self):
        actions = SOURCE.split('private fun messageSelection(')[1].split('private fun showMessageEmoji(')[0]
        self.assertIn('customSelectionActionModeCallback', actions)
        self.assertIn('else -> return false', actions)
        self.assertNotIn('menu.clear()', actions)
        self.assertIn('"Copy message"', actions)
        self.assertIn('Emoji"', actions)

    def test_links_keep_selectable_movement(self):
        body = SOURCE.split('private fun selectableBody(')[1].split('return tv\n    }')[0]
        self.assertIn('activateChatLinks', body)
        self.assertIn('chatLinkSpan(', body)
        self.assertNotIn('LinkMovementMethod.getInstance()', body)

    def test_reaction_targets_original_message(self):
        self.assertIn('val id = message.optString("id")', SOURCE)
        self.assertIn('!body.isAttachedToWindow || !NovaChat.setReaction(id, emoji)', SOURCE)
        self.assertIn('react(if (emoji == current) null else emoji)', SOURCE)
        self.assertIn('wrap.addView(reactionBadge(it))', SOURCE)


if __name__ == '__main__':
    unittest.main()
