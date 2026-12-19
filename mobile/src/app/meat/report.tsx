import { router } from 'expo-router'
import { memo, useMemo, useState } from 'react'
import { FlatList, Pressable, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { Segmented } from '@/components/report-parts'
import { Button, ErrorText, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { addDays, date, marginPercent, money, percent } from '@/lib/format'
import { useMeatReport, type MeatReport, type MeatReportMode, type MeatReportRow } from '@/lib/meat'
import { useTheme } from '@/lib/theme'
import { todayIso } from '@/lib/week'

type Length = '1' | '7' | '30'

const LENGTHS: { value: Length; label: string }[] = [
  { value: '1', label: 'Dzień' },
  { value: '7', label: 'Tydzień' },
  { value: '30', label: 'Miesiąc' },
]
const MODES: { value: MeatReportMode; label: string }[] = [
  { value: 'SPLIT', label: 'Po dniach dostaw' },
  { value: 'AVERAGE', label: 'Średnia z okresu' },
]

/**
 * Porównanie cen mięsa w sklepach konta: zakup netto z WZ, sprzedaż brutto z dnia dostawy i marża. Artykuł to karta
 * z wierszem na sklep; przy kilku sklepach najlepsza wartość jest zielona, najgorsza czerwona.
 */
export default function MeatReportScreen() {
  const { me, store } = useAuth()
  const dockInset = useDockInset()
  const t = useTheme()
  const [length, setLength] = useState<Length>('1')
  const [mode, setMode] = useState<MeatReportMode>('SPLIT')
  // Sprzedaż jest wgrywana do wczoraj, więc okres kończy się wczoraj.
  const yesterday = addDays(todayIso(), -1)
  const [to, setTo] = useState(yesterday)
  const days = Number(length)
  const from = addDays(to, 1 - days)
  const storeIds = useMemo(() => me?.stores.map((item) => item.id) ?? [], [me?.stores])
  const report = useMeatReport(store?.id ?? '', from, to, mode, store ? storeIds : [])

  const header = (
    <View style={{ gap: 12, paddingBottom: 14 }}>
      <Segmented
        options={LENGTHS}
        value={length}
        onChange={(value) => {
          setLength(value)
          setTo(yesterday)
        }}
      />
      <View style={styles.period}>
        <Arrow label="Poprzedni okres" sign="‹" onPress={() => setTo(addDays(to, -days))} />
        <Text style={[styles.periodText, { color: t.text }]}>
          {from === to ? date(to) : `${date(from)} – ${date(to)}`}
        </Text>
        <Arrow
          label="Następny okres"
          sign="›"
          disabled={addDays(to, days) > yesterday}
          onPress={() => setTo(addDays(to, days))}
        />
      </View>
      <Segmented options={MODES} value={mode} onChange={setMode} />
      <Muted style={{ lineHeight: 18 }}>
        Cena sprzedaży w nawiasie to ostatnia znana, bo w dniu dostawy artykuł się nie sprzedał.
      </Muted>
    </View>
  )

  return (
    <FlatList
      data={report.data?.rows}
      keyExtractor={(item) => `${item.key}:${item.date ?? ''}`}
      renderItem={({ item }) => <ReportCard row={item} stores={report.data!.stores} />}
      ListHeaderComponent={header}
      ListEmptyComponent={
        report.isError ? (
          <View style={{ gap: 12 }}>
            <ErrorText>
              {report.error instanceof ApiError ? report.error.message : 'Nie udało się wczytać porównania.'}
            </ErrorText>
            <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void report.refetch()} />
          </View>
        ) : report.isPending ? (
          <Loading />
        ) : (
          <Muted>W tym okresie nie ma dokumentów WZ.</Muted>
        )
      }
      contentContainerStyle={{ padding: 20, paddingBottom: dockInset }}
    />
  )
}

function Arrow({
  label,
  sign,
  disabled,
  onPress,
}: {
  label: string
  sign: string
  disabled?: boolean
  onPress: () => void
}) {
  const t = useTheme()
  return (
    <Pressable
      onPress={onPress}
      disabled={disabled}
      accessibilityRole="button"
      accessibilityLabel={label}
      style={({ pressed }) => [
        styles.arrow,
        { backgroundColor: t.muted, opacity: disabled ? 0.35 : pressed ? 0.7 : 1 },
      ]}
    >
      <Text style={{ color: t.text, fontSize: 22, fontWeight: '600' }}>{sign}</Text>
    </Pressable>
  )
}

/** Kolor skrajnej wartości wśród sklepów: `best` zielona, `worst` czerwona; jedna wartość albo remis bez koloru. */
function extremes(values: (number | null)[], lowIsGood: boolean) {
  const known = values.filter((value): value is number => value !== null)
  const low = Math.min(...known)
  const high = Math.max(...known)
  if (known.length < 2 || low === high) return { best: null, worst: null }
  return lowIsGood ? { best: low, worst: high } : { best: high, worst: low }
}

const ReportCard = memo(function ReportCard({ row, stores }: { row: MeatReportRow; stores: MeatReport['stores'] }) {
  const t = useTheme()
  const { canSeeArticles } = useAuth()
  const lines = stores.flatMap((store) => {
    const cell = row.cells.find((item) => item.storeId === store.id)
    if (!cell || (cell.purchasePrice === null && cell.salePrice === null)) return []
    return [{ store, cell, margin: marginPercent(cell.salePrice, cell.purchasePrice, row.vatPercent) }]
  })
  const purchases = extremes(
    lines.map((line) => line.cell.purchasePrice),
    true,
  )
  const margins = extremes(
    lines.map((line) => line.margin),
    false,
  )
  const color = (value: number | null, edge: { best: number | null; worst: number | null }) =>
    value === null ? t.mutedText : value === edge.best ? t.up : value === edge.worst ? t.danger : t.text
  const cell = (text: string, textColor: string) => (
    <Text style={[styles.number, { color: textColor }]} numberOfLines={1} adjustsFontSizeToFit>
      {text}
    </Text>
  )
  const { itm8 } = row
  return (
    <Pressable
      onPress={
        itm8 && canSeeArticles ? () => router.push({ pathname: '/article/[itm8]', params: { itm8 } }) : undefined
      }
      accessibilityRole={itm8 && canSeeArticles ? 'button' : undefined}
      style={[styles.card, { backgroundColor: t.card, borderColor: t.border }]}
    >
      <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>{row.name ?? itm8 ?? 'Bez nazwy'}</Text>
      <Muted>
        {[row.brand, row.date && `dostawa ${date(row.date)}`, !itm8 && 'sam zakup'].filter(Boolean).join(' · ')}
      </Muted>
      <View style={[styles.line, { marginTop: 8 }]}>
        <Muted style={styles.store}>Sklep</Muted>
        <Muted style={styles.heading}>Zakup</Muted>
        <Muted style={styles.heading}>Sprzedaż</Muted>
        <Muted style={styles.heading}>Marża</Muted>
      </View>
      {lines.map(({ store, cell: values, margin }) => (
        <View key={store.id} style={[styles.line, styles.storeLine, { borderColor: t.border }]}>
          <Text style={[styles.store, { color: t.text }]} numberOfLines={1}>
            {store.number}
          </Text>
          {cell(money(values.purchasePrice), color(values.purchasePrice, purchases))}
          {cell(
            values.saleFallback && values.salePrice !== null ? `(${money(values.salePrice)})` : money(values.salePrice),
            values.saleFallback ? t.mutedText : t.text,
          )}
          {cell(percent(margin), color(margin, margins))}
        </View>
      ))}
    </Pressable>
  )
})

const styles = StyleSheet.create({
  period: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  periodText: { flex: 1, textAlign: 'center', fontSize: 15, fontWeight: '600', fontVariant: ['tabular-nums'] },
  arrow: { width: 48, height: 44, borderRadius: 12, alignItems: 'center', justifyContent: 'center' },
  card: { borderRadius: 14, borderWidth: StyleSheet.hairlineWidth, padding: 14, gap: 2, marginBottom: 10 },
  line: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  storeLine: { borderTopWidth: StyleSheet.hairlineWidth, paddingVertical: 8 },
  store: { width: 56, fontSize: 14, fontVariant: ['tabular-nums'] },
  heading: { flex: 1, textAlign: 'right' },
  number: { flex: 1, textAlign: 'right', fontSize: 14, fontWeight: '600', fontVariant: ['tabular-nums'] },
})
