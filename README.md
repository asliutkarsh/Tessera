# Tessera

[![CI](https://github.com/utkarsh-exelegent/Tessera/actions/workflows/ci.yml/badge.svg)](https://github.com/utkarsh-exelegent/Tessera/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/utkarsh-exelegent/Tessera)](https://github.com/utkarsh-exelegent/Tessera/releases/latest)
[![Licence](https://img.shields.io/github/license/utkarsh-exelegent/Tessera)](LICENSE)

Home-screen widgets for Android, defined in JSON.

![Widgets made with Tessera](docs/widgets.png)

Paste a template, see it live, pin it. Or paste the address of an API and tap the value you want, or describe the widget
and let an AI model of your choice write it. A template says what to show, how it looks and where the data comes from:
an API, an RSS feed, the weather, your calendar, your steps, or a count that you change by tapping.

There is no account, no server and no tracking. The app only contacts the addresses in your widgets, the AI provider you
set up, and GitHub when you open the community gallery.

![The gallery, the Data tab, picking a value and describing a widget](docs/app.png)

## Install

Download the APK from the [latest release](https://github.com/utkarsh-exelegent/Tessera/releases/latest) and open it on
your phone. It needs Android 8 or later. New versions install over the old one and keep your widgets.

Tessera is not on Google Play, so Android asks a few questions the first time:

- **Allow from this source**: lets your browser or file manager install apps.
- **App scan recommended**: Play Protect has not seen this version yet. Choose **Scan app**, and install it after the scan.
- **App from an unverified developer**: Google asks for this in some countries, and later everywhere. Android's settings for
  developers have a way to allow it, which takes a day. Installing with `adb install` works at once.

[`SECURITY.md`](SECURITY.md) shows how to check that an APK really came from here.

## A template

```json
{
  "schema": 1,
  "name": "Gold",
  "theme": { "mode": "oled", "accent": "#F5C451", "font": "mono" },
  "sources": {
    "gold": {
      "type": "rest",
      "url": "https://api.coingecko.com/api/v3/simple/price?ids=pax-gold&vs_currencies=inr&include_24hr_change=true",
      "refreshMinutes": 30
    }
  },
  "alerts": [
    { "when": "$gold['pax-gold'].inr < 300000", "message": "Gold is {{ $gold['pax-gold'].inr | currency:INR }}" }
  ],
  "layout": {
    "type": "metric",
    "label": "GOLD / OZ",
    "value": "{{ $gold['pax-gold'].inr | currency:INR }}",
    "delta": "{{ $gold['pax-gold'].inr_24h_change | signed:2 }}%",
    "chart": { "track": "$gold['pax-gold'].inr", "days": 14 }
  }
}
```

## Build

You need Android Studio, or JDK 21 and the Android SDK (platform 36).

```
./gradlew :app:installDebug     # build and install on a connected phone
./gradlew test                  # all tests
```

Widget renders from the tests are written to `app/build/widgets`. [`CONTRIBUTING.md`](CONTRIBUTING.md) has the rest:
branches, versions, releases and the signing key.

## Describe a widget

**New widget > Describe it** sends what you write, and a sample of your data if you add one, to the provider you choose in
the settings. The answer is checked like any other template, and the model gets a second try with the errors if it does not
hold up. You then see the widget in the editor, where nothing is saved or fetched until you say so.

| Provider | What you need |
|---|---|
| OpenCode | A key from OpenCode. Requests are paid from your balance |
| OpenCode Go | A Go subscription. OpenCode means it for coding agents, so read its terms first |
| Gemini | A key from Google AI Studio, which has a free tier |
| Anthropic | A key from the Claude Console |
| Azure Foundry | The address, key and deployment name of a model you deployed |
| OpenAI | A key from the OpenAI platform |
| ChatGPT | Your ChatGPT plan. You sign in in the browser, and requests count towards its limits |

OpenCode's free models only work inside OpenCode. For those, or any other AI app, **Use another AI app** copies the
instructions, and you paste the answer back.

Saved keys never go to an AI provider: the model only sees their names.

## Template reference

### Layouts

| `type` | Fields |
|---|---|
| `metric` | `label`, `value`, and optionally `delta`, `caption`, `progress: { value, max }`, `chart`, `buttons` |
| `list` | `title`, `items` (a path to an array), `row: { title, subtitle, trailing, color, tap }`, `limit` (1–8), `empty` |
| `photo` | `image` (`https://…`, or picked in the editor), and optionally `title`, `text` |
| `text` | `text`, and optionally `title` |
| `deck` | `cards` (2–5 of the above), `rotateMinutes` (0 for manual, otherwise 15 or more) |

Every card also takes `tap` and `colors`.

**`tap`** is `refresh` (the default), `none`, an `https://` link, `add:water`, `add:water:0.5`, `add:water:-1` or
`reset:water`, where `water` is a `counter` source. **`buttons`** is a list of one to three `{ label, tap }`.

**`colors`** is `{ value, accent, background }`. Each is `red`, `orange`, `yellow`, `green`, `blue`, `purple`, `gray` or
`#RRGGBB`, and usually depends on the data. Blank means the colour of the theme:

```json
"colors": { "background": "{{ $fund.nav < 90 ? 'red' : '' }}" }
```

**`chart`** draws a line, or bars with `"kind": "bars"`. It takes one of:

- `values`: numbers that are in the data, such as `$coin.prices[*][1]`.
- `track`: one number, such as `$gold.price`. The app writes it down at every refresh, and the line grows from the day you
  save the widget. `days` (1–90) says how far back it goes.

**What fits.** The value always comes first. As a widget gets smaller, the chart goes first, then the progress bar, then
the delta and caption, then the buttons.

| Size | A `metric` card shows |
|---|---|
| 1 row, small | Label and value |
| 1 row, wide | Label and value, and next to them the buttons, or the chart if there are none |
| 2 × 2 | Everything that fits, with up to two buttons |
| 4 × 2 | Everything, with the chart next to the value |
| 4 × 3 and larger | Everything, with the chart across the full width |

When the only button of a card does not fit, tapping the card does the same.

### Sources

| `type` | Fields | Provides |
|---|---|---|
| `rest` | `url` (https only), `headers`, `refreshMinutes` (15 or more), `sample` (shown in previews before the first fetch) | The response |
| `feed` | `url` of an RSS or Atom feed, `refreshMinutes` | `title`, `link`, `items[]` with `title`, `link`, `date`, `summary`, `author` |
| `weather` | `place`, `units` (`metric`, `imperial`), `refreshMinutes` | `place`, `now`, `today`, `days[]`, `hours[]` |
| `counter` | `id`, `goal`, `resets` (`daily`, `weekly`, `monthly`, `never`) | `value`, `goal`, `left`, `streak`, `best`, `history[]` |
| `steps` | `goal` | The same as a counter |
| `calendar` | `days` (1–14) | `next`, `events[]` with `title`, `start`, `end`, `allDay`, `location`, `calendar` |
| `device` | | `battery.level`, `battery.charging`, `alarm.next` |
| `static` | `data`: any JSON | Your JSON |

- **Weather** comes from [Open-Meteo](https://open-meteo.com), without a key. `now` has `temp`, `feels`, `humidity`,
  `wind`, `text` and `icon`. `today` has `high`, `low`, `rain`, `sunrise` and `sunset`. Days have `date`, `high`, `low`,
  `rain`, `text` and `icon`, and hours have `time`, `temp`, `rain` and `icon`.
- **Counters** with the same `id` share one count, on every widget. A period counts towards the streak when its goal is
  met, or when there is any count if there is no goal.
- **Steps** come from the phone's own sensor, and the **calendar** from the phone's own calendars. Neither leaves the phone.

### Keys

Save a key in the app under a name and for one host, then write its name in the `url` or `headers` of a `rest` source:

```json
"headers": { "Authorization": "Bearer {{ secret.github }}" }
```

Keys are encrypted with a key from the Android Keystore. A key is only ever sent to the host it was saved for, whatever a
template says, and is never part of a template you share.

### Bindings

`{{ expression | filter | filter:argument }}`

- `$name.data.price` reads from a source. With a single source, `$.data.price` is enough.
- `@.title` reads from the current item, inside a list `row`.
- `$name@updated` is when the source was last fetched. `$name@failed` is true when its last fetch did not work.
- Paths are JSONPath: `.name`, `['any name']`, `[0]`, `[-1]`, `[*]`, `[0:3]`. Filters (`[?()]`) and `..` are not supported.
- `+ - * / %` calculate, and `+` joins text. Names may contain a `-`, so put spaces around a minus.
- `== != < <= > >= && || !` compare, and `condition ? this : that` chooses. Text goes in quotes.
- Calculations on lists go item by item: `$own[*].units * $own[*].nav | sum`.
- A value that is missing shows as `—`. An optional field with a missing value is left out.

```
{{ $my.units * $fund.data[0].nav | currency:INR }}
{{ ($a.high + $a.low) / 2 | number:1 }}
{{ $site.status == 'operational' ? 'Up' : 'Down' }}
```

| Filter | Result |
|---|---|
| `number:2` | `1,234.50` |
| `currency:INR` | `₹1,234.50` |
| `signed:2` | `+1.25`. A `delta` is coloured by its sign |
| `percent:0`, `compact:1` | `72%`, `1.2M` |
| `mul:100` | Multiplies, to convert units |
| `sum`, `count` | Over an array |
| `date:EEE HH:mm`, `ago` | From epoch seconds, milliseconds or ISO 8601 |
| `upper`, `lower`, `line`, `truncate:20` | Text. `line` keeps the first line |
| `default:none` | Used when the value is missing |

### Alerts

`alerts` holds up to five of `{ when, message, title, everyMinutes }`. `when` is an expression without braces, and
`message` can have bindings. You get a notification when it becomes true, and not again until it has been false.
`everyMinutes` (15 or more, 60 by default) is the shortest time between two notifications. Alerts are checked for widgets
that are on the home screen, each time their data is refreshed.

### Theme

`mode` (`dark`, `light`, `oled`, `system`), `accent` (`#RRGGBB` or `dynamic` for Material You), `font` (`sans`, `mono`,
`serif`), `weight` (`normal`, `medium`, `bold`), `radius` (0–48), `padding` (0–32).

## Sharing

**Share JSON**, **Copy import link** and **Show QR code** replace keys with `YOUR_VALUE`: values of headers, parameters
that look like a secret, and keys inside the path of an address. A `sample` of a source that needs a key is left out,
because it is a copy of somebody's data. Anything in a `static` source, or typed into a text, is shared as it is.

Import accepts JSON, an `https://` address, a QR code, or a link:

- `tessera://import?url=<encoded https address>`
- `tessera://import?data=<base64url of the zlib-compressed JSON>`

An imported template does not fetch anything until you press **Fetch**, save it or add it to the home screen, and the
editor shows which hosts it connects to.

### Community gallery

The gallery in the app shows the widgets in [`gallery`](gallery), and [adding yours](CONTRIBUTING.md#share-a-widget) takes
one pull request. A gallery is a single JSON file, so you can also host your own and set its address in the settings:

```json
{ "schema": 1, "widgets": [{ "author": "Ada", "template": { "schema": 1, "name": "…" } }] }
```

## How it is put together

- `core` is plain Kotlin with no Android in it: the template model, validation, bindings, rendering to plain values,
  refresh decisions, alerts, HTTP, feeds, weather, and the AI providers.
- `app` is the Android side: Room for templates, placements, counts and cached responses, the Android Keystore for keys,
  WorkManager for refreshing, Glance for the widget, Compose for the editor.
- `gallery` has the widgets of the community gallery.

`WidgetContent` draws both the real widget and the in-app preview through the same RemoteViews translation, so they
cannot drift apart.

## Limits that come from Android

- Background refresh runs every 15 minutes at most, and later when the phone is saving battery.
- Widgets can only use fonts already on the phone, so there is sans, mono and serif, but not Inter.
- Corner radius is exact from Android 12. Older versions use the nearest of six sizes.
- Steps are counted in the background from Android 12. On Android 9 to 11 they catch up when you open the app.

## Licence

[Apache License 2.0](LICENSE). Weather data by [Open-Meteo.com](https://open-meteo.com), under
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
