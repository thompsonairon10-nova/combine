"""Verify the bundled Power-10 skills and their runtime references."""
import json
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


class Power10Tests(unittest.TestCase):
    def test_nova_skill_is_indexed(self):
        assets = ROOT / "apps/phone-android/assets"
        index = json.loads((assets / "nova-skills-index.json").read_text())
        entry = next(s for s in index["skills"] if s["name"] == "youtube-powerful-10")
        self.assertEqual(index["count"], len(index["skills"]))
        skill = (assets / entry["repoPath"] / "SKILL.md").read_text()
        for number in range(1, 11):
            self.assertIn(f"{number}. **", skill)

    def test_runtime_references_and_sources(self):
        nova = (ROOT / "apps/phone-android/src/com/nova/agent/NovaSkillShelf.kt").read_text()
        powers = (ROOT / "apps/powers-pc/cli/nova-powers.mjs").read_text()
        for source in (nova, powers):
            self.assertIn("youtube-powerful-10", source)
        skill = (ROOT / "apps/powers-pc/cli/skills/youtube-powerful-10.md").read_text()
        for number in range(1, 11):
            self.assertIn(f"**{number}.", skill)
        notes = (ROOT / "docs/readmes/YOUTUBE-POWERFUL-10.md").read_text()
        self.assertIn("youtube.com/watch?", notes)


if __name__ == "__main__":
    unittest.main()
