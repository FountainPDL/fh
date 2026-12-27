What's new in 2.01
## Changed
- The site check is back to how it was first built (the version without the loops). Removed: the background-browser relay, the locked window with its blocked-redirect message, the mirror rewrite, the 2-windows-in-10-minutes limit. The "Site check window" switch in Settings still turns it off.
- Kept (they are not part of the check): "too many requests" (429) is waited out instead of opening the check, and requests to one site are spaced 0.35 s apart.
