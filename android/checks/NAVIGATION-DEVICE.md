# Native navigation and editor checks

Automated `PageStackTest` verifies identity (equal labels are different routes), nested removal, stale dismissal and clear order. The UI is built with SDK 35 against Java source/target 8. These are not device visual or interaction tests.

To run on Android 8, 13 and 15+:

- Open 足迹 → a visited place → an old date. System back and the header chevron both return to the place, then the original tab and its original scroll position. Glance at transitions with TalkBack (only the active route should be navigable).
- Settings → reminder diagnostics and settings → home-summary selection. Back goes to settings, not Android Home. Summary toggles apply instantly, restore defaults returns all five defaults, and hidden cards never erase data.
- Open a date form; verify a true bottom-attached sheet, draggable grabber, retained controls, IME avoidance in portrait/landscape with gesture and three-button navigation, and input stays in place when an address candidate sheet is opened.
- With app lock on, navigate to a private detail or open a password/form sheet. Background the app and verify both route and dialog UI are removed from recents; after foreground authenticating, no stale sheet appears. Reopen the record normally. Test a successful save if the app is briefly backgrounded during I/O.
- Check app's disabled OS animation setting, system text size 150%+, keyboard Back (first hides the keyboard before closing the sheet), and back-to-home gesture at the top-level only.
- After making a throwaway sealed journal, open a historical date in read-only mode, then return. No route that previously enabled writing should remain underneath the archive screen. Deletions, sealing and backup replacement show red confirmation controls.

Implementation references: [Android predictive back dispatch](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture), [WindowInsets for edge-to-edge views](https://developer.android.com/develop/ui/views/layout/edge-to-edge).
