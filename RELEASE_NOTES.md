What's new in 2.15
## Fixed
- Check window flashing shut / never really opening (log: "window opened" then "Cancelled"): a new window started on the leftover "closed" state of an earlier one, closed itself at once, and that counted as you cancelling. A new window now always starts on "waiting", and the window closing by itself no longer counts as a cancel; only the Cancel button or Back does.
