What's new in 2.14
## Site check (based on research into why Cloudflare's check fails inside app browsers)
- The check browser no longer sends the "X-Requested-With: <app name>" header that Android's embedded browser adds to every request. Cloudflare's check (Turnstile) is known to fail whenever that header is present.
- The app no longer injects script into the page while the check runs; it reads the page's title, address and progress from the browser itself. Script is only used after the check has passed, to make the real request.
- Kept from 2.13: the browser identifies as Chrome consistently (identity string, client hints, window.chrome).
