import { useMemo, useRef } from 'react'
import { MicIcon, PauseIcon, PlayIcon, SendHorizonalIcon, Trash2Icon } from 'lucide-react'

import { UserAvatar } from '@/components/UserAvatar'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

import { duration } from './format'
import { nextVoiceRate, seekVoice, toggleVoice, useVoicePlayback, voiceRate } from './voice-player'

const BARS = 40
const FLAT = Array.from({ length: BARS }, () => 12)

function wavePoints(waveform: string | null | undefined): number[] {
  const points = (waveform ?? '').split(',').map(Number).filter(Number.isFinite)
  if (points.length < 2) return FLAT
  if (points.length >= BARS) return points
  // Krótkie nagranie ma mało próbek: wartości pośrednie, żeby kreski były tak samo cienkie jak w długim.
  return FLAT.map((_, index) => {
    const at = (index * (points.length - 1)) / (BARS - 1)
    const left = Math.floor(at)
    const next = points[Math.min(left + 1, points.length - 1)]
    return points[left] + (next - points[left]) * (at - left)
  })
}

type Props = {
  /** Załącznik na serwerze; bez niego (jeszcze w kolejce) nie da się odtworzyć. */
  attachmentId: string | null
  durationMs: number | null | undefined
  waveform: string | null | undefined
  author: { name: string; avatarUrl: string | null }
}

