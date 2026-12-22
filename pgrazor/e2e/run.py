"""Runs the end-to-end tests on an emulator. They clear the data of the preview app, never of the game.

    python -B pgrazor/e2e/run.py --serial 127.0.0.1:16448 [--install] [name ...]
"""
import argparse
import os
from pathlib import Path
import sys
import unittest

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from device import Device


def main():
    options = argparse.ArgumentParser(description=__doc__)
    options.add_argument('--serial', required=True)
    options.add_argument('--install', action='store_true', help='install build/pgrazor-preview.apk first')
    options.add_argument('names', nargs='*', help='parts of test names, such as tour')
    args = options.parse_args()
    os.environ['PGRAZOR_E2E_SERIAL'] = args.serial
    if args.install:
        Device(args.serial).adb('install', '-r', str(HERE.parent / 'build/pgrazor-preview.apk'), timeout=180)
    loader = unittest.TestLoader()
    if args.names:
        loader.testNamePatterns = [f'*{name}*' for name in args.names]
    done = unittest.TextTestRunner(verbosity=2).run(loader.discover(str(HERE), pattern='e2e_*.py'))
    sys.exit(0 if done.wasSuccessful() else 1)


if __name__ == '__main__':
    main()
