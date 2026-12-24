import { useCallback, useEffect, useRef, useState } from 'react'

/*
 * Nagrywanie wiadomości głosowej w przeglądarce. Najpierw M4A (AAC), bo nagrania WEBM nie odtworzy iPhone; WEBM zostaje
 * dla przeglądarek, które M4A nie zapisują (Firefox). Głośność próbkujemy w trakcie: z niej jest fala na ekranie
 * nagrywania i kształt fali w dymku.
 */

const TYPES = [
  'audio/mp4;codecs=mp4a.40.2',
  'audio/mp4',
  'audio/webm;codecs=opus',
  'audio/webm',
  'audio/ogg;codecs=opus',
]
const SAMPLE_MS = 80
/** Najdłuższe nagranie (jak na serwerze): dalej kończy się samo i czeka na wysłanie. */
export const MAX_VOICE_MS = 10 * 60_000
const MIN_VOICE_MS = 700
const WAVE_POINTS = 64

export type VoiceRecording = { file: File; durationMs: number; waveform: string }

type State = { phase: 'idle' | 'asking' | 'recording' | 'paused'; elapsedMs: number; levels: number[] }

const IDLE: State = { phase: 'idle', elapsedMs: 0, levels: [] }

export function canRecordVoice(): boolean {
  return typeof MediaRecorder !== 'undefined' && !!navigator.mediaDevices?.getUserMedia
}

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
  recorder: MediaRecorder
  stream: MediaStream
  context: AudioContext
  chunks: Blob[]
  levels: number[]
  timer: number
  /** Czas zebrany przed ostatnią pauzą i chwila wznowienia. */
  collectedMs: number
  resumedAt: number | null
}

export function useVoiceRecorder(onError: (message: string) => void) {
  const [state, setState] = useState<State>(IDLE)
  const session = useRef<Session | null>(null)
  // Rezygnacja, zanim przeglądarka zapyta o mikrofon: nagranie nie może ruszyć po odpowiedzi.
  const attempt = useRef(0)

  const release = useCallback(() => {
    attempt.current += 1
    const current = session.current
    session.current = null
    if (current) {
      window.clearInterval(current.timer)
      current.stream.getTracks().forEach((track) => track.stop())
      void current.context.close().catch(() => undefined)
    }
    setState(IDLE)
  }, [])

  const cancel = useCallback(() => {
    const current = session.current
    if (current && current.recorder.state !== 'inactive') {
      current.recorder.onstop = null
      current.recorder.stop()
    }
    release()
  }, [release])

  // Wyjście z rozmowy w trakcie nagrywania zwalnia mikrofon.
  useEffect(() => cancel, [cancel])

  const pause = useCallback(() => {
    const current = session.current
    if (!current || current.recorder.state !== 'recording') return
    current.recorder.pause()
    current.collectedMs = elapsed(current)
    current.resumedAt = null
    setState((previous) => ({ ...previous, phase: 'paused', elapsedMs: current.collectedMs }))
  }, [])

  const resume = useCallback(() => {
    const current = session.current
    if (!current || current.recorder.state !== 'paused' || current.collectedMs >= MAX_VOICE_MS) return
    current.recorder.resume()
    current.resumedAt = Date.now()
    setState((previous) => ({ ...previous, phase: 'recording' }))
  }, [])

  const start = useCallback(async () => {
    if (session.current) return
    const mine = ++attempt.current
    setState({ ...IDLE, phase: 'asking' })
    let stream: MediaStream
    try {
      stream = await navigator.mediaDevices.getUserMedia({
        audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true },
      })
    } catch (error) {
      if (mine !== attempt.current) return
      setState(IDLE)
      const name = error instanceof DOMException ? error.name : ''
      onError(
        name === 'NotFoundError'
          ? 'Ten komputer nie ma mikrofonu.'
          : name === 'NotReadableError'
            ? 'Mikrofon jest zajęty przez inny program.'
            : 'Przeglądarka nie pozwala na mikrofon. Zmień to przy adresie strony (ikona kłódki).',
      )
      return
    }
    if (mine !== attempt.current) {
      stream.getTracks().forEach((track) => track.stop())
      return
    }
    const mimeType = TYPES.find((type) => MediaRecorder.isTypeSupported(type))
    const recorder = new MediaRecorder(stream, { ...(mimeType && { mimeType }), audioBitsPerSecond: 32_000 })
    const context = new AudioContext()
    const analyser = context.createAnalyser()
    analyser.fftSize = 1024
    context.createMediaStreamSource(stream).connect(analyser)
    const samples = new Float32Array(analyser.fftSize)
    const current: Session = {
      recorder,
      stream,
      context,
      chunks: [],
      levels: [],
      collectedMs: 0,
      resumedAt: Date.now(),
      timer: window.setInterval(() => {
        if (current.recorder.state !== 'recording') return
        analyser.getFloatTimeDomainData(samples)
        const power = samples.reduce((sum, value) => sum + value * value, 0) / samples.length
        // Pierwiastek z mocy (RMS), jeszcze raz spłaszczony: cicha mowa też ma widoczne słupki.
        current.levels.push(Math.sqrt(Math.sqrt(power)))
        const elapsedMs = elapsed(current)
        setState({ phase: 'recording', elapsedMs, levels: current.levels.slice(-60) })
        if (elapsedMs >= MAX_VOICE_MS) pause()
      }, SAMPLE_MS),
    }
    recorder.ondataavailable = (event) => {
      if (event.data.size > 0) current.chunks.push(event.data)
    }
    session.current = current
    recorder.start()
    setState({ ...IDLE, phase: 'recording' })
  }, [onError, pause])

  /** Kończy nagranie; `null`, gdy było za krótkie (przypadkowe kliknięcie). */
  const finish = useCallback(async (): Promise<VoiceRecording | null> => {
    const current = session.current
    if (!current) return null
    const durationMs = Math.round(elapsed(current))
    const waveform = waveformOf(current.levels)
    await new Promise<void>((resolve) => {
      current.recorder.onstop = () => resolve()
      if (current.recorder.state === 'inactive') resolve()
      else current.recorder.stop()
    })
    const type = (current.recorder.mimeType || current.chunks[0]?.type || 'audio/webm').split(';')[0]
    const file = new File(
      current.chunks,
      `glosowa.${type === 'audio/mp4' ? 'm4a' : type === 'audio/ogg' ? 'ogg' : 'webm'}`,
      {
        type,
      },
    )
    release()
    return durationMs < MIN_VOICE_MS || file.size === 0 ? null : { file, durationMs, waveform }
  }, [release])

  return { ...state, start, pause, resume, cancel, finish }
}

function elapsed(session: Session): number {
  return session.collectedMs + (session.resumedAt === null ? 0 : Date.now() - session.resumedAt)
}
