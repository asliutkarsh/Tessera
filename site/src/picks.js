// Which widgets are shown where, and what somebody could have said to get them.

export const REPLAYS = [
  { id: 'cat', chip: 'Sleepy cat', prompt: 'A cat that gets sleepier as my battery runs down' },
  { id: 'cookie-clock', chip: 'Cookie clock', prompt: 'A quiet clock on a cookie, in the colours of my wallpaper' },
  { id: 'mumbai', chip: 'Harbour weather', prompt: 'The weather in Mumbai as a little harbour' },
  { id: 'launch', chip: 'Rocket', prompt: 'A rocket that counts down to our launch' },
]

/** The first one is in the middle. The others go around it in five rows of six squares, in an order that leaves no holes. */
export const MOSAIC = ['cat', 'weather', 'fish', 'cookie-clock', 'plant', 'app-shelf', 'night-clock', 'mumbai', 'hiker', 'sunny-numerals', 'temperature-cookie', 'launch', 'lighthouse-torch', 'tape-deck', 'meeting']

export const KINDS = [
  { id: 'cookie-clock', name: 'Quiet', words: 'Pills, cookies and dials in the colours of your wallpaper, light by day and dark at night.' },
  { id: 'lighthouse-torch', name: 'Useful', words: 'A torch, a volume dial, a timer, a list to tick off. This one switches your torch.' },
  { id: 'stack-watch-box', name: 'Stacked', words: 'Up to eight in one place. Tap the dots at the edge to turn to the next one.' },
  { id: 'app-shelf', name: 'For your apps', words: 'Pick the apps, and they sit on a shelf, orbit a planet or line up in a dock.' },
  { id: 'tic-tac-toe', name: 'For fun', words: 'Two of you, one phone, and nine fields.' },
  { id: 'photo-clock', name: 'Yours', words: 'Your photos, your people, your words and your days.' },
]

export const KNOWS = [
  { id: 'water', name: 'What you count', words: 'Glasses, pages, days without sugar. Go on, tap it.' },
  { id: 'meeting', name: 'Your next meeting', words: 'From the calendar on your phone, which never leaves it.' },
  { id: 'bali', name: 'The days until', words: 'A trip, a birthday, a deadline.' },
  { id: 'hiker', name: 'Your steps', words: 'Counted by the phone, without a watch or another app.' },
  { id: 'bitcoin', name: 'Numbers from the web', words: 'A price, a score, anything that has an open address.' },
]
