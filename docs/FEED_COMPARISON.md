# Compare loaded feed results

In the **PoGoCoordinates** feed, turn on **Two-pane preview** and
choose **Compare loaded results**. The preview is off by default and appears
only when results are loaded and the window is at least 600 dp wide.
The original single list remains available.

The comparison takes a snapshot of the visible names and shows it in feed
order and alphabetical order. It does not request new data, change filters,
or provide row actions. Reopen the comparison to use newly loaded results.

Run the device-free snapshot test from the repository root with a JDK:

```sh
python -B -m unittest discover -s pgrazor/test -p test_feed_panes_java.py
```
