import { useEffect, useState, type ReactNode } from 'react'
import { ActivityIndicator, Animated, Easing, StyleSheet, View, type DimensionValue } from 'react-native'

import { useReduceMotion } from '@/lib/motion'
import { useTheme } from '@/lib/theme'

const BAND = 180
/** Dane z pamięci albo z szybkiej sieci przychodzą wcześniej, więc zaślepka nie mignie. */
const DELAY_MS = 140

/**
 * Zaślepka treści, która się wczytuje, w kształcie tego, co się pokaże, żeby ekran nie skakał. Przesuwa się po niej
 * refleks (sam transform); przy ograniczonym ruchu zamiast niego jest kręcące się kółko, bo nieruchoma zaślepka wygląda
 * jak zawieszony ekran.
 */
export function Skeleton({ children, on = 'background' }: { children: ReactNode; on?: 'background' | 'card' }) {
  const t = useTheme()
  const reduce = useReduceMotion()
  const [width, setWidth] = useState(0)
  const [shown, setShown] = useState(false)
  const [x] = useState(() => new Animated.Value(0))

  useEffect(() => {
    const timer = setTimeout(() => setShown(true), DELAY_MS)
    return () => clearTimeout(timer)
  }, [])

  useEffect(() => {
    if (reduce || !shown || width === 0) return
    const loop = Animated.loop(
      Animated.timing(x, { toValue: 1, duration: 1300, easing: Easing.inOut(Easing.quad), useNativeDriver: true }),
    )
    loop.start()
    return () => loop.stop()
  }, [reduce, shown, width, x])

  const glow = t[on]
  return (
    <View
      accessible
      accessibilityRole="progressbar"
      accessibilityLabel="Wczytuję dane"
      onLayout={(event) => setWidth(event.nativeEvent.layout.width)}
      style={{ overflow: 'hidden', opacity: shown ? 1 : 0 }}
    >
      {children}
      {reduce ? (
        <View style={[StyleSheet.absoluteFill, styles.center]}>
          <ActivityIndicator color={t.mutedText} />
        </View>
      ) : (
        <Animated.View
          pointerEvents="none"
          style={[
            styles.band,
            {
              backgroundImage: `linear-gradient(90deg, ${glow}00, ${glow}b3, ${glow}00)`,
              transform: [{ translateX: x.interpolate({ inputRange: [0, 1], outputRange: [-BAND, width] }) }],
            },
          ]}
        />
      )}
    </View>
  )
}

/** Szary prostokąt w miejscu tekstu, liczby albo kafelka. */
export function Bone({
  width = '100%',
  height = 14,
  radius = 6,
}: {
  width?: DimensionValue
  height?: number
  radius?: number
}) {
  const t = useTheme()
  return <View style={{ width, height, borderRadius: radius, backgroundColor: t.border }} />
}

const WIDTHS: DimensionValue[] = ['62%', '48%', '70%', '54%', '66%', '44%', '58%']

/** Lista w karcie: nazwa i opis po lewej, liczba po prawej. */
export function SkeletonList({ rows = 6 }: { rows?: number }) {
  const t = useTheme()
  return (
    <View style={[styles.list, { borderColor: t.border }]}>
      {Array.from({ length: rows }, (_, index) => (
        <View
          key={index}
          style={[styles.row, index > 0 && { borderTopWidth: StyleSheet.hairlineWidth, borderColor: t.border }]}
        >
          <View style={{ flex: 1, gap: 8 }}>
            <Bone width={WIDTHS[index % WIDTHS.length]} height={14} />
            <Bone width="38%" height={11} />
          </View>
          <Bone width={72} height={14} />
        </View>
      ))}
    </View>
  )
}

/** Raport: cztery kafelki sum i lista pod nimi. */
export function ReportSkeleton({ tiles = 4, rows = 6 }: { tiles?: number; rows?: number }) {
  return (
    <Skeleton>
      <View style={{ gap: 18 }}>
        {tiles > 0 ? (
          <View style={styles.tiles}>
            {Array.from({ length: tiles }, (_, index) => (
              <View key={index} style={{ flexGrow: 1, flexBasis: '45%' }}>
                <Bone height={96} radius={14} />
              </View>
            ))}
          </View>
        ) : null}
        <SkeletonList rows={rows} />
      </View>
    </Skeleton>
  )
}

const styles = StyleSheet.create({
  center: { alignItems: 'center', justifyContent: 'center' },
  band: { position: 'absolute', top: 0, bottom: 0, left: 0, width: BAND },
  list: { borderRadius: 14, borderWidth: StyleSheet.hairlineWidth, overflow: 'hidden' },
  row: { flexDirection: 'row', alignItems: 'center', gap: 16, paddingHorizontal: 14, minHeight: 64 },
  tiles: { flexDirection: 'row', flexWrap: 'wrap', gap: 10 },
})
