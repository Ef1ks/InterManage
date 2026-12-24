import * as Haptics from 'expo-haptics'
import { useEffect, useRef, useState } from 'react'
import {
  Animated,
  Easing,
  Pressable,
  StyleSheet,
  Text,
  View,
  type AccessibilityActionEvent,
  type GestureResponderEvent,
  type LayoutChangeEvent,
} from 'react-native'

import { Bone, Skeleton } from '@/components/Skeleton'
import { Button, Card, Muted } from '@/components/ui'
import { shortDate } from '@/lib/format'
import { useReduceMotion } from '@/lib/motion'
import { useDashboardSettings, useReportsOverview, useStoreHistory } from '@/lib/queries'
import { useTheme, type Theme } from '@/lib/theme'
import type { DashboardChartMetric, SalesHistory } from '@/lib/types'
import {
  axisMetric,
  changePercent,
  compactMetric,
  formatChange,
  formatMetric,
  hasNoSales,
  METRICS,
  metricValue,
  storeWindow,
  TREND_WEEKS,
  WEEKDAYS_SHORT,
  weekdayIndex,
} from '@/lib/week'

const PLOT = 156
/** Miejsce na kwoty osi z lewej, żeby nie zasłaniały słupków poniedziałku. */
const AXIS = 44
const EASE_OUT = Easing.bezier(0.23, 1, 0.32, 1)
const DURATION = 480
const STAGGER = 40

/**
 * Wyniki sklepu na ekranie głównym (na razie tylko właściciel), jak panel na pulpicie w przeglądarce: tydzień pon.-niedz.
 * z ostatnim dniem ze sprzedażą (dni po nim są puste) wobec tych samych dni tygodnia rok temu, dwa wykresy nałożone na siebie i pasek trendu z 12 tygodni.
 * Co pokazuje wykres, wybiera się w panelu konta. `titled = false`: nazwa sklepu stoi już nad kartą.
 */
export function StoreResultsCard({
  storeId,
  storeNumber,
  titled = true,
}: {
  storeId: string
  storeNumber: string
  titled?: boolean
}) {
  const t = useTheme()
  const { overview, current, yearAgo, metric, lastSaleDate, pending } = useStoreSales(storeId)
  const label = METRICS.find((item) => item.value === metric)?.label ?? ''

  let body
  if (pending) {
    body = <ResultsSkeleton />
  } else if (overview.isError || current.isError || yearAgo.isError) {
    const failed = [overview, current, yearAgo].filter((query) => query.isError)
    body = (
      <View style={{ gap: 12 }}>
        <Muted style={{ fontSize: 14 }}>Nie udało się wczytać sprzedaży.</Muted>
        <Button
          title="Spróbuj ponownie"
          variant="secondary"
          loading={failed.some((query) => query.isFetching)}
          onPress={() => failed.forEach((query) => void query.refetch())}
        />
      </View>
    )
  } else if (!lastSaleDate || !current.data || !yearAgo.data) {
    body = <Muted>Sklep nie ma jeszcze wgranej sprzedaży.</Muted>
  } else {
    body = <Results metric={metric} current={current.data} yearAgo={yearAgo.data} lastSaleDate={lastSaleDate} />
  }

  return (
    <Card style={styles.card}>
      <View style={{ gap: 2 }}>
        {titled ? <Text style={[styles.title, { color: t.text }]}>Wyniki sklepu {storeNumber}</Text> : null}
        <Muted>{label} · tydzień pon.–niedz. wobec roku temu</Muted>
      </View>
      {body}
    </Card>
  )
}

/** Sprzedaż sklepu do karty i do wiersza na liście sklepów; te same zapytania, więc drugie użycie ma je z pamięci. */
function useStoreSales(storeId: string) {
  const overview = useReportsOverview(storeId)
  const settings = useDashboardSettings()
  const metric: DashboardChartMetric = settings.data?.salesChartMetric ?? 'SALES'
  const lastSaleDate = overview.data?.lastSaleDate ?? null
  const range = lastSaleDate ? storeWindow(lastSaleDate) : null
  const current = useStoreHistory(storeId, range?.current ?? null)
  const yearAgo = useStoreHistory(storeId, range?.yearAgo ?? null)
  const pending = overview.isPending || (range !== null && (current.isPending || yearAgo.isPending))
  return { overview, current, yearAgo, metric, lastSaleDate, pending }
}

