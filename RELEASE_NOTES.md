What's new in 2.00
## Fixed
- The check window opening and closing again and again (with no check box on it): the site was answering "too many requests" (HTTP 429), which the app took for a check. Now:
  - "Too many requests" is waited out (up to 3 short waits) and asked again, with no window.
  - The app spaces its requests to one site (one every 0.35 s) so the site does not say it in the first place.
  - A window only counts as passed by the sign of a real pass (the Cloudflare cookie), or by the normal page showing for 3 seconds; DDoS-Guard's cookie, which every visitor gets, no longer counts by itself.
  - A site that keeps refusing although the window passed gets at most 2 windows in 10 minutes, then the app stops opening them and says so.
- Looking for an AnimePahe dub now asks the site at most twice.
