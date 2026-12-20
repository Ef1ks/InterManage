import type { ChatTone } from '@/lib/types'

/*
 * Dźwięki nowej wiadomości. Wbudowane są syntezowane z Web Audio (bez plików do pobrania), własny to plik konta
 * z serwera. Oznaczenie i odpowiedź na moją wiadomość grają mocniej: ten sam motyw jeszcze raz, o kwartę wyżej.
 */

type Voice = {
  /** Częstotliwość w Hz. */
  f: number
  /** Start w sekundach od początku dźwięku. */
  at: number
  /** Długość wybrzmienia w sekundach. */
  dur: number
  type?: OscillatorType
  gain?: number
  /** Ślizg do tej częstotliwości. */
  to?: number
}

/** Ton z alikwotami (dzwonki, marimba): kilka głosów naraz, wyższe ciszej i krócej. */
const partials = (f: number, at: number, dur: number, ratios: [number, number][]): Voice[] =>
  ratios.map(([ratio, gain], index) => ({ f: f * ratio, at, dur: dur / (index + 1), gain: 0.16 * gain }))

const TONES: Record<Exclude<ChatTone, 'CUSTOM'>, Voice[]> = {
  CHIME: [
    { f: 784, at: 0, dur: 0.32 },
    { f: 1047, at: 0.11, dur: 0.32 },
  ],
  DROP: [{ f: 500, to: 1400, at: 0, dur: 0.16 }],
  PING: [{ f: 1568, at: 0, dur: 0.6, type: 'triangle', gain: 0.14 }],
  MARIMBA: [
    ...partials(523, 0, 0.35, [
      [1, 1],
      [4, 0.3],
    ]),
    ...partials(659, 0.13, 0.4, [
      [1, 1],
      [4, 0.3],
    ]),
  ],
  BELL: partials(830, 0, 1.3, [
    [1, 1],
    [2.76, 0.4],
    [5.4, 0.2],
  ]),
  KNOCK: [
    { f: 190, to: 120, at: 0, dur: 0.08, type: 'triangle', gain: 0.3 },
    { f: 190, to: 120, at: 0.15, dur: 0.08, type: 'triangle', gain: 0.3 },
  ],
  POP: [{ f: 300, to: 900, at: 0, dur: 0.09 }],
  BLIP: [
    { f: 988, at: 0, dur: 0.07, type: 'square', gain: 0.05 },
    { f: 1319, at: 0.08, dur: 0.09, type: 'square', gain: 0.05 },
  ],
  HARP: [523, 659, 784, 1047].map((f, index) => ({ f, at: index * 0.06, dur: 0.55, gain: 0.1 })),
  XYLOPHONE: [1047, 1319, 1568].map((f, index) => ({ f, at: index * 0.1, dur: 0.22, type: 'triangle' as const })),
  GLASS: partials(2093, 0, 0.9, [
    [1, 0.7],
    [1.5, 0.3],
  ]),
  RISE: [{ f: 440, to: 880, at: 0, dur: 0.35, gain: 0.12 }],
  DING_DONG: [
    ...partials(659, 0, 0.7, [
      [1, 1],
      [2, 0.3],
    ]),
    ...partials(523, 0.35, 0.9, [
      [1, 1],
      [2, 0.3],
    ]),
  ],
  CHIRP: [
    { f: 2000, to: 3200, at: 0, dur: 0.06, gain: 0.08 },
    { f: 2000, to: 3200, at: 0.09, dur: 0.06, gain: 0.08 },
  ],
}

