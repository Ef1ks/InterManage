import {
  AudioQuality,
  createAudioPlayer,
  IOSOutputFormat,
  requestRecordingPermissionsAsync,
  setAudioModeAsync,
  useAudioRecorder,
  type AudioPlayer,
  type RecordingOptions,
} from 'expo-audio'
import { File } from 'expo-file-system'
import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react'
import { AppState } from 'react-native'

import { downloadAttachment } from './chat-files'
import type { ChatAttachment } from './types'

/*
 * Wiadomości głosowe w telefonie.
 *
 * Odtwarzacz jest jeden na całą aplikację: puszczenie kolejnej głosówki zatrzymuje poprzednią, a wyjście z rozmowy nie
 * przerywa słuchania (jak w WhatsAppie). Po skończonej idzie następna głosówka z rozmowy.
 *
 * Nagranie to M4A (AAC), bo odtworzą je oba systemy i przeglądarki. Głośność próbkujemy w trakcie: z niej jest fala na
 * pasku nagrywania i kształt fali w dymku (ta sama zasada co w przeglądarce, features/chat/voice-recorder.ts).
 */

export type VoicePlayback = { id: string; playing: boolean; loading: boolean; position: number; failed: boolean }

const RATES = [1, 1.5, 2]
let player: AudioPlayer | null = null
let state: VoicePlayback | null = null
let rate = 1
/** Rośnie z każdą puszczoną głosówką: pobranie, które skończyło się po przejściu do innej, nic już nie włącza. */
let turn = 0
/** Głosówki otwartej rozmowy, od najstarszej: po skończonej idzie następna. */
let queue: ChatAttachment[] = []
const listeners = new Set<() => void>()

function set(next: VoicePlayback | null) {
  state = next
  listeners.forEach((listener) => listener())
}

function patch(change: Partial<VoicePlayback>) {
  if (state) set({ ...state, ...change })
}

function release() {
  player?.remove()
  player = null
}

export function setVoiceQueue(voices: ChatAttachment[]) {
  queue = voices
}

async function start(attachment: ChatAttachment, from: number) {
  const mine = ++turn
  release()
  set({ id: attachment.id, playing: false, loading: true, position: from, failed: false })
  try {
    const uri = await downloadAttachment(attachment)
    if (mine !== turn) return
    // Głosówkę słychać też przy wyciszonym telefonie, a muzyka z innej aplikacji czeka.
    await setAudioModeAsync({ playsInSilentMode: true, allowsRecording: false, interruptionMode: 'doNotMix' })
    if (mine !== turn) return
    const created = createAudioPlayer({ uri }, { updateInterval: 100 })
    player = created
    created.addListener('playbackStatusUpdate', (status) => {
      if (mine !== turn) return
      if (status.error) {
        release()
        patch({ playing: false, loading: false, failed: true })
      } else if (status.didJustFinish) {
        release()
        patch({ playing: false, loading: false, position: 0 })
        const next = queue[queue.findIndex((voice) => voice.id === attachment.id) + 1]
        if (next && queue.some((voice) => voice.id === attachment.id)) void start(next, 0)
      } else if (status.isLoaded) {
        patch({ playing: status.playing, loading: false, ...(status.playing && { position: status.currentTime }) })
      }
    })
    created.setPlaybackRate(rate)
    if (from > 0) await created.seekTo(from)
    if (mine === turn) created.play()
  } catch {
    if (mine !== turn) return
    release()
    patch({ playing: false, loading: false, failed: true })
  }
}

/** Puszcza, zatrzymuje albo wznawia głosówkę. */
export function toggleVoice(attachment: ChatAttachment) {
  if (state?.id !== attachment.id || !player) {
    if (state?.id === attachment.id && state.loading) return
    // Po skończonej i po przesunięciu palcem zaczyna od zapamiętanego miejsca (po skończonej to początek).
    void start(attachment, state?.id === attachment.id ? state.position : 0)
    return
  }
  if (state.playing) player.pause()
  else player.play()
}

