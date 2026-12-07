# Changelog

## 1.3

- "Take a screenshot" now works in every app that allows screenshots, including Privat24. It used to send a screenshot key press, which ColorOS offers to the open app first; some apps swallow every key, so nothing happened. It now asks the ColorOS screenshot service directly, the same way the volume-down + power shortcut does. Apps that forbid screenshots still refuse them as usual.

## 1.2

- Wider chatter filter (60 ms instead of 40 ms). On a real phone the key reported a 33 ms release in the middle of a press, close to the old limit; the shortest deliberate double click seen was 109 ms.
- If you uninstall the app, the key goes back to its stock behavior within a minute, instead of doing nothing until the phone restarts.

## 1.1

- Fixed occasional misread presses: a hold could come out as a tap, and a single tap could come out as a double click. The key's contact can chatter for a few milliseconds when pressed or released, and that chatter is now ignored.
- Holds and clicks are now timed from when the key actually moved, and the phone stays awake while a press is being recognized, so presses with the screen off are read correctly too.
- Your settings survive reinstalling the app.
- The phone keeps a short log of key presses (`/data/local/tmp/snapremap/events.log`) to help track down any remaining glitches.

## 1.0

- First version: separate click, double-click and hold actions for the Snap Key on ColorOS, through Shizuku.
