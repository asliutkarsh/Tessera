# Changelog

All notable changes to Tessera, newest first. Versions follow [Semantic Versioning](https://semver.org).

## [Unreleased]

## [0.5.0] - 2026-12-25

Your widgets can leave your phone, and there are new ways to make them.

### Added

- **A widget from a picture.** Pick a screenshot or photo, or share one to Tessera, and say what should be different.
- **Matching sets.** Describe one style and get up to six widgets that belong together. Change all of them with one sentence.
- **What is playing.** Widgets can show the song, its cover and how far it is, and play, pause and skip. This needs the small
  add-on Tessera Now Playing from the same release, because Android only tells this to apps with access to notifications, and
  Tessera itself does not ask for that.
- **You choose what a tap opens.** Below each widget: Tessera, the app that goes with it, such as your weather app, or any
  other app on your phone.
- **Share a widget** as a link or a file. Before it leaves, Tessera says what others will see. What you filled in or counted
  is never in it. The link opens in Tessera, or in a browser, where the widget moves before you add it.
- **Save all your widgets to a file**, with their earlier versions, counts, answers and photos, and restore them on another
  phone. You put them on the home screen again yourself.
- **A community, in the app and on the website.** Look at widgets that people made, add one with a tap, publish your own, or
  report one. The app loads nothing from there until you open it.
- **Sleep, pulse and sport.** Widgets can show how you slept, your pulse and your workouts from Health Connect. Tessera only
  reads what the widget needs, and it stays on your phone.
- **On the lock screen.** Phones and tablets with widgets on the lock screen now offer Tessera's there. Before you put
  something private there, the app tells you that others can see it.
- **The website says more**: what leaves your phone, what Android asks when you install the app, and how to check your
  download.
- 31 more widgets, for music, sleep, pulse and sport.

### Changed

- The list of OpenCode models says which ones cannot look at pictures.
- Mistakes in a drawing that only show in dark mode are now found and corrected.
- Drawings that would take endless time or memory are refused.

### Fixed

- The trail on the treasure map shows as soon as the widget is placed.
- On phones that do not say how full their battery is, widgets show a dash and no longer a number far below zero.
- The list for choosing a widget opens at the top, with your own widgets first.
- Text fields could lose letters on a slow phone, above all the one where you describe a widget and the search, where the
  search key then did nothing. The keyboard also no longer corrects the beginning of a word that you search for.
- On Android 8 to 15, the widget flickered in the window that asks where to put it, and for a moment after each tap on it.

## [0.4.3] - 2026-12-25

### Fixed

- **On the newest Android 17, the app closed when you added a widget to the home screen**, and widgets that were there already stopped changing. That Android no longer accepts how Tessera handed its widgets to the home screen.
- **On the first Android 16, the home screen itself closed** when it had a Tessera widget and an app that reads the screen was switched on, such as a screen reader or some password managers. That Android stumbles over drawings without a layout, so they now have one.
- **After a look at a widget, the list was back at the top.** Now it is still where you left it, also when you turn the phone.
- On Android 8, the keyboard opened by itself whenever you opened the app.

## [0.4.2] - 2026-12-25

### Fixed

- **The app closed as soon as you scrolled down.** Every widget with an icon in it ended the app, because the version that is installed on phones looked for the icons in the wrong place. The same mistake kept those widgets from being drawn on the home screen.

## [0.4.1] - 2026-12-25

The same app, built with up-to-date parts.

### Changed

- Newer versions of the libraries that draw the app, store your widgets, refresh them and talk to the internet, and of the tools that build it.

## [0.4.0] - 2026-12-25

Nearly 400 more widgets, and many of them do something.

### Added

- **More than 400 widgets are ready to use**, sorted by theme and with a search: clocks, weather, tools, apps, photos, people, notes, timers, music, games, quotes, animals, places and more.
- **Quiet widgets** in the colours of your wallpaper, light by day and dark at night. They can leave the wallpaper showing around them.
- **Stacks.** Put up to eight widgets in one place, and turn to the next one with a tap.
- **Widgets that do something**: switch the torch, change the volume, ring or vibrate, play and pause, roll dice, tick off a list, or start a countdown that tells you when it is over.
- **Widgets for your apps and people.** Pick the apps they open and the numbers they call.
- **Your own words, days and photos.** Fill in what a widget asks for, in the app or with a tap on the widget.
- **For the AI**: icons, photos, timers, lists, scalloped shapes, shades of the wallpaper, and the compass and tilt of the phone on Android 16.

### Fixed

- Several lines of text that should be in the middle are, and not just the first of them.

## [0.3.0] - 2026-12-24

Tessera starts over: you describe a widget, and an AI draws it.

### Added

- **Widgets that move**, on the home screen as well. Android 16 plays them itself. Older versions show pictures that fade into each other.
- **Watch it being drawn.** The widget appears piece by piece while the AI is working.
- **Say what should be different**, as often as you like, and take back what you do not like.
- **Fourteen widgets to start with**, such as a cat that gets sleepier with the battery and a harbour with today's weather.
- **Three sizes**, also in the widget list of the launcher.

### Changed

- The AI draws freely, where it could only fill in fixed layouts before.
- **Use another AI app** takes two taps: copy the request, paste the answer.

### Removed

- JSON templates and their editor, the data tab, alerts, saved keys for other services, QR codes and the community gallery. Widgets made with 0.2.0 or earlier do not carry over, so remove them from the home screen. Your AI accounts stay.

## [0.2.0] - 2026-12-24

### Added

- **Describe a widget** and let an AI model write it, with your own key or plan: OpenCode, OpenCode Go, Gemini, Anthropic, Azure Foundry, OpenAI, or a ChatGPT plan. **Use another AI app** copies the instructions, for models that only work elsewhere.
- **A Data tab** in the editor. Add an address, tap a value in the response, and choose where it goes on the widget.
- **Counters** that you change by tapping the widget, with goals, streaks and a fresh start every day, week or month.
- **New sources**: weather, RSS and Atom feeds, your calendar and your steps.
- **Trend lines and bars**, from numbers in the data or from one number that is written down over time.
- **Calculations and conditions** in bindings, and colours that depend on the data.
- **Alerts** when a value passes a limit.
- **Saved keys**, encrypted on the phone and only sent to the host they belong to.
- **A community gallery**, and QR codes to show and scan widgets.
- **Undo** in the editor.

### Changed

- Four of the examples use the new features, and there are five new ones.
- Sharing a widget also takes out keys inside an address, and samples of data that only a key can get at.

## [0.1.1] - 2026-12-24

### Changed

- The APK is a release build with its own signature, and no longer a debug build. The debug build of 0.1.0 has to be uninstalled first.

## [0.1.0] - 2026-12-24

### Added

- Widgets from JSON templates: `metric`, `list`, `photo`, `text` and `deck`, with bindings to `rest`, `device` and `static` sources.
- An editor with a live preview, themes, import and sharing.

[Unreleased]: https://github.com/asliutkarsh/Tessera/compare/v0.5.0...HEAD
[0.5.0]: https://github.com/asliutkarsh/Tessera/compare/v0.4.3...v0.5.0
[0.4.3]: https://github.com/asliutkarsh/Tessera/compare/v0.4.2...v0.4.3
[0.4.2]: https://github.com/asliutkarsh/Tessera/compare/v0.4.1...v0.4.2
[0.4.1]: https://github.com/asliutkarsh/Tessera/compare/v0.4.0...v0.4.1
[0.4.0]: https://github.com/asliutkarsh/Tessera/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/asliutkarsh/Tessera/compare/v0.1.1...v0.3.0
[0.2.0]: https://github.com/asliutkarsh/Tessera/commit/696f54bc89d0f30feaa3396775c083d21bdcfd7f
[0.1.1]: https://github.com/asliutkarsh/Tessera/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/asliutkarsh/Tessera/tree/v0.1.0
