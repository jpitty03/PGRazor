"""Check the public, release-tagged support corpus without bot dependencies."""
import json
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2] / "docs" / "knowledge"


class SupportKnowledgeTest(unittest.TestCase):
    def test_manifest_and_guide_structure(self):
        manifest = json.loads((ROOT / "manifest.json").read_bytes())
        self.assertEqual(manifest["version"], 1)
        guides = manifest["guides"]
        self.assertEqual(sorted(set(guides)), guides)
        actual = sorted(p.relative_to(ROOT).as_posix() for p in ROOT.rglob("*.md")
                        if p.name != "README.md")
        self.assertEqual(actual, guides)
        self.assertTrue(guides)
        index = (ROOT / "README.md").read_text(encoding="utf-8")
        for name in guides:
            with self.subTest(name=name):
                self.assertRegex(name, r"^(?:[a-z0-9-]+/)*[a-z0-9-]+\.md$")
                self.assertIn(f"]({name})", index)
                text = (ROOT / name).read_text(encoding="utf-8")
                self.assertEqual(len(re.findall(r"^# ", text, re.M)), 1)
                self.assertTrue(text.startswith("# "))
                sections = re.split(r"^## +(.+)$", text, flags=re.M)
                self.assertGreaterEqual(len(sections), 3)
                for body in sections[2::2]:
                    self.assertTrue(body.strip())
                    self.assertLessEqual(len(body), 1400)

    def test_faq(self):
        cards = json.loads((ROOT / "faq.json").read_bytes())
        self.assertTrue(cards)
        self.assertEqual(len(cards), len({card["id"] for card in cards}))
        self.assertEqual(len(cards), len({card["question"] for card in cards}))
        for card in cards:
            with self.subTest(topic=card["id"]):
                self.assertEqual(set(card), {"id", "question", "keywords", "answer"})
                self.assertRegex(card["id"], r"^[a-z0-9-]+$")
                self.assertTrue(card["keywords"])
                self.assertIsInstance(card["keywords"], list)
                self.assertTrue(all(x.strip() for x in [card["question"], card["answer"], *card["keywords"]]))
                self.assertLessEqual(len(card["question"]), 100)
                self.assertLessEqual(len(card["answer"]), 1400)

    def test_no_internal_references(self):
        for p in ROOT.rglob("*"):
            if p.is_file():
                self.assertNotRegex(p.read_text(encoding="utf-8"),
                                    r"(?i)discord(?:app)?\.com/(?:channels|attachments)/|"
                                    r"\.artifacts[/\\]|[A-Z]:\\Users\\|<@!?[0-9]+>|"
                                    r"(?:DISCORD_BOT_TOKEN|CLOUDFLARE_API_TOKEN)\s*=")