/** Wiadomość głosowa w dymku: zdjęcie osoby, odtwórz, fala (klik przewija) i długość; w trakcie słuchania szybkość. */
export function VoiceMessage({ attachmentId, durationMs, waveform, author }: Props) {
  const playback = useVoicePlayback(attachmentId ?? '')
  const points = useMemo(() => wavePoints(waveform), [waveform])
  const wave = useRef<HTMLSpanElement>(null)
  const total = (durationMs ?? 0) / 1000
  const position = playback?.position ?? 0
  const progress = total > 0 ? Math.min(1, position / total) : 0
  const started = playback !== null && (playback.playing || position > 0)

  const seek = (clientX: number) => {
    const box = wave.current?.getBoundingClientRect()
    if (!attachmentId || !box || total <= 0) return
    seekVoice(attachmentId, Math.min(Math.max((clientX - box.left) / box.width, 0), 0.999) * total)
  }

  return (
    <span
      data-voice={attachmentId ?? undefined}
      className="flex w-[min(19rem,62vw)] max-w-full items-center gap-2 py-1 not-italic"
    >
      <span className="relative shrink-0">
        {started ? (
          <button
            type="button"
            onClick={nextVoiceRate}
            aria-label={`Szybkość odtwarzania: ${voiceRate()}`}
            className="flex h-6 w-10 items-center justify-center rounded-full bg-black/12 text-xs font-semibold tabular-nums hover:bg-black/20 dark:bg-white/15 dark:hover:bg-white/25"
          >
            {String(voiceRate()).replace('.', ',')}×
          </button>
        ) : (
          <>
            <UserAvatar name={author.name} url={author.avatarUrl} className="size-10 text-sm" />
            <MicIcon
              aria-hidden
              className="absolute -right-1 bottom-0 size-4 rounded-full bg-chat-accent p-0.5 text-chat-accent-foreground"
            />
          </>
        )}
      </span>
      <button
        type="button"
        disabled={!attachmentId}
        onClick={() => attachmentId && toggleVoice(attachmentId)}
        aria-label={playback?.playing ? 'Zatrzymaj' : 'Odtwórz wiadomość głosową'}
        className="flex size-9 shrink-0 items-center justify-center rounded-full transition-[background-color,scale] duration-100 hover:bg-black/8 active:scale-95 disabled:opacity-40 motion-reduce:transition-none dark:hover:bg-white/10 [&_svg]:size-5"
      >
        {playback?.playing ? (
          <PauseIcon className="fill-current" />
        ) : (
          <PlayIcon className="translate-x-px fill-current" />
        )}
      </button>
      <span className="min-w-0 flex-1">
        <span
          ref={wave}
          role="slider"
          tabIndex={attachmentId ? 0 : -1}
          aria-label="Miejsce w nagraniu"
          aria-valuemin={0}
          aria-valuemax={Math.round(total)}
          aria-valuenow={Math.round(position)}
          aria-valuetext={duration(position * 1000)}
          onPointerDown={(event) => {
            if (event.button !== 0) return
            event.currentTarget.setPointerCapture(event.pointerId)
            seek(event.clientX)
          }}
          onPointerMove={(event) => {
            if (event.currentTarget.hasPointerCapture(event.pointerId)) seek(event.clientX)
          }}
          onKeyDown={(event) => {
            if (!attachmentId || (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight')) return
            event.preventDefault()
            const step = event.key === 'ArrowRight' ? 5 : -5
            seekVoice(attachmentId, Math.min(Math.max(position + step, 0), Math.max(total - 0.1, 0)))
          }}
          className="relative flex h-7 cursor-pointer touch-none items-center gap-px rounded-sm outline-none select-none focus-visible:ring-2 focus-visible:ring-ring"
        >
          {points.map((point, index) => (
            <span
              key={index}
              className={cn(
                'min-w-0 flex-1 rounded-full',
                started && index / points.length < progress ? 'bg-chat-tick' : 'bg-foreground/30',
              )}
              style={{ height: `${Math.max(10, point)}%` }}
            />
          ))}
          <span
            aria-hidden
            className={cn('absolute size-3 -translate-x-1/2 rounded-full bg-chat-tick', !started && 'opacity-0')}
            style={{ left: `${progress * 100}%` }}
          />
        </span>
        <span className="block text-[0.7rem] leading-tight text-chat-meta tabular-nums">
          {playback?.failed ? 'Nie udało się odtworzyć' : duration(started ? position * 1000 : durationMs)}
        </span>
      </span>
    </span>
  )
}

/** Pasek nagrywania zamiast pola wiadomości: usuń, czas i fala na żywo, pauza, wyślij. */
export function VoiceRecorderBar({
  phase,
  elapsedMs,
  levels,
  onCancel,
  onPause,
  onResume,
  onSend,
}: {
  phase: 'asking' | 'recording' | 'paused'
  elapsedMs: number
  levels: number[]
  onCancel: () => void
  onPause: () => void
  onResume: () => void
  onSend: () => void
}) {
  return (
    <div className="flex h-11 items-center gap-2" role="group" aria-label="Nagrywanie wiadomości głosowej">
      <Button variant="ghost" size="icon-lg" aria-label="Usuń nagranie" title="Usuń nagranie (Esc)" onClick={onCancel}>
        <Trash2Icon />
      </Button>
      {phase === 'asking' ? (
        <span className="flex-1 text-sm text-muted-foreground">Zezwól przeglądarce na mikrofon…</span>
      ) : (
        <>
          <span
            aria-hidden
            className={cn('size-2.5 shrink-0 rounded-full bg-red-600', phase === 'recording' && 'chat-recording-dot')}
          />
          <span className="w-10 shrink-0 text-sm tabular-nums" role="timer">
            {duration(elapsedMs)}
          </span>
          <span aria-hidden className="flex h-7 min-w-0 flex-1 items-center justify-end gap-0.5 overflow-hidden">
            {levels.map((level, index) => (
              <span
                key={index}
                className="w-0.75 shrink-0 rounded-full bg-muted-foreground/70"
                style={{ height: `${Math.min(100, Math.max(10, level * 160))}%` }}
              />
            ))}
          </span>
          <Button
            variant="ghost"
            size="icon-lg"
            aria-label={phase === 'recording' ? 'Wstrzymaj nagrywanie' : 'Nagrywaj dalej'}
            title={phase === 'recording' ? 'Wstrzymaj' : 'Nagrywaj dalej'}
            onClick={phase === 'recording' ? onPause : onResume}
          >
            {phase === 'recording' ? <PauseIcon /> : <MicIcon className="text-red-600 dark:text-red-400" />}
          </Button>
        </>
      )}
      <ChatSendButton label="Wyślij nagranie" disabled={phase === 'asking'} onClick={onSend}>
        <SendHorizonalIcon />
      </ChatSendButton>
    </div>
  )
}

/** Zielony okrągły przycisk po prawej stronie pola (wyślij, zapisz zmianę). */
export function ChatSendButton({
  label,
  disabled,
  loading,
  onClick,
  children,
}: {
  label: string
  disabled?: boolean
  loading?: boolean
  onClick: () => void
  children: React.ReactNode
}) {
  return (
    <Button
      size="icon-lg"
      className="size-10 rounded-full bg-chat-accent text-chat-accent-foreground hover:bg-chat-accent-hover [&_svg:not([class*='size-'])]:size-5"
      aria-label={label}
      title={label}
      disabled={disabled}
      loading={loading}
      onClick={onClick}
    >
      {children}
    </Button>
  )
}
