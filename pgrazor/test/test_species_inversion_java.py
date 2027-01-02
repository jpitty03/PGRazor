"""Species picker Invert shown semantics."""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class SpeciesInversionJavaTests(unittest.TestCase):
    def test_inversion_contract(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-inversion-') as work:
            sources = [ROOT/'src/dev/pgrazor/SpeciesInversion.java', ROOT/'test/SpeciesInversionTest.java',
                       ROOT/'src/dev/pgrazor/AutoRocketPreferences.java', ROOT/'src/dev/pgrazor/AutoRaidPreferences.java',
                       ROOT/'src/dev/pgrazor/PokemonTypes.java']
            result = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', work, *map(str, sources)],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout+result.stderr)
            result = subprocess.run([str(runtime), '-cp', work, 'dev.pgrazor.SpeciesInversionTest'],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout+result.stderr)

    def test_every_filter_refuses_an_inversion_to_empty(self):
        """A picker that says "(no selection)" means every species, so it must open as a filter."""
        source = lambda name: (ROOT/'src/dev/pgrazor'/name).read_text(encoding='utf-8')
        settings = dict(re.findall(r'\b([A-Z_]+)\((true|false)\)', source('SpeciesPickerDraft.java')))
        checked = set()
        for path in sorted((ROOT/'src/dev/pgrazor').glob('*.java')):
            if path.name == 'PokemonSpeciesDialog.java':
                continue
            text = path.read_text(encoding='utf-8')
            for call in re.finditer(r'PokemonSpeciesDialog\.(show\w*)\(|editors\.bind(?:Edits)?\(SpeciesPickerDraft\.Setting\.(\w+)', text):
                depth, end = 0, text.index('(', call.start())
                while True:
                    depth += {'(': 1, ')': -1}.get(text[end], 0)
                    end += 1
                    if depth == 0:
                        break
                arguments = text[call.start():end]
                is_filter = '(no selection)"' in arguments
                opens_as_filter = settings[call[2]] == 'true' if call[2] else call[1] != 'show'
                with self.subTest(file=path.name, picker=call[2] or call[1]):
                    self.assertEqual(is_filter, opens_as_filter)
                checked.add((path.name, call[2] or call[1]))
        self.assertIn(('AutoRocketDialog.java', 'showFilter'), checked)
        self.assertEqual(set(settings), {name for _, name in checked if name in settings})


if __name__ == '__main__':
    unittest.main()
