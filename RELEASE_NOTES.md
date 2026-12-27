What's new in 2.03
## Fixed
- The site check now starts. Before, it only reacted to a refused answer in one exact form. Now it also starts when a site answers with a small "Redirecting / Just a moment / checking your browser" page (the case AnimePahe gives), and for any 403/503 the app cannot read.
- Each start, window open and failure is written to the error log under "=== SITE GATE ===", so a failing site can be read from the log.
