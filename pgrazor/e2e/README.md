# End-to-end tests

These tests drive the preview APK on an emulator or a phone (Android 13 or newer). They tap real buttons and read the screen.

```text
python -B pgrazor/build.py
python -B pgrazor/e2e/run.py --serial 127.0.0.1:16448 --install
python -B pgrazor/e2e/run.py --serial 127.0.0.1:16448 tour filters   # only matching tests
```

- Each test clears the data of `dev.pgrazor.preview`. The run first sends the open app to the background, so no tap lands in a running game.
- `device.py` holds the adb commands, `case.py` the test base class, `e2e_*.py` the tests.
- The app describes its front window itself (`PreviewScreen.java`), because `uiautomator` waits for a screen that does not change. Only the preview answers, and only to adb.
- A failed test saves a screenshot in `pgrazor/build/e2e`.
- The preview has no game. `PreviewGame.java` answers a few commands instead (Pokémon list, rename, tags, PvP ranks) from `files/preview-storage.json`, plays running tasks from `files/preview-task.json` and the steps of the daily plan from `files/preview-plan.json`, and medals and Pokédex from `files/preview-progress.json`. A test writes these files before it starts the app. The tests check the screens, saved settings and run logic, not the native gameplay code.
- `tools/check.py` does not run them, because they need a device.
