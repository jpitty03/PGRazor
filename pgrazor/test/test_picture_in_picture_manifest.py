"""Binary-manifest tests for android:supportsPictureInPicture on the game's main activity."""
import importlib.util
from pathlib import Path
import struct
import unittest

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('pgrazor_axml', ROOT / 'axml.py')
axml = importlib.util.module_from_spec(spec)
spec.loader.exec_module(axml)

test_spec = importlib.util.spec_from_file_location('pgrazor_test_axml', Path(__file__).resolve().parent / 'test_axml.py')
test_axml = importlib.util.module_from_spec(test_spec)
test_spec.loader.exec_module(test_axml)

SUFFIX = '.AccountRestartActivity'


def base():
    # The restart activity stands in for the game's main activity: name, exported and process attributes.
    return axml.add_account_restart_activity(axml.patch_manifest(test_axml.fixture()))


def target(data):
    _, chunks, pool, _, resources = axml._parse(data)
    for index, event, name, attrs, _ in axml._walk(chunks, pool):
        if event == 'start' and name == 'activity' and str(attrs.get((axml.ANDROID_NS, 'name'))).endswith(SUFFIX):
            raw = chunks[index][1]
            header = struct.unpack_from('<H', raw, 2)[0]
            start, size, count = struct.unpack_from('<HHH', raw, header+8)
            ids = [resources[struct.unpack_from('<I', raw, header+start+n*size+4)[0]] for n in range(count)]
            return attrs, ids
    raise AssertionError('activity not found')


class PictureInPictureManifestTests(unittest.TestCase):
    def test_adds_the_attribute_in_resource_order(self):
        before, _ = target(base())
        patched = axml.add_picture_in_picture(base(), SUFFIX)
        after, ids = target(patched)
        self.assertIs(after[(axml.ANDROID_NS, axml.PIP_ATTR)], True)
        self.assertEqual({k: v for k, v in after.items() if k[1] != axml.PIP_ATTR}, before)
        self.assertEqual(ids, sorted(ids))
        self.assertIn(axml.PIP_ATTR_ID, ids)
        self.assertEqual(axml.inspect_manifest(patched)['activities'], axml.inspect_manifest(base())['activities'])

    def test_is_unchanged_when_already_declared(self):
        once = axml.add_picture_in_picture(base(), SUFFIX)
        self.assertEqual(axml.add_picture_in_picture(once, SUFFIX), once)

    def test_is_unchanged_without_the_main_activity(self):
        self.assertEqual(axml.add_picture_in_picture(base()), base())


if __name__ == '__main__':
    unittest.main()
