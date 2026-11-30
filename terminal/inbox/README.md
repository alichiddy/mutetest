# terminal/inbox

Put a Terminal text here as a file ending in `.txt` (A does this for you). The workflow "Terminal and build"
patches the newest zip of the same family in `sources/` with the same rules as the Terminal tab of A (blocks FILE,
EDIT, DELETE, MOVE run in the order written, as one transaction), saves the new zip there, puts it into the release
and starts the build. The text file is removed afterwards. A refused text is renamed to `.rejected` and the run fails;
a text that changes nothing is a quiet no-op (no new zip, no build).

Optional lines before `ZIPTERMINAL 2`: `RELEASE gv`, `ASSET name.zip`, `WORKFLOW gesturevolume.yml`,
`SOURCE name.zip` (patch exactly this zip of `sources/`), `KEEP 3`, `BUILD off`.

If `sources/` holds a newer zip with a similar name but another ending (for example GestureVolumeB455_Merge.zip next
to GestureVolumeB448.zip), the run stops and says so: give NAME the same ending (NAME GestureVolumeB456_Merge.zip)
or add a SOURCE line.
