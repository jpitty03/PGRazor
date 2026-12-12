"""Binary-manifest tests for renaming Niantic's shared-login permission in re-signed builds.

Reuses the synthetic binary manifests in test_axml.py.
"""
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
fixture, chunk, node = test_axml.fixture, test_axml.chunk, test_axml.node

NO_INDEX = 0xffffffff
PROVIDER_AUTHORITY = 'dev.example.test.provider.logincontentprovider'


def with_shared_login(**options):
    """The fixture plus <permission name=LOGIN_PROVIDER/> and a provider protected by it."""
    original = axml.patch_manifest(fixture(**options))
    _, chunks, pool, _, _ = axml._parse(original)
    ns = pool.add(axml.ANDROID_NS)
    permission_tag, provider_tag = pool.add('permission'), pool.add('provider')
    name, attr_permission, authorities = pool.add('name'), pool.add('permission'), pool.add('authorities')
    value = pool.add(axml.SHARED_LOGIN_PERMISSION)
    provider_name, authority = pool.add('dev.example.LoginContentProvider'), pool.add(PROVIDER_AUTHORITY)
    def attr(key, text): return struct.pack('<IIIHBBI', ns, key, text, 8, 0, 3, text)
    declaration = node(0x102, struct.pack('<IIHHHHHH', NO_INDEX, permission_tag, 20, 20, 1, 0, 0, 0)+attr(name, value))
    declaration += node(0x103, struct.pack('<II', NO_INDEX, permission_tag))
    provider = node(0x102, struct.pack('<IIHHHHHH', NO_INDEX, provider_tag, 20, 20, 3, 0, 0, 0)
                    + attr(name, provider_name)+attr(authorities, authority)+attr(attr_permission, value))
    provider += node(0x103, struct.pack('<II', NO_INDEX, provider_tag))
    nodes = [raw for kind, raw in chunks if 0x100 <= kind <= 0x104]
    resource_chunk = next(raw for kind, raw in chunks if kind == 0x180)
    # manifest start, <permission>, application start, <provider>, rest of the application.
    return chunk(3, pool.build()+resource_chunk+nodes[0]+declaration+nodes[1]+provider+b''.join(nodes[2:]))


def permission_values(data):
    _, chunks, pool, _, _ = axml._parse(data)
    declared, required = [], []
    for _, event, tag, attrs, _ in axml._walk(chunks, pool):
        if event != 'start': continue
        if tag == 'permission': declared.append(attrs.get((axml.ANDROID_NS, 'name')))
        if tag == 'provider' and (axml.ANDROID_NS, 'permission') in attrs:
            required.append(attrs[(axml.ANDROID_NS, 'permission')])
    return declared, required


class SharedLoginPermissionManifestTest(unittest.TestCase):
    def test_declaration_and_provider_use_the_pgrazor_name(self):
        renamed = axml.shared_login_permission('dev.example.test')
        self.assertEqual(renamed, 'dev.example.test.pgrazor.permission.LOGIN_PROVIDER')
        for options in ({}, {'utf8': False}, {'styled': True}):
            with self.subTest(options=options):
                before = with_shared_login(**options)
                self.assertEqual(permission_values(before), ([axml.SHARED_LOGIN_PERMISSION], [axml.SHARED_LOGIN_PERMISSION]))
                result = axml.rename_shared_login_permission(before)
                self.assertEqual(permission_values(result), ([renamed], [renamed]))
                old, new = axml.inspect_manifest(before), axml.inspect_manifest(result)
                for key in ('package', 'versionCode', 'versionName', 'minSdkVersion', 'activities'):
                    self.assertEqual(old[key], new[key])
                self.assertEqual([p['authorities'] for p in new['providers']], [p['authorities'] for p in old['providers']])
                self.assertEqual(axml.rename_shared_login_permission(result), result)

    def test_a_manifest_without_it_is_returned_unchanged(self):
        before = axml.patch_manifest(fixture())
        self.assertIs(axml.rename_shared_login_permission(before), before)

    def test_split_manifests_are_rejected(self):
        with self.assertRaises(ValueError):
            axml.rename_shared_login_permission(fixture(split=True))


if __name__ == '__main__':
    unittest.main()
