# Design acceptance on device

What has been run on host: resource AAPT2 compile/link, Java 8/SDK 35 compile,
signed native design/navigation snapshot, ColorTest (10 exact theme IDs and colors,
legacy preferences, 4.5:1 color contrast) and vector convention checks.

Device-only checks:
- Test API 26–29 and API 34–35: gesture and 3-button navigation, day/night,
  landscape with side navigation bar/cutout, keyboard in sheet, font scaling and TalkBack.
- Verify root tabs all use outline icons when inactive, solid when active, haptics
  respect OS preference, and tab content plus scrim leave a safe system gesture area.
- Scroll every tab: large title fades into compact title, compact action controls
  remain available, and scroll offset survives switching to another tab and back.
- Tap all segments, including switching rapidly during the 220 ms effect;
  final content and thumb should agree. Verify reduce motion and font scaling.
- Push details, go back physically and with system side swipe; test sheet open,
  keyboard, save validation, drag to dismiss, and read-only archive paths.
- Verify selected accent over every surface and icon color contrast in light/dark,
  localized tab strings fitting at 320dp, focus order, and no truncated sheet buttons.
- Measure actual frame rate/allocated memory with a populated photo wall on 60/120 Hz hardware.
  No performance or visual metrics are claimed without a device run.
