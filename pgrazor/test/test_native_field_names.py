"""A game update renames obfuscated fields; two fields of one class must not end up with the same name."""
from pathlib import Path
import re
import unittest

NATIVE = Path(__file__).resolve().parents[1] / 'native'
FIELD = re.compile(r'require_map_field\(\s*(\w+)\s*,\s*"([^"]+)"\s*,\s*(?:"[^"]+"|nullptr)\s*,\s*(0x[0-9a-fA-F]+)\s*\)')
CLASSES = {'app_k': 'approach_k'}  # the same class under another local name


def conflicts(folder):
    """Obfuscated fields that are read at more than one offset, and how many were looked at."""
    seen, wrong, checked = {}, [], 0
    for path in sorted(folder.glob('auto_raid*.inc')):
        for klass, name, offset in FIELD.findall(path.read_text(encoding='utf-8')):
            if not re.fullmatch('[a-z]{4}', name):
                continue
            checked += 1
            key = (CLASSES.get(klass, klass), name)
            if seen.setdefault(key, int(offset, 16)) != int(offset, 16):
                wrong.append(key)
    return wrong, checked


class NativeFieldNames(unittest.TestCase):
    def test_one_offset_per_field(self):
        """v0.3.19 read RaidApproachUIController.emqb as both the item bag and the entry cost service."""
        wrong, checked = conflicts(NATIVE)
        self.assertEqual(wrong, [])
        self.assertGreater(checked, 30)


if __name__ == '__main__':
    unittest.main()