export const TONE_OPTIONS: { value: Exclude<ChatTone, 'CUSTOM'>; label: string }[] = [
  { value: 'CHIME', label: 'Dwa tony' },
  { value: 'DROP', label: 'Kropla' },
  { value: 'PING', label: 'Ping' },
  { value: 'MARIMBA', label: 'Marimba' },
  { value: 'BELL', label: 'Dzwonek' },
  { value: 'KNOCK', label: 'Pukanie' },
  { value: 'POP', label: 'Bąbelek' },
  { value: 'BLIP', label: 'Blip' },
  { value: 'HARP', label: 'Arpeggio' },
  { value: 'XYLOPHONE', label: 'Ksylofon' },
  { value: 'GLASS', label: 'Szkło' },
  { value: 'RISE', label: 'Wznoszący' },
  { value: 'DING_DONG', label: 'Ding-dong' },
  { value: 'CHIRP', label: 'Ćwierk' },
]

/** Najdłużej gra własny dźwięk: powiadomienie, nie piosenka. */
const CUSTOM_MAX_MS = 5000
const STRONG_INTERVAL = 4 / 3

let audio: AudioContext | null = null

/**
 * Kontekst dźwięku. Przed pierwszym gestem na stronie przeglądarka go nie uruchomi (i ostrzega w konsoli), więc
 * powstaje tylko przy geście ({@link unlockAudio}) albo gdy strona już go miała (`userActivation`); inaczej `null`
 * i dźwięk wiadomości po prostu nie gra.
 */
function context(gesture = false): AudioContext | null {
  const allowed =
    gesture || (navigator as Navigator & { userActivation?: UserActivation }).userActivation?.hasBeenActive
  if (!audio && !allowed) return null
  if (!audio && typeof AudioContext !== 'undefined') {
    try {
      audio = new AudioContext()
    } catch {
      audio = null
    }
  }
  if (audio?.state === 'suspended') void audio.resume().catch(() => undefined)
  return audio
}

/** Przeglądarka gra dźwięk dopiero po geście na stronie: kontekst powstaje albo wznawia się przy kliknięciu. */
export function unlockAudio() {
  context(true)
}

function length(voices: Voice[]): number {
  return Math.max(...voices.map((voice) => voice.at + voice.dur))
}

function playVoices(ctx: AudioContext, voices: Voice[], offset: number) {
  const start = ctx.currentTime + 0.01 + offset
  for (const voice of voices) {
    const at = start + voice.at
    const oscillator = ctx.createOscillator()
    const gain = ctx.createGain()
    oscillator.type = voice.type ?? 'sine'
    oscillator.frequency.setValueAtTime(voice.f, at)
    if (voice.to) oscillator.frequency.exponentialRampToValueAtTime(voice.to, at + voice.dur * 0.8)
    gain.gain.setValueAtTime(0, at)
    gain.gain.linearRampToValueAtTime(voice.gain ?? 0.16, at + 0.012)
    gain.gain.exponentialRampToValueAtTime(0.0001, at + voice.dur)
    oscillator.connect(gain).connect(ctx.destination)
    oscillator.start(at)
    oscillator.stop(at + voice.dur + 0.02)
  }
}

let customPlayer: HTMLAudioElement | null = null

function playCustom(url: string) {
  customPlayer?.pause()
  const player = new Audio(url)
  customPlayer = player
  void player.play().catch(() => undefined)
  window.setTimeout(() => {
    if (customPlayer === player) player.pause()
  }, CUSTOM_MAX_MS)
}

/** Gra dźwięk wiadomości; własny bez pliku gra domyślny. */
export function playTone(tone: ChatTone, strong: boolean, customUrl?: string | null) {
  if (tone === 'CUSTOM' && customUrl) {
    playCustom(customUrl)
    return
  }
  const ctx = context()
  if (!ctx) return
  const voices = TONES[tone === 'CUSTOM' ? 'CHIME' : tone] ?? TONES.CHIME
  playVoices(ctx, voices, 0)
  if (strong) {
    const higher = voices.map((voice) => ({
      ...voice,
      f: voice.f * STRONG_INTERVAL,
      to: voice.to && voice.to * STRONG_INTERVAL,
    }))
    playVoices(ctx, higher, Math.min(length(voices), 0.5) + 0.06)
  }
}