/** Sklep w jednym wierszu: wynik tygodnia i zmiana wobec roku temu; dotknięcie przewija do jego wyników. */
export function StoreWeekRow({
  store,
  current: isCurrent,
  last,
  onPress,
}: {
  store: { id: string; number: string; name: string }
  current: boolean
  last: boolean
  onPress: () => void
}) {
  const t = useTheme()
  const { current, yearAgo, metric, lastSaleDate, pending } = useStoreSales(store.id)
  const weeks =
    lastSaleDate && current.data && yearAgo.data ? weeklyChanges(metric, current.data, yearAgo.data, lastSaleDate) : []
  const week = weeks.at(-1)
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      style={({ pressed }) => [
        styles.storeRow,
        { borderColor: t.border },
        last && { borderBottomWidth: 0 },
        pressed && { backgroundColor: t.muted },
      ]}
    >
      <View style={{ flex: 1, gap: 2 }}>
        <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }} numberOfLines={2}>
          {store.number} {store.name}
        </Text>
        <Muted>
          {week ? `${shortDate(week.from)} – ${shortDate(week.through)}` : pending ? 'wczytuję…' : 'bez sprzedaży'}
          {isCurrent ? ' · bieżący sklep' : ''}
        </Muted>
      </View>
      {week ? (
        <View style={{ alignItems: 'flex-end', gap: 3 }}>
          <Text style={{ color: t.text, fontSize: 16, fontWeight: '700', fontVariant: ['tabular-nums'] }}>
            {formatMetric(metric, week.now)}
          </Text>
          {week.change != null ? (
            <Text
              style={{
                color: week.change >= 0 ? t.up : t.danger,
                fontSize: 13,
                fontWeight: '600',
                fontVariant: ['tabular-nums'],
              }}
            >
              {week.change >= 0 ? '▲ ' : '▼ '}
              {formatChange(week.change)}
            </Text>
          ) : null}
        </View>
      ) : null}
    </Pressable>
  )
}

/** Wysokość jak gotowej karty, żeby treść pod nią nie skakała. */
function ResultsSkeleton() {
  return (
    <Skeleton on="card">
      <View style={{ gap: 18 }}>
        <View style={{ gap: 10 }}>
          <Bone width="46%" height={12} />
          <Bone width="68%" height={34} radius={8} />
          <Bone width="40%" height={12} />
        </View>
        <Bone height={STRIP_HEIGHT + 40} radius={8} />
        <Bone height={PLOT} radius={8} />
        <Bone height={52} radius={10} />
      </View>
    </Skeleton>
  )
}

/**
 * {@code through}: ostatni policzony dzień (w tygodniu w toku ostatni dzień ze sprzedażą). {@code skipped}: dni
 * pominięte w zmianie %, bo one albo ich odpowiednik rok temu nie mają sprzedaży.
 */
type Week = {
  from: string
  to: string
  through: string
  now: number
  before: number
  change: number | null
  skipped: string[]
}

/**
 * Jak w przeglądarce: zmiana liczy się tylko z par dni, w których obie strony mają sprzedaż, więc zamknięte święto
 * (np. 1.11) nie zabiera tygodniowi porównania. Sumy są pełne. Dni po ostatnim dniu ze sprzedażą (tydzień w toku)
 * nie liczą się wcale, także rok temu.
 */
function weeklyChanges(
  metric: DashboardChartMetric,
  current: SalesHistory,
  yearAgo: SalesHistory,
  lastSaleDate: string,
): Week[] {
  const weeks: Week[] = []
  for (let start = 0; start + 7 <= current.days.length; start += 7) {
    const all = current.days.slice(start, start + 7)
    const days = all.filter((day) => day.date <= lastSaleDate)
    if (days.length === 0) continue
    const before = yearAgo.days.slice(start, start + days.length)
    const now = days.reduce((sum, day) => sum + metricValue(metric, day.figures), 0)
    const then = before.reduce((sum, day) => sum + metricValue(metric, day.figures), 0)
    let pairedNow = 0
    let pairedBefore = 0
    const skipped: string[] = []
    days.forEach((day, index) => {
      const previous = before[index]
      if (!previous || hasNoSales(day.figures) || hasNoSales(previous.figures)) {
        skipped.push(day.date)
        return
      }
      pairedNow += metricValue(metric, day.figures)
      pairedBefore += metricValue(metric, previous.figures)
    })
    weeks.push({
      from: all[0].date,
      to: all[6].date,
      through: days[days.length - 1].date,
      now,
      before: then,
      change: skipped.length < days.length ? changePercent(pairedNow, pairedBefore) : null,
      skipped,
    })
  }
  return weeks
}

