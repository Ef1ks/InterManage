import { useSyncExternalStore } from 'react'

import { imageViewUrl } from './api'

/*
 * Jeden odtwarzacz wiadomości głosowych na całą aplikację: puszczenie kolejnej zatrzymuje poprzednią, a przejście do
 * innej rozmowy nie przerywa słuchania (jak w WhatsAppie). Po skończonej idzie następna głosówka z rozmowy.
 */

export type VoicePlayback = { id: string; playing: boolean; position: number; failed: boolean }

const RATES = [1, 1.5, 2]
let audio: HTMLAudioElement | null = null
let state: VoicePlayback | null = null
let rate = 1
let frame = 0
const listeners = new Set<() => void>()

function set(next: VoicePlayback | null) {
  state = next
  listeners.forEach((listener) => listener())
}

function patch(change: Partial<VoicePlayback>) {
  if (state) set({ ...state, ...change })
}

/** Położenie co klatkę: `timeupdate` przychodzi 4 razy na sekundę i kropka na fali skakała. */
function follow() {
  cancelAnimationFrame(frame)
  const step = () => {
    if (!audio || !state?.playing) return
    patch({ position: audio.currentTime })
    frame = requestAnimationFrame(step)
  }
  frame = requestAnimationFrame(step)
}

function element(): HTMLAudioElement {
  if (audio) return audio
  const created = new Audio()
  created.preload = 'auto'
  created.onplay = () => {
    patch({ playing: true })
    follow()
  }
  created.onpause = () => patch({ playing: false })
  created.onended = () => {
    const finished = state?.id
    patch({ playing: false, position: 0 })
    const next = finished ? nextVoice(finished) : null
    if (next) toggleVoice(next)
  }
  created.onerror = () => patch({ playing: false, failed: true })
  audio = created
  return created
}

/** Następna głosówka na ekranie rozmowy po skończonej; po tekście albo zdjęciu dalej też (kolejność rozmowy). */
function nextVoice(id: string): string | null {
  const all = Array.from(document.querySelectorAll<HTMLElement>('[data-voice]'), (item) => item.dataset.voice ?? '')
  const index = all.indexOf(id)
  return index >= 0 ? (all[index + 1] ?? null) : null
}

/** {@code from}: sekunda, od której zacząć (klik w falę); bez niej od miejsca zatrzymania. */
export function toggleVoice(id: string, from?: number) {
  const player = element()
  if (state?.id !== id) {
    player.src = imageViewUrl(id)
    set({ id, playing: false, position: from ?? 0, failed: false })
  } else if (state.playing && from === undefined) {
    player.pause()
    return
  } else if (state.failed) {
    patch({ failed: false })
    player.load()
  }
  player.playbackRate = rate
  if (from !== undefined) player.currentTime = from
  void player.play().catch(() => patch({ playing: false }))
}

/** Przesunięcie w puszczonej głosówce, bez zmiany pauzy. */
export function seekVoice(id: string, seconds: number) {
  if (state?.id !== id || !audio) {
    toggleVoice(id, seconds)
    return
  }
  audio.currentTime = seconds
  patch({ position: seconds })
}

export function nextVoiceRate() {
  rate = RATES[(RATES.indexOf(rate) + 1) % RATES.length]
  if (audio) audio.playbackRate = rate
  // Nowy obiekt stanu, żeby przyciski szybkości się przerysowały.
  if (state) set({ ...state })
}

export const voiceRate = () => rate

/** Nagranie głosu przerywa słuchanie (inaczej mikrofon zbiera głośnik). */
export function pauseVoice() {
  audio?.pause()
}

/** Stan odtwarzania tej głosówki; `null`, gdy gra inna albo żadna. */
export function useVoicePlayback(id: string): VoicePlayback | null {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => (state?.id === id ? state : null),
  )
}
