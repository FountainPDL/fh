What's new in 2.02
## Changed
- The site check is completely new. The old check window, its cookie copying and its repeat logic are deleted.
- New logic: once a site is known to be protected, every request to it is made by a real page of that site running in a hidden browser, so the site sees a normal visitor. There is no second client that can be refused after a pass.
- The window opens only when the site really asks for a person (a box to tap) or an automatic check drags on. It closes only after a real request has come back successfully, so it cannot open and close in a loop. If you cancel or it fails, that site is paused for a short while instead of reopening.
- New window: dark full screen with three steps (Load, Check, Verify), live status, a progress bar, the page in a rounded card, Reload and Cancel buttons, and a "Verified" confirmation before it closes.
- AnimePahe mirror hops are followed inside the same page.
- The "Site check window" switch in Settings still turns it off.
