What's new in 2.13
## Site check
- The check browser now identifies itself as Chrome in every way a site can see (identity string, the "client hints" brand list, and the window.chrome object that real Chrome has). Cloudflare handles an app's embedded browser differently from Chrome, and its check kept saying "Verifying…" forever; this is the attempt to make it pass like Chrome does.
