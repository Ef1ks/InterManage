import { useIsFocused } from 'expo-router/react-navigation'
import { useEffect, useState, useSyncExternalStore } from 'react'
import { Alert, Animated, Easing, Pressable, StyleSheet, Text, View } from 'react-native'

import { ApiError } from '@/lib/api'
import { useReduceMotion } from '@/lib/motion'

/*
 * Krótki pasek na dole ekranu: potwierdza czynność i daje ją cofnąć („Przywróć”), bez okna do zamykania. Nowy zastępuje
 * poprzedni. Pasek rysuje ekran, który jest na wierzchu (`SnackHost`), więc zostaje po powrocie z innego ekranu.
 */

type Snack = { id: number; text: string; detail?: string; action?: { label: string; run: () => void } }

const SHOWN_MS = 5_000
/** Z przyciskiem („Przywróć”, „Cofnij”) dłużej, żeby dało się zdążyć. */
const ACTION_MS = 8_000
let current: Snack | null = null
let nextId = 1
let timer: ReturnType<typeof setTimeout> | undefined
const listeners = new Set<() => void>()

function set(snack: Snack | null) {
  current = snack
  listeners.forEach((listener) => listener())
}

export function showSnack(text: string, options: Omit<Snack, 'id' | 'text'> & { durationMs?: number } = {}) {
  const { durationMs = options.action ? ACTION_MS : SHOWN_MS, ...rest } = options
  clearTimeout(timer)
  set({ id: nextId++, text, ...rest })
  timer = setTimeout(() => set(null), durationMs)
}

/** Błąd mutacji jako okno z komunikatem serwera. */
export const showError = (title: string) => (error: unknown) =>
  Alert.alert(title, error instanceof ApiError ? error.message : undefined)

export function SnackHost({ bottom }: { bottom: number }) {
  const snack = useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => current,
  )
  const focused = useIsFocused()
  if (!snack || !focused) return null
  return (
    <View pointerEvents="box-none" style={[styles.host, { bottom }]}>
      <SnackCard key={snack.id} snack={snack} />
    </View>
  )
}

function SnackCard({ snack }: { snack: Snack }) {
  const reduceMotion = useReduceMotion()
  const [shown] = useState(() => new Animated.Value(0))
  useEffect(() => {
    const animation = Animated.timing(shown, {
      toValue: 1,
      duration: 200,
      easing: Easing.bezier(0.23, 1, 0.32, 1),
      useNativeDriver: true,
    })
    animation.start()
    return () => animation.stop()
  }, [shown])
  return (
    <Animated.View
      accessibilityLiveRegion="polite"
      style={[
        styles.card,
        {
          opacity: shown,
          transform: reduceMotion
            ? []
            : [{ translateY: shown.interpolate({ inputRange: [0, 1], outputRange: [12, 0] }) }],
        },
      ]}
    >
      <View style={{ flex: 1 }}>
        <Text style={styles.text}>{snack.text}</Text>
        {snack.detail ? <Text style={styles.detail}>{snack.detail}</Text> : null}
      </View>
      {snack.action ? (
        <Pressable
          onPress={() => {
            clearTimeout(timer)
            set(null)
            snack.action?.run()
          }}
          accessibilityRole="button"
          hitSlop={12}
          style={({ pressed }) => ({ opacity: pressed ? 0.6 : 1, paddingVertical: 4 })}
        >
          <Text style={styles.action}>{snack.action.label}</Text>
        </Pressable>
      ) : null}
    </Animated.View>
  )
}

const styles = StyleSheet.create({
  host: { position: 'absolute', left: 12, right: 12 },
  card: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 16,
    borderRadius: 12,
    backgroundColor: '#292524',
    paddingHorizontal: 16,
    paddingVertical: 12,
    boxShadow: '0 4px 14px rgba(0, 0, 0, 0.28)',
  },
  text: { color: '#fafaf9', fontSize: 14, lineHeight: 19 },
  detail: { color: '#d6d3d1', fontSize: 12.5, lineHeight: 17, marginTop: 1 },
  action: { color: '#4ade80', fontSize: 14, fontWeight: '700' },
})
