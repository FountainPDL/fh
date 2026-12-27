What's new in 2.07
## Fixed
- Check cookies and "passed" marks are wiped every time the app starts, so closing it from recent apps starts clean.
- Check loop (tap the box, it reloads, the box comes back): the check browser no longer changes its identity string. A changed one does not match the browser's other headers, which makes the site distrust the pass and ask again.
