# Tessera

Home-screen widgets for Android, defined in JSON.

Paste a template, see it live, pin it. A template says what to show, how it looks and where the data comes from:
a REST endpoint, the phone itself, or values you type in.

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
  "layout": {
    "type": "metric",
    "label": "GOLD / OZ",
    "value": "{{ $gold['pax-gold'].inr | currency:INR }}",
    "delta": "{{ $gold['pax-gold'].inr_24h_change | signed:2 }}%"
  }
}
```

## Build

You need Android Studio, or JDK 17+ and the Android SDK (platform 36).

```
./gradlew :app:installDebug     # build and install on a connected phone
./gradlew test                  # all tests
```

Widget renders from the tests are written to `app/build/widgets`.

## Template reference

### Layouts

| `type` | Fields |
|---|---|
| `metric` | `label`, `value`, and optionally `delta`, `caption`, `progress: { value, max }` |
| `list` | `title`, `items` (a path to an array), `row: { title, subtitle, trailing, tap }`, `limit` (1–8), `empty` |
| `photo` | `image` (`https://…`, or picked in the editor), and optionally `title`, `text` |
| `text` | `text`, and optionally `title` |
| `deck` | `cards` (2–5 of the above), `rotateMinutes` (0 for manual, otherwise 15 or more) |

Every card takes `tap`: `refresh` (the default), `none`, or an `https://` link.

### Sources

| `type` | Fields |
|---|---|
| `rest` | `url` (https only), `headers`, `refreshMinutes` (15 or more), `sample` (shown in previews before the first fetch) |
| `static` | `data`: any JSON |
| `device` | Nothing to set. Provides `battery.level`, `battery.charging`, `alarm.next` |

### Bindings

`{{ $source.path | filter | filter:argument }}`

- `$name.data.price` reads from a source. With a single source, `$.data.price` is enough.
- `@.title` reads from the current item, inside a list `row`.
- `$name@updated` is when the source was last fetched.
- Paths are JSONPath: `.name`, `['any name']`, `[0]`, `[-1]`, `[*]`, `[0:3]`. Filters (`[?()]`) and `..` are not supported.
- A value that is missing shows as `—`. An optional field with a missing value is left out.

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

### Theme

`mode` (`dark`, `light`, `oled`, `system`), `accent` (`#RRGGBB` or `dynamic` for Material You), `font` (`sans`, `mono`,
`serif`), `weight` (`normal`, `medium`, `bold`), `radius` (0–48), `padding` (0–32).

## Sharing

**Share JSON** and **Copy import link** replace header values and secret-looking URL parameters with `YOUR_VALUE`.
Anything in a `static` source is shared as it is.

Import accepts JSON, an `https://` address, or a link:

- `tessera://import?url=<encoded https address>`
- `tessera://import?data=<base64url of the zlib-compressed JSON>`

Both work as QR codes with the phone's camera. An imported template does not fetch anything until you press **Fetch** or
save it, and the editor shows which hosts it connects to.

## How it is put together

- `core` is plain Kotlin with no Android in it: the template model, validation, bindings, rendering to plain values,
  refresh decisions and HTTP.
- `app` is the Android side: Room for templates, placements and cached responses, WorkManager for refreshing, Glance for
  the widget, Compose for the editor.

`WidgetContent` draws both the real widget and the in-app preview through the same RemoteViews translation, so they
cannot drift apart.

## Limits that come from Android

- Background refresh runs every 15 minutes at most, and later when the phone is saving battery.
- Widgets can only use fonts already on the phone, so there is sans, mono and serif, but not Inter.
- Corner radius is exact from Android 12. Older versions use the nearest of six sizes.