/** Przesunięcie palcem po fali: bez zmiany pauzy, a niepuszczona zaczyna od tego miejsca. */
export function seekVoice(attachment: ChatAttachment, seconds: number) {
  if (state?.id !== attachment.id || !player) {
    void start(attachment, seconds)
    return
  }
  patch({ position: seconds })
  void player.seekTo(seconds).catch(() => undefined)
}

export function nextVoiceRate() {
  rate = RATES[(RATES.indexOf(rate) + 1) % RATES.length]
  player?.setPlaybackRate(rate)
  // Nowy obiekt stanu, żeby przycisk szybkości się przerysował.
  if (state) set({ ...state })
}

export const voiceRate = () => rate

/** Nagranie głosu przerywa słuchanie (inaczej mikrofon zbiera głośnik). */
export function pauseVoice() {
  player?.pause()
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

// ---------------------------------------------------------------- nagrywanie

const OPTIONS: RecordingOptions = {
  isMeteringEnabled: true,
  extension: '.m4a',
  sampleRate: 44_100,
  numberOfChannels: 1,
  bitRate: 48_000,
  android: { outputFormat: 'mpeg4', audioEncoder: 'aac' },
  ios: { outputFormat: IOSOutputFormat.MPEG4AAC, audioQuality: AudioQuality.MEDIUM },
  web: { mimeType: 'audio/webm', bitsPerSecond: 32_000 },
}
const SAMPLE_MS = 80
/** Najdłuższe nagranie (jak na serwerze): dalej zatrzymuje się samo i czeka na wysłanie. */
export const MAX_VOICE_MS = 10 * 60_000
const MIN_VOICE_MS = 700
const WAVE_POINTS = 64

export type VoiceRecording = { uri: string; durationMs: number; waveform: string }

type RecorderState = { phase: 'idle' | 'asking' | 'recording' | 'paused'; elapsedMs: number; levels: number[] }

const IDLE: RecorderState = { phase: 'idle', elapsedMs: 0, levels: [] }

/** Kształt fali do wysłania: {@link WAVE_POINTS} słupków 0-100, najgłośniejszy na całą wysokość. */
export function waveformOf(levels: number[]): string {
  if (levels.length === 0) return ''
  const points = Math.min(WAVE_POINTS, levels.length)
  const buckets = Array.from({ length: points }, (_, index) => {
    const from = Math.floor((index * levels.length) / points)
    const to = Math.max(from + 1, Math.floor(((index + 1) * levels.length) / points))
    return Math.max(...levels.slice(from, to))
  })
  const loudest = Math.max(...buckets, 0.01)
  return buckets.map((value) => Math.round((value / loudest) * 100)).join(',')
}

type Session = {
  levels: number[]
  timer: ReturnType<typeof setInterval>
  /** Czas zebrany przed ostatnią pauzą i chwila wznowienia. */
  collectedMs: number
  resumedAt: number | null
}

const elapsed = (session: Session) =>
  session.collectedMs + (session.resumedAt === null ? 0 : Date.now() - session.resumedAt)

function deleteRecording(uri: string | null) {
  if (!uri) return
  try {
    new File(uri).delete()
  } catch {
    // Plik już zniknął.
  }
}

export function useVoiceRecorder(onError: (title: string, text?: string) => void) {
  const recorder = useAudioRecorder(OPTIONS)
  const [current, setCurrent] = useState<RecorderState>(IDLE)
  const session = useRef<Session | null>(null)
  // Rezygnacja, zanim telefon zapyta o mikrofon: nagranie nie może ruszyć po odpowiedzi.
  const attempt = useRef(0)

  /** Kończy nagrywanie i zwalnia mikrofon; oddaje plik (`null`, gdy nic się nie nagrało). */
  const stop = useCallback(async () => {
    attempt.current += 1
    const active = session.current
    session.current = null
    setCurrent(IDLE)
    if (!active) return null
    clearInterval(active.timer)
    try {
      await recorder.stop()
    } catch {
      return null
    } finally {
      void setAudioModeAsync({ playsInSilentMode: true, allowsRecording: false }).catch(() => undefined)
    }
    return recorder.uri
  }, [recorder])

  const cancel = useCallback(() => void stop().then(deleteRecording), [stop])

  const pause = useCallback(() => {
    const active = session.current
    if (!active || active.resumedAt === null) return
    recorder.pause()
    active.collectedMs = elapsed(active)
    active.resumedAt = null
    setCurrent((previous) => ({ ...previous, phase: 'paused', elapsedMs: active.collectedMs }))
  }, [recorder])

  const resume = useCallback(() => {
    const active = session.current
    if (!active || active.resumedAt !== null || active.collectedMs >= MAX_VOICE_MS) return
    recorder.record()
    active.resumedAt = Date.now()
    setCurrent((previous) => ({ ...previous, phase: 'recording' }))
  }, [recorder])

  const start = useCallback(async () => {
    if (session.current) return
    const mine = ++attempt.current
    setCurrent({ ...IDLE, phase: 'asking' })
    try {
      const permission = await requestRecordingPermissionsAsync()
      if (mine !== attempt.current) return
      if (!permission.granted) {
        setCurrent(IDLE)
        onError('Brak zgody na mikrofon', 'Zezwól aplikacji na mikrofon w ustawieniach telefonu.')
        return
      }
      pauseVoice()
      await setAudioModeAsync({ playsInSilentMode: true, allowsRecording: true, interruptionMode: 'doNotMix' })
      await recorder.prepareToRecordAsync()
      if (mine !== attempt.current) {
        await recorder.stop().catch(() => undefined)
        deleteRecording(recorder.uri)
        return
      }
      recorder.record()
      const active: Session = {
        levels: [],
        collectedMs: 0,
        resumedAt: Date.now(),
        timer: setInterval(() => {
          if (active.resumedAt === null) return
          // Decybele od -160 do 0: głośność liniowo i jeszcze raz spłaszczona, żeby cicha mowa miała widoczne słupki.
          const decibels = recorder.getStatus().metering ?? -160
          active.levels.push(Math.sqrt(10 ** (decibels / 20)))
          const elapsedMs = elapsed(active)
          setCurrent({ phase: 'recording', elapsedMs, levels: active.levels.slice(-48) })
          if (elapsedMs >= MAX_VOICE_MS) pause()
        }, SAMPLE_MS),
      }
      session.current = active
      setCurrent({ ...IDLE, phase: 'recording' })
    } catch {
      if (mine !== attempt.current) return
      setCurrent(IDLE)
      onError('Nie udało się zacząć nagrywania', 'Mikrofon może być zajęty przez rozmowę albo inną aplikację.')
    }
  }, [recorder, onError, pause])

  /** Kończy nagranie; `null`, gdy było za krótkie (przypadkowe dotknięcie). */
  const finish = useCallback(async (): Promise<VoiceRecording | null> => {
    const active = session.current
    if (!active) {
      await stop()
      return null
    }
    const durationMs = Math.round(elapsed(active))
    const waveform = waveformOf(active.levels)
    const uri = await stop()
    if (durationMs < MIN_VOICE_MS || !uri) {
      deleteRecording(uri)
      return null
    }
    return { uri, durationMs, waveform }
  }, [stop])

  // Wyjście z aplikacji zatrzymuje nagrywanie na pauzie, a wyjście z rozmowy zwalnia mikrofon.
  useEffect(() => {
    const subscription = AppState.addEventListener('change', (next) => {
      if (next !== 'active') pause()
    })
    return () => subscription.remove()
  }, [pause])
  useEffect(
    () => () => {
      attempt.current += 1
      if (session.current) clearInterval(session.current.timer)
      session.current = null
    },
    [],
  )

  return { ...current, start, pause, resume, cancel, finish }
}
