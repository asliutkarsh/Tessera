// The day that all widgets on the page live in. Visitors can move the clock, drain the battery and change the weather.

const listeners = new Set()

const wanted = { tiltX: 0, tiltY: 0.5, compass: 24 }
addEventListener('pointermove', ({ clientX, clientY }) => {
  wanted.tiltX = (clientX / innerWidth) * 2 - 1
  wanted.tiltY = clientY / innerHeight
  wanted.compass = 180 + wanted.tiltX * 150
}, { passive: true })

export const world = {
  /** Minutes since midnight, or null to follow the visitor's own clock. */
  minutes: null,
  battery: 64,
  charging: false,
  sky: 'clear',
  /** What was changed by tapping, such as the torch. */
  phone: {},
  /** How the phone is held, which here follows the pointer. */
  feels: { tiltX: 0, tiltY: 0.5, compass: 24 },
  paused: matchMedia('(prefers-reduced-motion: reduce)').matches,

  /** Glides to where the pointer is. */
  feel(seconds) {
    for (const key of Object.keys(wanted)) this.feels[key] += (wanted[key] - this.feels[key]) * Math.min(seconds * 6, 1)
  },
  now() {
    const now = new Date()
    if (this.minutes === null) return now
    return new Date(now.getFullYear(), now.getMonth(), now.getDate(), 0, this.minutes, now.getSeconds(), now.getMilliseconds())
  },
  get dayMinutes() {
    if (this.minutes !== null) return this.minutes
    const now = new Date()
    return now.getHours() * 60 + now.getMinutes()
  },
  get night() {
    return this.dayMinutes < 6 * 60 + 42 || this.dayMinutes >= 18 * 60 + 8
  },
  set(change) {
    const night = this.night
    Object.assign(this, change)
    listeners.forEach((listener) => listener(Object.keys(change), night !== this.night))
  },
  onChange(listener) {
    listeners.add(listener)
    return () => listeners.delete(listener)
  },
}
