# terminal/inbox

Put a Terminal text here as a file ending in `.txt` (A does this for you). The workflow "Terminal and build"
patches the newest zip of the same family in `sources/`, saves the new zip there, puts it into the release and
starts the build. The text file is removed afterwards; a refused text is renamed to `.rejected` and the run fails.

Optional lines before `ZIPTERMINAL 2`: `RELEASE gv`, `ASSET name.zip`, `WORKFLOW gesturevolume.yml`,
`SOURCE name.zip`, `KEEP 3`, `BUILD off`.

The blocks of a text (`@@FILE`, `@@EDIT`, `@@DELETE`, `@@MOVE old new`) run one after another in the order written,
each on the project as the one before left it, as one transaction: a path may come back as often as needed
(`@@DELETE` then `@@FILE` recreates the file, `@@FILE` then `@@EDIT` edits the new text), and if any block fails
nothing is saved.
