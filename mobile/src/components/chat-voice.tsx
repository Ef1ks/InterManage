import { useMemo, useState } from 'react'
import { ActivityIndicator, Pressable, StyleSheet, Text, View, type GestureResponderEvent } from 'react-native'

import { Avatar } from '@/components/Avatar'
import { MicIcon, PauseIcon, PlayIcon, TrashIcon } from '@/components/icons'
import { duration } from '@/lib/chat-format'
import type { ChatColors } from '@/lib/chat-themes'
import { nextVoiceRate, seekVoice, toggleVoice, useVoicePlayback, voiceRate } from '@/lib/chat-voice'
import type { Theme } from '@/lib/theme'
import type { ChatAttachment } from '@/lib/types'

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

/** Wiadomość głosowa w dymku: zdjęcie osoby, odtwórz, fala (palec przewija) i długość; w trakcie słuchania szybkość. */
export function VoiceMessage({
  attachment,
  durationMs,
  waveform,
  author,
  colors: c,
  onLongPress,
}: {
  /** Załącznik na serwerze; bez niego (jeszcze w kolejce) nie da się odtworzyć. */
  attachment: ChatAttachment | null
  durationMs: number | null | undefined
  waveform: string | null | undefined
  author: { name: string; avatarUrl: string | null }
  colors: ChatColors
  onLongPress?: () => void
}) {
  const playback = useVoicePlayback(attachment?.id ?? '')
  const points = useMemo(() => wavePoints(waveform), [waveform])
  const [width, setWidth] = useState(0)
  const total = (durationMs ?? 0) / 1000
  const position = playback?.position ?? 0
  const progress = total > 0 ? Math.min(1, position / total) : 0
  const started = playback !== null && (playback.playing || position > 0)

  const seek = (event: GestureResponderEvent) => {
    if (!attachment || width <= 0 || total <= 0) return
    const share = Math.min(Math.max(event.nativeEvent.locationX / width, 0), 0.999)
    seekVoice(attachment, share * total)
  }

  return (
    <View style={styles.voice}>
      {started ? (
        <Pressable
          onPress={nextVoiceRate}
          accessibilityRole="button"
          accessibilityLabel={`Szybkość odtwarzania: ${voiceRate()}`}
          hitSlop={8}
          style={({ pressed }) => [styles.rate, { backgroundColor: c.insetOut, opacity: pressed ? 0.6 : 1 }]}
        >
          <Text style={{ color: c.text, fontSize: 12.5, fontWeight: '700' }}>
            {String(voiceRate()).replace('.', ',')}×
          </Text>
        </Pressable>
      ) : (
        <View>
          <Avatar name={author.name} size={40} url={author.avatarUrl} />
          <View style={[styles.micBadge, { backgroundColor: c.accent }]}>
            <MicIcon color={c.accentText} size={11} strokeWidth={2.5} />
          </View>
        </View>
      )}
      <Pressable
        disabled={!attachment}
        onPress={() => attachment && toggleVoice(attachment)}
        onLongPress={onLongPress}
        delayLongPress={350}
        accessibilityRole="button"
        accessibilityLabel={playback?.playing ? 'Zatrzymaj' : 'Odtwórz wiadomość głosową'}
        hitSlop={8}
        style={({ pressed }) => [styles.play, { opacity: attachment ? (pressed ? 0.6 : 1) : 0.4 }]}
      >
        {playback?.loading ? (
          <ActivityIndicator color={c.text} />
        ) : playback?.playing ? (
          <PauseIcon color={c.text} fill={c.text} size={24} />
        ) : (
          <PlayIcon color={c.text} fill={c.text} size={24} />
        )}
      </Pressable>
      <View style={{ flex: 1 }}>
        <View
          onLayout={(event) => setWidth(event.nativeEvent.layout.width)}
          onStartShouldSetResponder={() => attachment !== null}
          // Przewijanie palcem po fali ma pierwszeństwo przed gestem odpowiedzi na dymku.
          onResponderTerminationRequest={() => false}
          onResponderGrant={seek}
          onResponderMove={seek}
          accessible
          accessibilityRole="adjustable"
          accessibilityLabel="Miejsce w nagraniu"
          accessibilityValue={{ text: duration(position * 1000) }}
          accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
          onAccessibilityAction={(event) => {
            if (!attachment) return
            const step = event.nativeEvent.actionName === 'increment' ? 5 : -5
            seekVoice(attachment, Math.min(Math.max(position + step, 0), Math.max(total - 0.1, 0)))
          }}
          style={styles.wave}
        >
          {points.map((point, index) => (
            <View
              key={index}
              pointerEvents="none"
              style={{
                flex: 1,
                borderRadius: 2,
                height: `${Math.max(10, point)}%`,
                backgroundColor: started && index / points.length < progress ? c.tick : c.meta,
                opacity: started && index / points.length < progress ? 1 : 0.55,
              }}
            />
          ))}
          {started ? (
            <View
              pointerEvents="none"
              style={[styles.knob, { backgroundColor: c.tick, transform: [{ translateX: progress * width - 6 }] }]}
            />
          ) : null}
        </View>
        <Text style={[styles.time, { color: c.meta }]}>
          {playback?.failed ? 'Nie udało się odtworzyć' : duration(started ? position * 1000 : durationMs)}
        </Text>
      </View>
    </View>
  )
}

