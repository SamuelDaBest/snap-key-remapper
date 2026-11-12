# Changelog

## 1.1

- Fixed occasional misread presses: a hold could come out as a tap, and a single tap could come out as a double click. The key's contact can chatter for a few milliseconds when pressed or released, and that chatter is now ignored.
- Holds and clicks are now timed from when the key actually moved, and the phone stays awake while a press is being recognized, so presses with the screen off are read correctly too.
- Your settings survive reinstalling the app.
- The phone keeps a short log of key presses (`/data/local/tmp/snapremap/events.log`) to help track down any remaining glitches.

## 1.0

- First version: separate click, double-click and hold actions for the Snap Key on ColorOS, through Shizuku.
