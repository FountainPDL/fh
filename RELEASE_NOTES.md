What's new in 2.08
## Fixed
- Check loop seen in the video ("Performing security verification" → "Verifying…" → "Stuck looping?"): the app did not recognise that wording as a check, treated the page as finished, asked the site again, was refused and reloaded the page, over and over. It now knows the wording.
- The check browser is now a plain one like the first working version: no script bridge added to the page, no custom clients, default identity. Answers are read back by polling instead.
- A check that began out of sight is restarted in view when the window opens.
