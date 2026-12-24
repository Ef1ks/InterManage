import { router, Stack, useLocalSearchParams } from 'expo-router'
import { memo, useCallback, useMemo, useState, type ReactNode } from 'react'
import { FlatList, Pressable, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ChevronRightIcon } from '@/components/icons'
import {
  ChangeText,
  CompareTile,
  marginShare,
  PendingContent,
  PeriodPicker,
  PointsText,
  Segmented,
  TileGrid,
  useReportPeriod,
} from '@/components/report-parts'
import { ReportSkeleton } from '@/components/Skeleton'
import { Badge, EmptyState, ErrorState, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { nomenclatureName, percent, plural, quantity, zloty, zlotyChange } from '@/lib/format'
import { shortRangeLabel, yearAgoRange, type DateRange } from '@/lib/periods'
import { useSalesComparison, useSalesPromotionShare } from '@/lib/reports'
import { useTheme } from '@/lib/theme'
import type { SalesComparisonLevel, SalesComparisonRow, SalesFigures } from '@/lib/types'
import { useLasting, useRefresh } from '@/lib/use-refresh'

type Order = 'sales' | 'drops' | 'growth'

const ORDERS: { value: Order; label: string }[] = [
  { value: 'sales', label: 'Sprzedaż' },
  { value: 'drops', label: 'Spadki' },
  { value: 'growth', label: 'Wzrosty' },
]

const LEVEL_TITLES: Record<SalesComparisonLevel, string> = {
  REGION: 'Rejony',
  FAMILY: 'Rodziny',
  SUBFAMILY: 'Podrodziny',
  PRODUCT: 'Artykuły',
}

type Item = { kind: 'columns' } | { kind: 'row'; row: SalesComparisonRow } | { kind: 'total' }

const COLUMNS: Item = { kind: 'columns' }
const TOTAL: Item = { kind: 'total' }
/** Nazwy kolumn to pierwszy element listy, zaraz za jej nagłówkiem; zostają u góry przy przewijaniu. */
const STICKY = [1]

/**
 * Porównanie sprzedaży jak w przeglądarce: okres wobec tych samych dni rok temu, kafelki sum i drzewo nomenklatury.
 * W każdym wierszu teraz i rok temu stoją obok siebie (sprzedaż, marża, przy artykule ilość), więc nie trzeba cofać
 * okresu, żeby zobaczyć tamte liczby. Każdy poziom to kolejny ekran (`parent` w adresie), artykuł otwiera swoją kartę.
 */
export default function ComparisonScreen() {
  const t = useTheme()
  const { store } = useAuth()
  const dockInset = useDockInset()
  const params = useLocalSearchParams<{ parent?: string; nazwa?: string; brak?: string }>()
  const parent = typeof params.parent === 'string' ? params.parent : ''
  const unassigned = params.brak === 'tak'
  const storeId = store?.id ?? ''
  const period = useReportPeriod(storeId, 'week')
  const periods = useMemo(
    () => (period.range ? { current: period.range, previous: yearAgoRange(period.range) } : null),
    [period.range],
  )
  const comparison = useSalesComparison(storeId, periods, parent, unassigned)
  const promotions = useSalesPromotionShare(storeId, parent || unassigned ? null : periods)
  const [order, setOrder] = useState<Order>('sales')
  const root = !parent && !unassigned
  const { refreshing, onRefresh } = useRefresh(() => Promise.all([comparison.refetch(), promotions.refetch()]))
  const pending = comparison.isPlaceholderData
  const title = root ? 'Porównanie' : (params.nazwa ?? (unassigned ? 'Bez nomenklatury' : parent))

  const data = comparison.data
  const rows = useMemo(() => (data ? arrange(data.rows, order) : []), [data, order])
  const items = useMemo<Item[]>(() => {
    if (rows.length === 0) return []
    const list: Item[] = [COLUMNS, ...rows.map((row): Item => ({ kind: 'row', row }))]
    // Przy spadkach i wzrostach suma całości nie pasuje do widocznych wierszy.
    if (order === 'sales') list.push(TOTAL)
    return list
  }, [rows, order])
  const dimmed = useLasting(pending)

  const level = data?.level
  const { okres, data: day } = period.params
  const open = useCallback(
    (row: SalesComparisonRow) => {
      if (level === 'PRODUCT') {
        router.push({ pathname: '/article/[itm8]', params: { itm8: row.code } })
        return
      }
      router.push({
        pathname: '/reports/comparison',
        params: {
          ...(okres && day ? { okres, data: day } : {}),
          ...(row.code ? { parent: row.code } : { brak: 'tak' }),
          nazwa: rowName(row),
        },
      })
    },
    [level, okres, day],
  )

  const header = (
    <View style={{ gap: 18, paddingBottom: 12 }}>
      <PeriodPicker period={period} compared pending={pending} />

      {period.overview.isPending || (periods && comparison.isPending) ? (
        <ReportSkeleton />
      ) : comparison.isError ? (
        <ErrorState onRetry={() => void comparison.refetch()} busy={comparison.isFetching}>
          Nie udało się wczytać porównania.
        </ErrorState>
      ) : !periods || !data ? (
        <EmptyState title="Sklep nie ma jeszcze sprzedaży">
          Raport pojawi się po wgraniu pierwszego raportu sprzedaży.
        </EmptyState>
      ) : (
        <>
          <PendingContent pending={pending}>
            <TotalTiles previous={data.previousTotal} current={data.currentTotal} promotions={promotions.data} />
          </PendingContent>
          <View style={{ gap: 10, marginTop: 4 }}>
            <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline' }}>
              <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>{LEVEL_TITLES[data.level]}</Text>
              <Muted>
                {rows.length} {plural(rows.length, 'pozycja', 'pozycje', 'pozycji')}
              </Muted>
            </View>
            <Segmented options={ORDERS} value={order} onChange={setOrder} />
            {rows.length === 0 ? <EmptyState title={EMPTY[order]} /> : null}
          </View>
        </>
      )}
    </View>
  )

  return (
    <>
      <Stack.Screen options={{ title }} />
      <FlatList
        data={data && !comparison.isError ? items : []}
        keyExtractor={(item) => (item.kind === 'row' ? `row-${item.row.code || 'brak'}` : item.kind)}
        renderItem={({ item }) => {
          if (!data) return null
          if (item.kind === 'columns') {
            // Daty z odpowiedzi, a nie z wyboru: przy zmianie okresu mówią, czego dotyczą widoczne jeszcze liczby.
            return (
              <ColumnHeader
                current={{ from: data.currentFrom, to: data.currentTo }}
                previous={{ from: data.previousFrom, to: data.previousTo }}
              />
            )
          }
          if (item.kind === 'total') {
            return (
              <CompareRow
                title="Razem"
                previous={data.previousTotal}
                current={data.currentTotal}
                total
                dimmed={dimmed}
              />
            )
          }
          return (
            <NomenclatureRow
              row={item.row}
              product={data.level === 'PRODUCT'}
              order={order}
              onOpen={open}
              disabled={pending}
              dimmed={dimmed}
            />
          )
        }}
        ListHeaderComponent={header}
        stickyHeaderIndices={STICKY}
        // Na Androidzie przyklejony nagłówek i tak wyłącza przycinanie, ale dopiero gdy się pojawi: przełączenie w chwili
        // dokładania wierszy wywracało ekran (addViewAt), więc jest wyłączone od początku.
        removeClippedSubviews={false}
        initialNumToRender={8}
        windowSize={7}
        contentContainerStyle={{ padding: 20, paddingBottom: dockInset }}
        onRefresh={onRefresh}
        refreshing={refreshing}
      />
    </>
  )
}

const EMPTY: Record<Order, string> = {
  sales: 'Brak pozycji w tym okresie',
  drops: 'Nic nie spadło w tym okresie',
  growth: 'Nic nie wzrosło w tym okresie',
}

const rowName = (row: SalesComparisonRow) => (row.name ? nomenclatureName(row.name) : row.code || 'Bez nomenklatury')

const delta = (row: SalesComparisonRow) => row.current.saleValueGross - row.previous.saleValueGross

/** Najpierw największa sprzedaż; spadki i wzrosty po zmianie sprzedaży w zł, bez pozycji w drugą stronę. */
function arrange(rows: SalesComparisonRow[], order: Order) {
  if (order === 'sales') return [...rows].sort((a, b) => b.current.saleValueGross - a.current.saleValueGross)
  if (order === 'drops') return rows.filter((row) => delta(row) < 0).sort((a, b) => delta(a) - delta(b))
  return rows.filter((row) => delta(row) > 0).sort((a, b) => delta(b) - delta(a))
}

/** Nazwy kolumn z datami obu okresów. */
function ColumnHeader({ current, previous }: { current: DateRange; previous: DateRange }) {
  const t = useTheme()
  const columns = [
    { title: 'Teraz', dates: shortRangeLabel(current) },
    { title: 'Rok temu', dates: shortRangeLabel(previous) },
    { title: 'Zmiana', dates: null },
  ]
  return (
    <View
      style={{ backgroundColor: t.background }}
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
    >
      <View style={[styles.header, { backgroundColor: t.card, borderColor: t.border }]}>
        <View style={styles.columns}>
          {columns.map((column, index) => (
            <View key={column.title} style={index === 2 ? styles.change : styles.figure}>
              <Text
                numberOfLines={1}
                maxFontSizeMultiplier={1.1}
                style={{ color: t.text, fontSize: 13, fontWeight: '700' }}
              >
                {column.title}
              </Text>
              {column.dates ? (
                <Text
                  numberOfLines={1}
                  maxFontSizeMultiplier={1.1}
                  style={{ color: t.mutedText, fontSize: 12, fontVariant: ['tabular-nums'] }}
                >
                  {column.dates}
                </Text>
              ) : null}
            </View>
          ))}
        </View>
        <View style={styles.chevron} />
      </View>
    </View>
  )
}

const NomenclatureRow = memo(function NomenclatureRow({
  row,
  product,
  order,
  onOpen,
  disabled,
  dimmed,
}: {
  row: SalesComparisonRow
  product: boolean
  order: Order
  onOpen: (row: SalesComparisonRow) => void
  disabled: boolean
  dimmed: boolean
}) {
  return (
    <CompareRow
      code={product ? null : row.code || null}
      title={product ? (row.name ?? row.code) : rowName(row)}
      subtitle={product ? row.brand : null}
      previous={row.previous}
      current={row.current}
      withQuantity={product}
      withAmount={order !== 'sales'}
      leafletNow={row.leaflets.some((leaflet) => leaflet.current)}
      leafletBefore={row.leaflets.some((leaflet) => leaflet.previous)}
      onPress={() => onOpen(row)}
      disabled={disabled}
      dimmed={dimmed}
    />
  )
})

/** Przy większej czcionce telefonu kwota nie mieści się w jednej trzeciej ekranu i łamie się przed „zł”. */
const COLUMN_SCALE = 1.2

const sold = (figures: SalesFigures) => figures.saleValueGross !== 0 || figures.quantity !== 0

/**
 * Nazwa, a pod nią teraz, rok temu i zmiana w stałych kolumnach. `withAmount`: zmiana też w zł, bo po niej ułożone są
 * spadki i wzrosty.
 */
function CompareRow({
  code,
  title,
  subtitle,
  previous,
  current,
  withQuantity,
  withAmount,
  leafletNow,
  leafletBefore,
  total,
  onPress,
  disabled,
  dimmed,
}: {
  code?: string | null
  title: string
  subtitle?: string | null
  previous: SalesFigures
  current: SalesFigures
  withQuantity?: boolean
  withAmount?: boolean
  leafletNow?: boolean
  leafletBefore?: boolean
  total?: boolean
  onPress?: () => void
  disabled?: boolean
  dimmed: boolean
}) {
  const t = useTheme()
  const marginNow = marginShare(current.marginValue, current.saleValueGross)
  const marginBefore = marginShare(previous.marginValue, previous.saleValueGross)
  const change = current.saleValueGross - previous.saleValueGross
  const spoken = [
    title,
    subtitle,
    spokenFigures('teraz', current, marginNow, withQuantity, leafletNow),
    spokenFigures('rok temu', previous, marginBefore, withQuantity, leafletBefore),
    sold(previous) ? `zmiana ${zlotyChange(change)}` : null,
  ]
    .filter(Boolean)
    .join(', ')

  return (
    <Pressable
      onPress={onPress}
      disabled={!onPress || disabled}
      accessible
      accessibilityLabel={spoken}
      accessibilityRole={onPress ? 'button' : undefined}
      style={({ pressed }) => [
        styles.row,
        { backgroundColor: pressed || total ? t.muted : t.card, borderColor: t.border },
      ]}
    >
      <View style={{ flex: 1, gap: 6, opacity: dimmed ? 0.35 : 1 }}>
        <Text style={{ color: t.text, fontSize: 15, fontWeight: total ? '700' : '600' }} numberOfLines={2}>
          {code ? <Text style={{ color: t.mutedText, fontVariant: ['tabular-nums'] }}>{code} </Text> : null}
          {title}
          {subtitle ? <Text style={{ color: t.mutedText, fontWeight: '400' }}> · {subtitle}</Text> : null}
        </Text>
        <View style={styles.columns}>
          <Figures figures={current} margin={marginNow} withQuantity={withQuantity} strong>
            {leafletNow ? <Badge tone="info">gazetka</Badge> : null}
          </Figures>
          <Figures figures={previous} margin={marginBefore} withQuantity={withQuantity}>
            {leafletBefore ? <Badge tone="warn">gazetka</Badge> : null}
          </Figures>
          <View style={[styles.change, styles.lines]}>
            {withAmount ? (
              <Text
                maxFontSizeMultiplier={COLUMN_SCALE}
                style={[styles.amount, { color: change > 0 ? t.up : t.danger, fontWeight: '700' }]}
              >
                {zlotyChange(change)}
              </Text>
            ) : null}
            <ChangeText previous={previous.saleValueGross} current={current.saleValueGross} maxScale={COLUMN_SCALE} />
            {marginNow != null && marginBefore != null ? (
              <PointsText previous={marginBefore} current={marginNow} maxScale={COLUMN_SCALE} />
            ) : null}
          </View>
        </View>
      </View>
      <View style={styles.chevron}>{onPress ? <ChevronRightIcon color={t.mutedText} size={18} /> : null}</View>
    </Pressable>
  )
}

/** Liczby jednego okresu, jedna pod drugą. */
function Figures({
  figures,
  margin,
  withQuantity,
  strong,
  children,
}: {
  figures: SalesFigures
  margin: number | null
  withQuantity?: boolean
  strong?: boolean
  children: ReactNode
}) {
  const t = useTheme()
  if (!sold(figures)) {
    return (
      <View style={[styles.figure, styles.lines]}>
        <Text maxFontSizeMultiplier={COLUMN_SCALE} style={[styles.detail, { color: t.mutedText }]}>
          brak
        </Text>
        {children}
      </View>
    )
  }
  return (
    <View style={[styles.figure, styles.lines]}>
      <Text
        maxFontSizeMultiplier={COLUMN_SCALE}
        style={[styles.amount, { color: t.text, fontWeight: strong ? '700' : '500' }]}
      >
        {zloty(figures.saleValueGross)}
      </Text>
      {margin != null ? (
        <Text maxFontSizeMultiplier={COLUMN_SCALE} style={[styles.detail, { color: t.mutedText }]}>
          marża {percent(margin)}
        </Text>
      ) : null}
      {withQuantity ? (
        <Text maxFontSizeMultiplier={COLUMN_SCALE} style={[styles.detail, { color: t.mutedText }]}>
          ilość {quantity(figures.quantity)}
        </Text>
      ) : null}
      {children}
    </View>
  )
}

function spokenFigures(
  when: string,
  figures: SalesFigures,
  margin: number | null,
  withQuantity: boolean | undefined,
  leaflet: boolean | undefined,
) {
  if (!sold(figures)) return `${when} bez sprzedaży`
  return [
    `${when} ${zloty(figures.saleValueGross)}`,
    margin != null ? `marża ${percent(margin)}` : null,
    withQuantity ? `ilość ${quantity(figures.quantity)}` : null,
    leaflet ? 'w gazetce' : null,
  ]
    .filter(Boolean)
    .join(', ')
}

function TotalTiles({
  previous,
  current,
  promotions,
}: {
  previous: SalesFigures
  current: SalesFigures
  promotions: { previousSaleValueGross: number; currentSaleValueGross: number } | undefined
}) {
  const marginNow = marginShare(current.marginValue, current.saleValueGross)
  const marginBefore = marginShare(previous.marginValue, previous.saleValueGross)
  // Bez sprzedaży rok temu nie ma z czym porównać (np. nowy sklep albo zamknięte święto).
  const compared = previous.saleValueGross !== 0
  const promoShare = promotions ? marginShare(promotions.currentSaleValueGross, current.saleValueGross) : null
  return (
    <TileGrid>
      <CompareTile
        label="Sprzedaż brutto"
        value={zloty(current.saleValueGross)}
        change={<ChangeText previous={previous.saleValueGross} current={current.saleValueGross} />}
        previousLabel={compared ? zloty(previous.saleValueGross) : null}
      />
      <CompareTile
        label="Marża"
        value={zloty(current.marginValue)}
        change={<ChangeText previous={previous.marginValue} current={current.marginValue} />}
        previousLabel={compared ? zloty(previous.marginValue) : null}
      />
      <CompareTile
        label="Marża % od brutto"
        value={percent(marginNow)}
        change={<PointsText previous={marginBefore} current={marginNow} />}
        previousLabel={compared ? percent(marginBefore) : null}
      />
      <CompareTile
        label="W promocji"
        value={promotions ? zloty(promotions.currentSaleValueGross) : '…'}
        detail={promoShare != null ? `${percent(promoShare)} sprzedaży` : null}
        loading={!promotions}
        change={
          promotions ? (
            <ChangeText
              previous={promotions.previousSaleValueGross}
              current={promotions.currentSaleValueGross}
              neutral
            />
          ) : null
        }
        previousLabel={
          promotions && promotions.previousSaleValueGross > 0 ? zloty(promotions.previousSaleValueGross) : null
        }
      />
    </TileGrid>
  )
}

const styles = StyleSheet.create({
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 14,
    paddingVertical: 9,
    borderTopLeftRadius: 14,
    borderTopRightRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
  },
  columns: { flex: 1, flexDirection: 'row', gap: 8 },
  figure: { flex: 1.15 },
  change: { flex: 1 },
  lines: { gap: 2, alignItems: 'flex-start' },
  chevron: { width: 18 },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 14,
    paddingVertical: 12,
    borderBottomWidth: StyleSheet.hairlineWidth,
    borderLeftWidth: StyleSheet.hairlineWidth,
    borderRightWidth: StyleSheet.hairlineWidth,
  },
  amount: { fontSize: 14, fontVariant: ['tabular-nums'] },
  detail: { fontSize: 13, fontVariant: ['tabular-nums'] },
})