function Results({
  metric,
  current,
  yearAgo,
  lastSaleDate,
}: {
  metric: DashboardChartMetric
  current: SalesHistory
  yearAgo: SalesHistory
  lastSaleDate: string
}) {
  const t = useTheme()
  const weeks = weeklyChanges(metric, current, yearAgo, lastSaleDate)
  const week = weeks[weeks.length - 1]

  return (
    <View style={{ gap: 18 }}>
      <View style={{ gap: 4 }}>
        <Muted>
          {shortDate(week.from)} – {shortDate(week.to)}
          {week.through < week.to ? ` · dane do ${shortDate(week.through)}` : ''}
        </Muted>
        <View style={styles.heroRow}>
          <Text style={[styles.hero, { color: t.text }]} adjustsFontSizeToFit numberOfLines={1}>
            {formatMetric(metric, week.now)}
          </Text>
          {week.change != null ? <ChangePill change={week.change} /> : null}
        </View>
        <Muted style={{ fontSize: 14 }}>
          rok temu <Text style={{ color: t.text, fontWeight: '600' }}>{formatMetric(metric, week.before)}</Text>
          {week.through < week.to ? ' (te same dni)' : ''}
        </Muted>
        {week.change != null && week.skipped.length > 0 ? (
          <Muted style={{ fontSize: 12 }}>
            Zmiana bez dni bez sprzedaży (teraz albo rok temu): {week.skipped.map(shortDate).join(', ')}
          </Muted>
        ) : null}
      </View>

      <TrendStrip weeks={weeks} metric={metric} />

      <View style={styles.legend} accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <View style={styles.legendItem}>
          <View style={[styles.legendNow, { backgroundColor: t.chartNow }]} />
          <Text style={[styles.legendText, { color: t.mutedText }]}>Ten tydzień</Text>
        </View>
        <View style={styles.legendItem}>
          <View style={[styles.legendBefore, { borderColor: t.chartYearAgo, backgroundColor: t.chartYearAgoWash }]} />
          <Text style={[styles.legendText, { color: t.mutedText }]}>Rok temu</Text>
        </View>
      </View>

      <DayChart
        metric={metric}
        days={current.days.slice(-7)}
        daysBefore={yearAgo.days.slice(-7)}
        lastSaleDate={lastSaleDate}
      />
    </View>
  )
}

function ChangePill({ change }: { change: number }) {
  const t = useTheme()
  const up = change >= 0
  return (
    <View style={[styles.pill, { backgroundColor: up ? t.okBg : t.dangerBg }]}>
      <Text style={{ color: up ? t.okText : t.dangerText, fontWeight: '700', fontSize: 14 }}>
        {up ? '▲ ' : '▼ '}
        {formatChange(change)}
      </Text>
    </View>
  )
}

/** Niski stopień skali: krok 1, 2, 2,5 albo 5 razy potęga dziesięciu, góra osi tuż nad najwyższym słupkiem. */
function niceScale(value: number) {
  const rough = value / 3
  const power = 10 ** Math.floor(Math.log10(rough))
  const step = ([1, 2, 2.5, 5, 10].find((candidate) => candidate * power >= rough) ?? 10) * power
  const max = Math.ceil(value / step) * step
  const ticks: number[] = []
  for (let tick = step; tick <= max + step / 2; tick += step) ticks.push(tick)
  return { max, ticks }
}

/**
 * Słupki to widoki wysokie na cały wykres, wysuwane spod osi przez translateY (tylko transform, na natywnym
 * sterowniku), więc zaokrąglone rogi nie rozciągają się, a zmiana miary przesuwa je płynnie.
 */
function useBarOffsets(targets: number[], reduce: boolean) {
  const [offsets] = useState(() => targets.map(() => new Animated.Value(PLOT + 6)))
  const first = useRef(true)
  const key = targets.map((value) => value.toFixed(1)).join('|')

  useEffect(() => {
    if (reduce) {
      targets.forEach((value, index) => offsets[index].setValue(value))
      first.current = false
      return
    }
    const animations = targets.map((value, index) =>
      Animated.timing(offsets[index], { toValue: value, duration: DURATION, easing: EASE_OUT, useNativeDriver: true }),
    )
    if (first.current) {
      first.current = false
      Animated.stagger(STAGGER, animations).start()
    } else {
      Animated.parallel(animations).start()
    }
    // targets są opisane przez key
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, reduce, offsets])

  return offsets
}

