What's new in 2.10
## Site check
- The window now stays open for a slow check (up to 4 minutes) instead of giving up after 90 seconds, so a late pass closes it by itself and the request goes through.
- New "Other address" button: leaves the stuck address only, so the next AnimePahe address is tried. Cancel still pauses the whole site.
- The check page is polled more gently while the window is open, so Reload / Other address / Cancel respond.
## Downloads
- A dub is no longer taken from another site on its own for downloads. If the current source has no dub the Dubbed choice stays greyed and names the sources that do have it.
- Selecting several episodes now asks Subbed or Dubbed first (greyed when none of them has it; episodes without it are left out), then the quality.
- Tapping the downloaded tick on an episode asks whether to delete that download.
## About
- All three buttons now share the same pill shape and spacing.
