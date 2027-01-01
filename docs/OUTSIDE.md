# Everything outside of Rapcha (version 37)

What floats over other apps. The look was approved by the owner picture by picture. Please do not change
sizes, places, colours or words without asking him.

## Sizes that never change

| Part | Size in dp |
|---|---|
| Ring (window / circle) | 72 x 72 / 48 |
| Mini | 220 x 72 (buttons 48, pill 90 x 48) |
| Words | 128 high, sideways 93 |
| Pixel Glow | pill 46 high, window 54 |
| The one box | screen width minus 2 x 12, at most 560 |

`OutsideScreenshotTest.the_boxes_are_exactly_as_big_as_before` guards them.

## The three talking boxes

`CompactRecordingBar`, `FloatingWordsBoxSection`, `PixelGlowOverlayPill`. All use `TalkColors`, `TalkButton`
and the soft light of `VoiceLight` (Pixel Glow has its own light, see below). Cancel is always the round cookie, done is always the square cookie.
Without internet the light is orange. While finishing, the time turns into a little wave.

The keyboard button of Pixel Glow only hides the keyboard (`RapchaAccessibilityService.setKeyboardAway`).
It always comes back when the talk ends. If the app does not open the keyboard by itself, the text field is
tapped once and the cursor goes back to its place.

How they open and close (`BoxOpens`): the window stands in its place at once. Only the picture inside grows
out of the side where the ring was. Every talk closes with its animation, also when nothing was said.

## The light of Pixel Glow

`PixelLight.kt` (the picture), `evalStartRainbowEnvelope` (opening), `PixelGlowFinishController` (closing).
The owner picked this look out of six. Do not change the numbers.

- It opens from the middle like two wings in Google's colours, then it takes the colour of the wallpaper.
- It closes: the wings gather in the middle and run out to the right.
- The net of diamonds never moves. Only their size changes: silence = none, soft voice = small, loud = big.
- Box and light are dark when the phone is dark and light when the phone is light, like the keyboard.
- Android 13 and newer: `PIXEL_LIGHT_AGSL`. Older: a small soft picture and `drawPoints`. Both use the same
  numbers as `PixelLightMath`. Change one, change all.

## Animations always run

Many phones can turn animations off for everything (Samsung: "Reduce animations"). Rapcha still moves.

- `AlwaysMoves.start()` in `RapchaApplication` gives every Compose window full speed.
- Plain windows and views use `SteadyMove`. Never use ValueAnimator, ObjectAnimator or `View.animate()`.
- Every floating window calls `standStill()`, so Android does not slide it.
- Never ask the phone if animations are allowed. `AlwaysMovesTest` guards all of this.

## Short taps

A tap on the ring with almost no sound is not a talk (`SessionAudioBackup.isJustATap`). When Google itself
finds no words in a talk under 5 seconds, it is not saved as a failed talk, and Retry lets it go by itself.
No internet, a limit or a server problem never deletes a talk.

## The one box

- `OneBoxRules`: where it opens, how it grows, how tiles are spread. Only numbers, all tested.
- `TelescopeActionOverlay`: the window and the work. `OneBoxContent` and `OneBoxParts`: the look.
- It opens 9 dp next to the message and never covers the text field or the keyboard.
- Answers are kept until the box closes. Only the round arrow makes a new one.
- `FreeScreen` knows where the keyboard and the text field are, also while they move.

## Many

- `TelescopeMultiSelectOverlay`: the layer with the thin lines, the numbers and the scan line. It is added
  before the box, so it lies under it. Nothing is picked at the start.
- Taking everything away never closes the box. Cancel closes only the list or the tray first.
- Undo in the list goes back one step per tap.

## Undo, Redo, Restore

`TelescopeReplaceUndoManager` swaps the two texts in the same field. The clipboard stays as it is.
`TelescopeUndoPillOverlay` shows the pill on the left, just above the text field.
