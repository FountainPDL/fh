What's new in 2.06
## Fixed
- Site check: the log showed it waiting 4 minutes with the window never opening (the hidden page was never drawn, so it never finished). The window now opens after 8 seconds whatever state the page is in, so the page is drawn and the check can finish.
