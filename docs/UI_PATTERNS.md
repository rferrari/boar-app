# UI patterns

How BOAR's screens are built, so a new screen looks and behaves like the others. adam approved these on 30 Nov 2026
(the mock-ups in `files/settings-mockup/`). The components are in
`android-native/app/src/main/java/team/sopa/boar/ui/settings/SettingRows.kt`.

## One row

Every setting is one row: the label (and an optional one-line note) on the left, the control on the right, the same
minimum height everywhere (`SettingRow`). The label takes what the control leaves and wraps; the control never squeezes
it to a few characters per line.

## Controls

| What | Control | Component |
|---|---|---|
| On or off | a switch | `SwitchRow` |
| One of several (4+ options, or long names) | the value and a chevron; a tap opens a picker titled with the label | `ValueRow` |
| A number with an Auto value | "Auto · 4" under the label and an Auto switch; Auto off shows a slider that starts at the Auto value and snaps to the allowed values | `AutoSliderRow` |
| An action | a bordered button on the right; red when it destroys something | `RowButton(danger = true)` |
| A status you can't change | the value on the right | `RowValue` |

- The first option of a choice with Auto is "… (Auto)" ("F16 (Auto)"), so Auto stays one tap away.
- A button's text never repeats the row's title ("Delete", not "Delete saved runs" on a row called Saved runs).
- Full width only for pictures: the theme picker, avatars.

## Check at large text

Check every screen at Settings › Text size › Large (1.2×), and again with the phone's own font at 130% on top (1.56×).
Labels must wrap, buttons must stay whole, nothing may cut off.

## Back never does nothing

When Back can't leave a page (an evaluation is running), it stays enabled and shows a toast that says why and what to
do: "Stop the evaluation first". A Back that silently does nothing looks broken.