function DayChart({
  metric,
  days,
  daysBefore,
  lastSaleDate,
}: {
  metric: DashboardChartMetric
  days: SalesHistory['days']
  daysBefore: SalesHistory['days']
  lastSaleDate: string
}) {
  const t = useTheme()
  const reduce = useReduceMotion()
  const [width, setWidth] = useState(0)
  const [touched, setTouched] = useState<number | null>(null)
  const lastHaptic = useRef<number | null>(null)

  const now = days.map((day) => Math.max(0, metricValue(metric, day.figures)))
  const before = daysBefore.map((day) => Math.max(0, metricValue(metric, day.figures)))
  const { max, ticks } = niceScale(Math.max(1, ...now, ...before))
  // Zero chowa słupek całkiem pod osią; inaczej zostawała po nim kreska, jakby była tam sprzedaż.
  const offset = (value: number) => (value > 0 ? PLOT * (1 - value / max) : PLOT + 6)
  // Od razu ostatni dzień ze sprzedażą, więc porównanie dnia widać bez dotykania wykresu.
  const latest = days.findLastIndex((day) => day.date <= lastSaleDate && !hasNoSales(day.figures))
  const active = touched ?? Math.max(0, latest)
  // Kolejność: rok temu za każdy dzień, potem ostatnie 7 dni, żeby stagger szedł tłem, a potem bieżącymi.
  const offsets = useBarOffsets([...before.map(offset), ...now.map(offset)], reduce)

  const slot = Math.max(0, width - AXIS) / 7
  const back = Math.min(36, slot * 0.66)
  const front = Math.min(18, slot * 0.34)

  const pick = (event: GestureResponderEvent) => {
    if (!slot) return
    const index = Math.max(0, Math.min(6, Math.floor((event.nativeEvent.locationX - AXIS) / slot)))
    if (lastHaptic.current !== index) {
      lastHaptic.current = index
      void Haptics.selectionAsync().catch(() => undefined)
    }
    setTouched(index)
  }
  const step = (event: AccessibilityActionEvent) =>
    setTouched(Math.max(0, Math.min(6, active + (event.nativeEvent.actionName === 'increment' ? 1 : -1))))

  return (
    <View style={{ gap: 10 }}>
      <View
        // Dotyk zawsze liczony od lewej krawędzi całego wykresu, a nie słupka albo napisu pod palcem.
        pointerEvents="box-only"
        onLayout={(event: LayoutChangeEvent) => setWidth(event.nativeEvent.layout.width)}
        onStartShouldSetResponder={() => true}
        onMoveShouldSetResponder={() => true}
        onResponderGrant={pick}
        onResponderMove={pick}
        accessible
        accessibilityRole="adjustable"
        accessibilityLabel={`Wykres tygodnia: ${formatMetric(
          metric,
          now.reduce((a, b) => a + b, 0),
        )}, rok temu ${formatMetric(
          metric,
          before.reduce((a, b) => a + b, 0),
        )}`}
        accessibilityValue={{ text: `${WEEKDAYS_SHORT[active]}: ${formatMetric(metric, now[active])}` }}
        accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
        onAccessibilityAction={step}
        style={{ height: PLOT + 1 }}
      >
        {ticks.map((tick) => (
          <View key={tick} style={[styles.gridLine, { bottom: (tick / max) * PLOT, borderColor: t.border }]} />
        ))}
        <View style={[styles.plot, { borderColor: t.border }]}>
          {width > 0
            ? days.map((day, index) => {
                const center = slot * index + slot / 2
                return (
                  <View key={day.date} pointerEvents="none" style={StyleSheet.absoluteFill}>
                    {active === index ? (
                      <View
                        style={[styles.band, { left: slot * index + 2, width: slot - 4, backgroundColor: t.muted }]}
                      />
                    ) : null}
                    <Animated.View
                      style={[
                        styles.barBefore,
                        {
                          left: center - back / 2,
                          width: back,
                          borderColor: t.chartYearAgo,
                          backgroundColor: t.chartYearAgoWash,
                          transform: [{ translateY: offsets[index] }],
                        },
                      ]}
                    />
                    {day.date > lastSaleDate ? null : (
                      <Animated.View
                        style={[
                          styles.barNow,
                          {
                            left: center - front / 2,
                            width: front,
                            backgroundColor: t.chartNow,
                            borderColor: t.card,
                            transform: [{ translateY: offsets[7 + index] }],
                          },
                        ]}
                      />
                    )}
                  </View>
                )
              })
            : null}
        </View>
        {ticks.map((tick) => (
          <Text
            key={tick}
            maxFontSizeMultiplier={1.15}
            numberOfLines={1}
            style={[styles.tick, { color: t.mutedText, bottom: (tick / max) * PLOT - 7 }]}
          >
            {axisMetric(metric, tick)}
          </Text>
        ))}
      </View>

      <View style={[styles.row, { paddingLeft: AXIS }]}>
        {days.map((day, index) => {
          // Dzień po ostatniej sprzedaży (tydzień w toku): pusty, bez zmiany.
          const pending = day.date > lastSaleDate
          const missing = hasNoSales(day.figures)
          const change = missing || pending ? null : changePercent(now[index], before[index])
          const selected = active === index
          return (
            <View key={day.date} style={styles.dayLabel}>
              <Text
                style={[
                  styles.weekday,
                  { color: selected ? t.text : t.mutedText, fontWeight: selected ? '700' : '500' },
                ]}
              >
                {WEEKDAYS_SHORT[weekdayIndex(day.date)]}
              </Text>
              <Text style={[styles.delta, { color: t.text }]} numberOfLines={1} adjustsFontSizeToFit>
                {pending ? (
                  ' '
                ) : missing ? (
                  <Text style={{ color: t.mutedText }}>brak</Text>
                ) : change == null ? (
                  <Text style={{ color: t.mutedText }}>–</Text>
                ) : (
                  <>
                    <Text style={{ color: change >= 0 ? t.up : t.danger }}>{change >= 0 ? '▲' : '▼'}</Text>
                    {formatChange(change).replace('+', '').replace('−', '')}
                  </>
                )}
              </Text>
            </View>
          )
        })}
      </View>

      <DayDetail
        metric={metric}
        t={t}
        day={days[active]}
        dayBefore={daysBefore[active]}
        now={now[active]}
        before={before[active]}
        lastSaleDate={lastSaleDate}
      />
    </View>
  )
}