/** Fala na żywo w trakcie nagrywania. */
function LiveWave({ levels, color }: { levels: number[]; color: string }) {
  return (
    <View style={styles.live} accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
      {levels.map((level, index) => (
        <View
          key={index}
          style={{
            width: 3,
            borderRadius: 2,
            backgroundColor: color,
            height: `${Math.min(100, Math.max(10, level * 160))}%`,
          }}
        />
      ))}
    </View>
  )
}

/**
 * Pasek nagrywania zamiast pola wiadomości. W trakcie trzymania mikrofonu podpowiada przesunięcie (w lewo rezygnuje),
 * a przy nagraniu bez trzymania ma kosz i pauzę.
 */
export function RecordingBar({
  phase,
  elapsedMs,
  levels,
  holding,
  theme: t,
  onCancel,
  onPause,
  onResume,
}: {
  phase: 'asking' | 'recording' | 'paused'
  elapsedMs: number
  levels: number[]
  holding: boolean
  theme: Theme
  onCancel: () => void
  onPause: () => void
  onResume: () => void
}) {
  return (
    <View style={[styles.bar, { backgroundColor: t.card }]}>
      {holding ? null : (
        <Pressable
          onPress={onCancel}
          accessibilityRole="button"
          accessibilityLabel="Usuń nagranie"
          hitSlop={6}
          style={({ pressed }) => [styles.barButton, { opacity: pressed ? 0.6 : 1 }]}
        >
          <TrashIcon color={t.mutedText} size={20} />
        </Pressable>
      )}
      {phase === 'asking' ? (
        <Text style={{ flex: 1, color: t.mutedText, fontSize: 14, paddingLeft: 8 }}>Włączam mikrofon…</Text>
      ) : (
        <>
          <View style={[styles.dot, { opacity: phase === 'paused' ? 0.35 : 1 }, holding ? { marginLeft: 14 } : null]} />
          <Text accessibilityRole="timer" style={[styles.elapsed, { color: t.text }]}>
            {duration(elapsedMs)}
          </Text>
          {holding ? (
            <Text numberOfLines={1} style={{ flex: 1, textAlign: 'center', color: t.mutedText, fontSize: 14 }}>
              ‹ Przesuń, żeby anulować
            </Text>
          ) : (
            <>
              <LiveWave levels={levels} color={t.mutedText} />
              <Pressable
                onPress={phase === 'recording' ? onPause : onResume}
                accessibilityRole="button"
                accessibilityLabel={phase === 'recording' ? 'Wstrzymaj nagrywanie' : 'Nagrywaj dalej'}
                hitSlop={6}
                style={({ pressed }) => [styles.barButton, { opacity: pressed ? 0.6 : 1 }]}
              >
                {phase === 'recording' ? (
                  <PauseIcon color={t.text} size={22} />
                ) : (
                  <MicIcon color={t.danger} size={22} />
                )}
              </Pressable>
            </>
          )}
        </>
      )}
    </View>
  )
}

const styles = StyleSheet.create({
  voice: { flexDirection: 'row', alignItems: 'center', gap: 8, width: 252, maxWidth: '100%', paddingVertical: 3 },
  rate: { width: 40, height: 26, borderRadius: 13, alignItems: 'center', justifyContent: 'center' },
  micBadge: {
    position: 'absolute',
    right: -4,
    bottom: -1,
    width: 18,
    height: 18,
    borderRadius: 9,
    alignItems: 'center',
    justifyContent: 'center',
  },
  play: { width: 32, height: 40, alignItems: 'center', justifyContent: 'center' },
  wave: { height: 28, flexDirection: 'row', alignItems: 'center', gap: 1 },
  knob: { position: 'absolute', left: 0, width: 12, height: 12, borderRadius: 6 },
  time: { fontSize: 11.5, lineHeight: 14, fontVariant: ['tabular-nums'] },
  bar: { flex: 1, minHeight: 46, borderRadius: 23, flexDirection: 'row', alignItems: 'center', gap: 6 },
  barButton: { width: 44, height: 46, alignItems: 'center', justifyContent: 'center' },
  dot: { width: 10, height: 10, borderRadius: 5, backgroundColor: '#dc2626' },
  elapsed: { fontSize: 15, minWidth: 42, fontVariant: ['tabular-nums'] },
  live: {
    flex: 1,
    height: 26,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'flex-end',
    gap: 2,
    overflow: 'hidden',
  },
})
