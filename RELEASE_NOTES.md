What's new in 2.09
## Fixed
- Site check: each AnimePahe address (.pw, .com, .si …) now has its own check, page and "passed" mark. Before, one address that could not pass held up all the others, so no other address was ever tried.
- A check that does not finish within 90 seconds now fails that address (instead of waiting 4 minutes) so the next address is tried. Pressing Cancel still pauses the whole site for a minute so windows do not keep reopening.