function DayDetail({
  metric,
  t,
  day,
  dayBefore,
  now,
  before,
  lastSaleDate,
}: {
  metric: DashboardChartMetric
  t: Theme
  day: SalesHistory['days'][number] | undefined
  dayBefore: SalesHistory['days'][number] | undefined
  now: number
  before: number
  lastSaleDate: string
}) {
  if (!day || !dayBefore) return null
  return (
    <View style={[styles.detail, { backgroundColor: t.muted }]}>
      <Text style={{ color: t.text, fontWeight: '700' }}>
        {WEEKDAYS_SHORT[weekdayIndex(day.date)]} {shortDate(day.date)}
      </Text>
      <View style={{ alignItems: 'flex-end', gap: 2 }}>
        <View style={styles.detailValue}>
          <View style={[styles.dot, { backgroundColor: t.chartNow }]} />
          <Text style={{ color: t.text, fontWeight: '600', fontVariant: ['tabular-nums'] }}>
            {day.date > lastSaleDate
              ? 'jeszcze bez danych'
              : hasNoSales(day.figures)
                ? 'brak danych'
                : formatMetric(metric, now)}
          </Text>
        </View>
        <View style={styles.detailValue}>
          <View style={[styles.dot, { backgroundColor: t.chartYearAgo }]} />
          <Text style={{ color: t.mutedText, fontVariant: ['tabular-nums'] }}>
            {formatMetric(metric, before)} · {shortDate(dayBefore.date)}
          </Text>
        </View>
      </View>
    </View>
  )
}

const STRIP_HEIGHT = 34

