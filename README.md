# Tessera

[![CI](https://github.com/asliutkarsh/Tessera/actions/workflows/ci.yml/badge.svg)](https://github.com/asliutkarsh/Tessera/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/asliutkarsh/Tessera)](https://github.com/asliutkarsh/Tessera/releases/latest)
[![Licence](https://img.shields.io/github/license/asliutkarsh/Tessera)](LICENSE)

Describe a widget, watch an AI draw it, and put it on your home screen, where it moves.
**[Try the widgets in your browser](https://tessera-5hf.pages.dev)**, or look at what
**[the community](https://tessera-5hf.pages.dev/community/)** made and gave away. Add one with a tap, or publish yours.

![Widgets made with Tessera, moving](docs/widgets.gif)

*"A cat that gets sleepier as my battery runs down."* *"The weather in Mumbai as a little harbour."* Say it in your own
words and pick a size. The widget appears while the AI is still drawing it. Not quite right? Say what should be different.

- **It moves on the home screen**, not only in the app: waves, rain, a tail that wags, numbers that count up.
- **It shows real things**: the time, a countdown, the weather, your battery, steps, sleep and next meeting, prices and
  other numbers from the web, or something you count by tapping.
- **From a picture**: pick or share a screenshot or photo, and say "like this, but with my battery". It needs a model that
  can look at pictures.
- **Matching sets**: describe one style and get a clock, weather, battery, calendar and more that belong together.
- **Share and keep them**: send a widget to a friend as a link or a file, and save all of yours to a file for your next phone.
- **You choose the AI**: OpenCode, OpenCode Go, Gemini, Anthropic, Azure Foundry, OpenAI, a ChatGPT plan, or any other AI
  app by copy and paste.
- **More than 400 widgets are ready to use**, without any AI. Search them, or change them to your liking.
- **Many of them do something**: switch on the torch, roll dice, tick off a list, start a timer, play the next song, open the apps
  you picked. You also choose what a tap on a widget opens: Tessera, the weather or clock app, or any other.

There is no Tessera account, no server and no tracking.

![Describing a widget, watching it being drawn, changing it, and the list of widgets](docs/app.png)

## Install

Download the APK from the [latest release](https://github.com/asliutkarsh/Tessera/releases/latest) and open it on
your phone. It needs Android 8 or later. New versions install over the old one and keep your widgets.

Tessera is not on Google Play, so Android asks a few questions the first time:

- **Allow from this source**: lets your browser or file manager install apps.
- **App scan recommended**: Play Protect has not seen this version yet. Choose **Scan app**, and install it after the scan.
- **App from an unverified developer**: Google asks for this in some countries, and later everywhere. Android's settings for
  developers have a way to allow it, which takes a day. Installing with `adb install` works at once.

[`SECURITY.md`](SECURITY.md) shows how to check that an APK really came from here.

### Show what is playing

For widgets with the song and its cover, also install `tessera-now-playing-<version>.apk` from the same release, open it
and switch it on. If Android says **Restricted setting**, open the app info of Tessera Now Playing, tap the menu at the
top, choose **Allow restricted settings**, and try again.

In some countries Play Protect blocks apps with access to notifications when they come from a browser. There, install it
from a computer with `adb install`. Tessera itself is not affected, and everything else works without the add-on.

## What a widget can be

- **Something to look at**: a clock, the sky over your city, the days until your trip, a photo.
- **Something to use**: a torch, a volume dial, a timer, a list to tick off, a counter, a game of tic-tac-toe.
- **A way into your apps**: a shelf of the ones you pick, the people you call most, search, the camera.
- **Quiet**: pills, cookies and dials in the colours of your wallpaper, light by day and dark at night.
- **A stack**: up to eight widgets in one place. A tap at the edge turns to the next one.

What a widget needs to know, such as your list or which photos to show, you fill in once below it in the app. Tapping the
widget does the same.

This is all there is to a scalloped clock that turns slowly:

```json
{
  "name": "Cookie clock",
  "size": [170, 170],
  "draw": [
    { "type": "flower", "cx": 85, "cy": 85, "r": 83, "petals": 12, "depth": 0.1, "fill": "@primary200", "rotate": "t * 2.5" },
    { "type": "text", "x": 85, "y": 85, "text": "{time}", "size": 46, "weight": 800, "anchor": "middle", "valign": "middle", "fill": "@primary900" }
  ],
  "taps": [{ "do": "open:alarms", "label": "Open alarms" }]
}
```

## The AI

Tap the line below the text box, choose a provider, and paste a key or sign in.

| Provider | What you need |
|---|---|
| OpenCode | A key from OpenCode. Requests are paid from your balance |
| OpenCode Go | A Go subscription. OpenCode means it for coding agents, so read its terms first |
| Gemini | A key from Google AI Studio, which has a free tier |
| Anthropic | A key from the Claude Console |
| Azure Foundry | The address, key and deployment name of a model you deployed |
| OpenAI | A key from the OpenAI platform |
| ChatGPT | Your ChatGPT plan. You sign in in the browser, and requests count towards its limits |

OpenCode's free models only work inside OpenCode. For those, or without any key, choose **Use another AI app**: copy the
request, paste it into the app you like, and paste the answer back.

A stronger model draws a better widget. Expect to wait from half a minute to a few minutes, most of which you can watch.

## Sleep, pulse and sport

They come from Health Connect, if you allow it. Tessera only reads what a widget shows, and never changes or adds anything.
Health Connect is part of Android since version 14. Before that it is a free app by Google.

## On the lock screen

Some phones and tablets show widgets there too. Turn on "Widgets on lock screen" in the settings, lock the phone, swipe left,
and add one from Tessera. Anybody who picks up your phone can see it, and can use those that act at once, such as the torch or
a counter.

## What moves where

| Android | How it moves |
|---|---|
| 16 and later | Android's own player draws it, smoothly and without the app running |
| 8 to 15 | As a few seconds of pictures that fade into each other, with real clocks on top. Clock hands and countdowns move on every 15 minutes |

Launchers differ, and some stop widgets from moving to save battery.

## What leaves your phone

- **To the AI you chose**: your description, a picture if you add one to it, the widget you are changing, and what the
  addresses in your description send. For a matching set also its style and the city for the weather. Never your keys,
  calendar, steps, sleep, pulse, sport, music or counts, nor what you filled in: notes, lists, photos, apps and people.
- **To Open-Meteo**: the place whose weather a widget shows.
- **To other addresses**: a widget with numbers from the web reads them from there. The address comes from your description
  or from the AI, and is contacted once while the widget is being made, to check it. Below the widget you can see which
  hosts it uses.
- **To GitHub**: only when you open the community, whose widgets are read from there. If you publish one, everybody can see
  it with your GitHub name.
- **To people you share with**: a link or a file has the drawing in it, with every word that is drawn in it, the place of its
  weather and the addresses it reads from, but nothing you filled in, counted or picked.
- **Into a file, if you save one**: under Settings, "Save all widgets to a file" writes your widgets with everything you
  filled in and counted, photos and people included, to the place you pick. The file is not encrypted. Keys are not in it.

The website has [the same on a page of its own](https://tessera-5hf.pages.dev/privacy/).

Photos you pick are copied, smaller, into the app's own storage, and the copies go when no widget shows them any more.
A picture that you add to a description is copied, smaller and without the place where it was taken. The copy is deleted
once the widget is drawn or you remove it.

What is playing (title, artist, album, app, cover and position) stays on the phone. Tessera keeps only the latest, for your
widgets, and never sends it anywhere, also not to the AI.

[`SECURITY.md`](SECURITY.md) says how keys are kept.

## Build

You need Android Studio, or JDK 21 and the Android SDK (platform 37.2).

```
./gradlew :app:installDebug     # build and install on a connected phone
./gradlew test                  # all tests, no phone needed
```

[`CONTRIBUTING.md`](CONTRIBUTING.md) has the rest: branches, versions, releases and the signing key.

## How it works

The AI does not write code. It writes a drawing: shapes, text and gradients, with formulas such as `sin(t)` where something
moves. [The guide it gets](core/src/main/resources/dev/tessera/core/motion/guide.md) describes that format. Tessera checks
the drawing, sends mistakes back to be corrected, and turns it into a document for
[Remote Compose](https://developer.android.com/jetpack/androidx/releases/compose-remote), the player that is part of
Android 16.

- `core` is plain Kotlin with no Android in it: the drawing format and its formulas, data sources, and the AI providers.
- `app` is the Android side: the screens in Compose, widgets as `RemoteViews`, Room for what you made and counted, the
  Android Keystore for keys, and WorkManager for refreshing.
- `music` is the add-on that tells Tessera what is playing. It is an app of its own, so that Tessera needs no access to
  notifications.

## Limits that come from Android

- Data refreshes every 15 minutes at most, and later when the phone is saving battery.
- Widgets can only use fonts that are already on the phone: sans, serif and mono.
- To show what song is playing, a widget needs the add-on Tessera Now Playing. Android only tells this to apps with access
  to notifications, which Tessera itself never asks for.
- Compasses and spirit levels need Android 16, which is why older versions do not list them.
- Steps are counted in the background from Android 12. Before that they catch up when you open the app.

## Licence

[Apache License 2.0](LICENSE). Weather data by [Open-Meteo.com](https://open-meteo.com), under
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Icons by
[Material Symbols](https://github.com/google/material-design-icons), under the Apache License 2.0.