/** Mały pasek trendu: zmiana rok do roku każdego z ostatnich 12 tygodni, bieżący wyróżniony. */
function TrendStrip({ weeks, metric }: { weeks: Week[]; metric: DashboardChartMetric }) {
  const t = useTheme()
  const changes = weeks.map((week) => week.change ?? 0)
  const extent = Math.max(5, ...changes.map(Math.abs))
  const anyDown = changes.some((change) => change < 0)
  const anyUp = changes.some((change) => change > 0)
  const split = anyDown && anyUp
  const room = split ? STRIP_HEIGHT / 2 - 2 : STRIP_HEIGHT - 2
  const growing = weeks.filter((week) => (week.change ?? 0) > 0).length
  const latest = weeks[weeks.length - 1]

  return (
    <View
      style={{ gap: 6 }}
      accessible
      accessibilityLabel={`Rok do roku w ostatnich ${weeks.length} tygodniach: ${growing} na plus`}
    >
      <View style={styles.stripHeader}>
        <Text style={{ color: t.mutedText, fontSize: 12 }}>Rok do roku, {TREND_WEEKS} tygodni</Text>
        <Text style={{ color: t.text, fontSize: 12, fontWeight: '700' }}>
          {growing}/{weeks.length} na plus
        </Text>
      </View>
      <View style={[styles.strip, { height: STRIP_HEIGHT }]}>
        <View
          style={[
            styles.stripAxis,
            { backgroundColor: t.border, top: split ? STRIP_HEIGHT / 2 : anyDown ? 0 : STRIP_HEIGHT - 1 },
          ]}
        />
        {weeks.map((week, index) => {
          const value = week.change ?? 0
          const length = week.change == null ? 0 : Math.max(2, (Math.abs(value) / extent) * room)
          const isLatest = index === weeks.length - 1
          const up = value >= 0
          const axis = split ? STRIP_HEIGHT / 2 : anyDown ? 0 : STRIP_HEIGHT - 1
          return (
            <View key={week.from} style={styles.stripSlot}>
              <View
                style={[
                  styles.stripBar,
                  {
                    height: length,
                    top: up ? axis - length : axis,
                    backgroundColor: isLatest ? t.chartNow : t.chartMuted,
                  },
                ]}
              />
            </View>
          )
        })}
      </View>
      <Text style={{ color: t.mutedText, fontSize: 12 }}>
        Bieżący tydzień:{' '}
        <Text style={{ color: t.text, fontWeight: '700' }}>
          {latest.change == null ? 'brak danych' : formatChange(latest.change)}
        </Text>{' '}
        · {compactMetric(metric, latest.now)}
      </Text>
    </View>
  )
}

const styles = StyleSheet.create({
  card: { gap: 16 },
  storeRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    minHeight: 64,
    paddingHorizontal: 16,
    paddingVertical: 11,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  title: { fontSize: 17, fontWeight: '700' },
  heroRow: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  hero: { fontSize: 38, fontWeight: '700', letterSpacing: -0.8, flexShrink: 1 },
  pill: { borderRadius: 8, paddingHorizontal: 8, paddingVertical: 3 },
  legend: { flexDirection: 'row', gap: 16 },
  legendItem: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  legendNow: { width: 7, height: 12, borderTopLeftRadius: 3, borderTopRightRadius: 3 },
  legendBefore: {
    width: 13,
    height: 12,
    borderWidth: 1.5,
    borderBottomWidth: 0,
    borderTopLeftRadius: 3,
    borderTopRightRadius: 3,
  },
  legendText: { fontSize: 12 },
  gridLine: { position: 'absolute', left: AXIS, right: 0, borderTopWidth: StyleSheet.hairlineWidth },
  tick: {
    position: 'absolute',
    left: 0,
    width: AXIS - 6,
    height: 14,
    lineHeight: 14,
    textAlign: 'right',
    fontSize: 10.5,
    fontVariant: ['tabular-nums'],
  },
  plot: {
    position: 'absolute',
    top: 0,
    left: AXIS,
    right: 0,
    bottom: 0,
    overflow: 'hidden',
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  band: { position: 'absolute', top: 0, bottom: 0, borderRadius: 8 },
  barBefore: {
    position: 'absolute',
    top: 0,
    height: PLOT + 8,
    borderWidth: 1.5,
    borderTopLeftRadius: 5,
    borderTopRightRadius: 5,
  },
  barNow: {
    position: 'absolute',
    top: 0,
    height: PLOT + 8,
    borderWidth: 2,
    borderTopLeftRadius: 5,
    borderTopRightRadius: 5,
  },
  row: { flexDirection: 'row' },
  dayLabel: { flex: 1, alignItems: 'center', gap: 2 },
  weekday: { fontSize: 12 },
  delta: { fontSize: 11, fontWeight: '600', fontVariant: ['tabular-nums'] },
  detail: {
    borderRadius: 10,
    paddingHorizontal: 12,
    paddingVertical: 10,
    minHeight: 52,
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: 8,
  },
  detailValue: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  dot: { width: 8, height: 8, borderRadius: 4 },
  stripHeader: { flexDirection: 'row', justifyContent: 'space-between' },
  strip: { flexDirection: 'row' },
  stripAxis: { position: 'absolute', left: 0, right: 0, height: StyleSheet.hairlineWidth },
  stripSlot: { flex: 1, alignItems: 'center' },
  stripBar: { position: 'absolute', width: 10, borderRadius: 2 },
})
