import { router, Stack, useLocalSearchParams } from 'expo-router'
import { useMemo, type ReactNode } from 'react'
import { Pressable, RefreshControl, ScrollView, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ChevronRightIcon } from '@/components/icons'
import {
  ChangeText,
  CompareTile,
  GoalBar,
  PendingContent,
  PeriodPicker,
  PointsText,
  TileGrid,
  useReportPeriod,
} from '@/components/report-parts'
import { ReportSkeleton } from '@/components/Skeleton'
import { Card, EmptyState, ErrorState, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { date, nomenclatureName, percent, zloty } from '@/lib/format'
import { yearAgoRange } from '@/lib/periods'
import { usePeriodSummary, usePeriodSummaryChildren, useProfitTargetProgress } from '@/lib/reports'
import { useTheme } from '@/lib/theme'
import type { PeriodSummaryFigures, PeriodSummaryLine } from '@/lib/types'
import { useRefresh } from '@/lib/use-refresh'

/**
 * Podsumowanie sprzedaży i strat (następca arkusza „kombajn”): jeden okres, rejony w grupach z zestawienia Intermarché,
 * marża, likwidacje i marża po stratach, kafelki wobec roku temu i cel marży na rok. Rejon otwiera rodziny, dalej
 * podrodziny i artykuły (kolejne ekrany z tym samym okresem).
 */
export default function SummaryScreen() {
  const { store } = useAuth()
  const params = useLocalSearchParams<{ parent?: string; nazwa?: string; brak?: string }>()
  const parent = typeof params.parent === 'string' ? params.parent : ''
  const unassigned = params.brak === 'tak'
  const storeId = store?.id ?? ''
  const period = useReportPeriod(storeId, 'month')
  const root = !parent && !unassigned
  const title = root ? 'Podsumowanie' : (params.nazwa ?? (unassigned ? 'Bez nomenklatury' : parent))

  return (
    <>
      <Stack.Screen options={{ title }} />
      {root ? (
        <SummaryRoot storeId={storeId} period={period} />
      ) : (
        <SummaryChildren storeId={storeId} period={period} parent={parent} unassigned={unassigned} />
      )}
    </>
  )
}

type Period = ReturnType<typeof useReportPeriod>

function SummaryRoot({ storeId, period }: { storeId: string; period: Period }) {
  const t = useTheme()
  const dockInset = useDockInset()
  const summary = usePeriodSummary(storeId, period.range)
  const yearAgoOf = useMemo(() => (period.range ? yearAgoRange(period.range) : null), [period.range])
  const yearAgo = usePeriodSummary(storeId, yearAgoOf)
  const progress = useProfitTargetProgress(storeId, period.range?.to ?? null)

  const { refreshing, onRefresh } = useRefresh(() =>
    Promise.all([summary.refetch(), yearAgo.refetch(), progress.refetch()]),
  )

  const data = summary.data
  const pending = summary.isPlaceholderData
  const before = yearAgo.data && yearAgo.data.total.saleValueGross > 0 ? yearAgo.data.total : null

  const open = (line: PeriodSummaryLine) =>
    router.push({
      pathname: '/reports/summary',
      params: {
        ...period.params,
        ...(line.code ? { parent: line.code } : { brak: 'tak' }),
        nazwa: lineName(line),
      },
    })

  const picker = <PeriodPicker period={period} compared pending={pending} />
  const refreshControl = <RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />

  if (!data || summary.isError) {
    return (
      <ScrollView
        contentContainerStyle={{ padding: 20, gap: 18, paddingBottom: dockInset }}
        refreshControl={refreshControl}
      >
        {picker}
        {period.overview.isPending || (period.range && summary.isPending) ? (
          <ReportSkeleton />
        ) : summary.isError ? (
          <ErrorState onRetry={() => void summary.refetch()} busy={summary.isFetching}>
            Nie udało się wczytać podsumowania.
          </ErrorState>
        ) : (
          <NoSales />
        )}
      </ScrollView>
    )
  }

  return (
    <ScrollView
      contentContainerStyle={{ padding: 20, paddingBottom: dockInset }}
      refreshControl={refreshControl}
      // Nazwy kolumn zostają u góry, gdy przewija się rejony.
      stickyHeaderIndices={[1]}
    >
      <View style={{ gap: 18, paddingBottom: 14 }}>
        {picker}
        <PendingContent pending={pending}>
          <View style={{ gap: 12 }}>
            <Totals total={data.total} before={before} />
            {data.documentsCoveredUntil && data.documentsCoveredUntil < data.to ? (
              <Muted>
                Likwidacje są wgrane do {date(data.documentsCoveredUntil)}, później straty mogą być niepełne.
              </Muted>
            ) : null}
            {progress.data ? (
              <Card>
                <GoalBar progress={progress.data} label={`Marża po stratach od 1.01 do ${date(progress.data.to)}`} />
              </Card>
            ) : null}
          </View>
        </PendingContent>
      </View>
      <ColumnHeader />
      <PendingContent pending={pending}>
        <TableBody>
          {data.lines.map((line, index) =>
            line.kind === 'GROUP' ? (
              <View key={`group-${index}`} style={[styles.group, { backgroundColor: t.muted }]}>
                <Text style={{ color: t.text, fontSize: 13, fontWeight: '700', paddingLeft: line.depth * 10 }}>
                  {line.name}
                </Text>
              </View>
            ) : line.figures ? (
              <SummaryRow
                key={`${line.kind}-${line.code ?? index}-${index}`}
                code={line.kind === 'REGION' ? line.code : null}
                title={lineName(line)}
                figures={line.figures}
                tone={line.kind === 'SUBTOTAL' ? 'group' : undefined}
                marginBudget={line.marginBudgetPercent}
                maxLoss={line.maxLossPercent}
                onPress={line.kind === 'REGION' ? () => open(line) : undefined}
              />
            ) : null,
          )}
          <SummaryRow title="Razem sklep" figures={data.total} tone="total" />
        </TableBody>
        <Muted style={{ paddingTop: 12, paddingHorizontal: 4, lineHeight: 19 }}>
          {data.budgetsSet
            ? 'Na czerwono: marża poniżej budżetu rejonu albo straty powyżej limitu. Wszystkie % od sprzedaży brutto.'
            : 'Wszystkie % od sprzedaży brutto. Budżet rejonów (docelowa marża i limit strat) ustawia się w przeglądarce, w Ustawieniach sklepu.'}
        </Muted>
      </PendingContent>
    </ScrollView>
  )
}

const lineName = (line: { name: string | null; code: string | null }) =>
  line.name ? nomenclatureName(line.name) : line.code || 'Bez nomenklatury'

function NoSales() {
  return (
    <EmptyState title="Sklep nie ma jeszcze sprzedaży">
      Raport pojawi się po wgraniu pierwszego raportu sprzedaży.
    </EmptyState>
  )
}

function Totals({ total, before }: { total: PeriodSummaryFigures; before: PeriodSummaryFigures | null }) {
  return (
    <TileGrid>
      <CompareTile
        label="Sprzedaż brutto"
        value={zloty(total.saleValueGross)}
        change={<ChangeText previous={before?.saleValueGross} current={total.saleValueGross} />}
        previousLabel={before ? zloty(before.saleValueGross) : null}
      />
      <CompareTile
        label="Marża"
        value={percent(total.marginPercent)}
        detail={zloty(total.marginValue)}
        change={<PointsText previous={before?.marginPercent} current={total.marginPercent} />}
        previousLabel={before ? percent(before.marginPercent) : null}
      />
      <CompareTile
        label="Straty (likwidacje)"
        value={percent(total.lossPercent)}
        detail={zloty(total.lossValue)}
        change={<PointsText previous={before?.lossPercent} current={total.lossPercent} inverted />}
        previousLabel={before ? percent(before.lossPercent) : null}
      />
      <CompareTile
        label="Marża po stratach"
        value={percent(total.marginAfterLossesPercent)}
        detail={zloty(total.marginAfterLossesValue)}
        change={<PointsText previous={before?.marginAfterLossesPercent} current={total.marginAfterLossesPercent} />}
        previousLabel={before ? percent(before.marginAfterLossesPercent) : null}
      />
    </TileGrid>
  )
}

const COLUMNS = ['Marża', 'Straty', 'Po stratach', 'Udział'] as const

/** Nazwy kolumn nad rejonami, zamiast skrótów „m” i „s” w każdym wierszu. */
function ColumnHeader() {
  const t = useTheme()
  return (
    <View style={{ backgroundColor: t.background }}>
      <View
        style={[styles.header, { backgroundColor: t.card, borderColor: t.border }]}
        accessibilityElementsHidden
        importantForAccessibility="no-hide-descendants"
      >
        <View style={{ flex: 1, flexDirection: 'row' }}>
          {COLUMNS.map((column) => (
            <Text
              key={column}
              style={[styles.column, styles.columnTitle, { color: t.mutedText }]}
              numberOfLines={1}
              // „Po stratach” ma się mieścić w kolumnie także przy dużej czcionce telefonu.
              maxFontSizeMultiplier={1.1}
            >
              {column}
            </Text>
          ))}
        </View>
        <View style={styles.chevron} />
      </View>
    </View>
  )
}

function TableBody({ children }: { children: ReactNode }) {
  const t = useTheme()
  return <View style={[styles.body, { backgroundColor: t.card, borderColor: t.border }]}>{children}</View>
}

/** Rejon: nazwa i sprzedaż, a pod nimi marża, straty, marża po stratach i udział w równych kolumnach. */
function SummaryRow({
  code,
  title,
  subtitle,
  figures,
  tone,
  marginBudget,
  maxLoss,
  onPress,
}: {
  code?: string | null
  title: string
  subtitle?: string | null
  figures: PeriodSummaryFigures
  tone?: 'group' | 'total'
  marginBudget?: number | null
  maxLoss?: number | null
  onPress?: () => void
}) {
  const t = useTheme()
  const marginBad = marginBudget != null && figures.marginPercent != null && figures.marginPercent < marginBudget
  const lossBad = maxLoss != null && figures.lossPercent != null && figures.lossPercent > maxLoss
  const cells: { value: number | null; bad?: boolean; strong?: boolean }[] = [
    { value: figures.marginPercent, bad: marginBad },
    { value: figures.lossPercent, bad: lossBad },
    { value: figures.marginAfterLossesPercent, strong: true },
    { value: figures.sharePercent },
  ]
  const spoken = [
    title,
    `sprzedaż ${zloty(figures.saleValueGross)}`,
    `marża ${percent(figures.marginPercent)}${marginBad ? `, poniżej budżetu ${percent(marginBudget)}` : ''}`,
    `straty ${percent(figures.lossPercent)}${lossBad ? `, powyżej limitu ${percent(maxLoss)}` : ''}`,
    `po stratach ${percent(figures.marginAfterLossesPercent)}`,
  ].join(', ')

  return (
    <Pressable
      onPress={onPress}
      disabled={!onPress}
      accessible
      accessibilityLabel={spoken}
      accessibilityRole={onPress ? 'button' : undefined}
      style={({ pressed }) => [
        styles.row,
        { borderColor: t.border },
        tone === 'total' && { backgroundColor: t.muted },
        pressed && { backgroundColor: t.muted },
      ]}
    >
      <View style={{ flex: 1, gap: 5 }}>
        <View style={styles.rowTitle}>
          <Text style={{ color: t.text, fontSize: 15, fontWeight: tone ? '700' : '600', flex: 1 }} numberOfLines={2}>
            {code ? <Text style={{ color: t.mutedText, fontVariant: ['tabular-nums'] }}>{code} </Text> : null}
            {title}
          </Text>
          <Text style={{ color: t.text, fontSize: 15, fontWeight: '700', fontVariant: ['tabular-nums'] }}>
            {zloty(figures.saleValueGross)}
          </Text>
        </View>
        {subtitle ? <Muted>{subtitle}</Muted> : null}
        <View style={{ flexDirection: 'row' }}>
          {cells.map((cell, index) => (
            <Text
              key={COLUMNS[index]}
              numberOfLines={1}
              style={[
                styles.column,
                {
                  color: cell.bad ? t.danger : cell.strong ? t.text : t.mutedText,
                  fontWeight: cell.bad || cell.strong ? '700' : '500',
                },
              ]}
            >
              {percent(cell.value)}
            </Text>
          ))}
        </View>
      </View>
      <View style={styles.chevron}>{onPress ? <ChevronRightIcon color={t.mutedText} size={18} /> : null}</View>
    </Pressable>
  )
}

function SummaryChildren({
  storeId,
  period,
  parent,
  unassigned,
}: {
  storeId: string
  period: Period
  parent: string
  unassigned: boolean
}) {
  const t = useTheme()
  const dockInset = useDockInset()
  const children = usePeriodSummaryChildren(storeId, period.range, parent, unassigned)
  const data = children.data
  const total = data?.rows.reduce((sum, row) => sum + row.figures.saleValueGross, 0) ?? 0

  const open = (code: string, name: string | null) => {
    if (data?.level === 'PRODUCT') {
      router.push({ pathname: '/article/[itm8]', params: { itm8: code } })
      return
    }
    router.push({ pathname: '/reports/summary', params: { ...period.params, parent: code, nazwa: name ?? code } })
  }

  const { refreshing, onRefresh } = useRefresh(children.refetch)
  const pending = children.isPlaceholderData
  const picker = <PeriodPicker period={period} pending={pending} />
  const refreshControl = <RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />

  if (children.isError || !data || data.rows.length === 0) {
    return (
      <ScrollView
        contentContainerStyle={{ padding: 20, gap: 18, paddingBottom: dockInset }}
        refreshControl={refreshControl}
      >
        {picker}
        {period.overview.isPending || (period.range && children.isPending) ? (
          <ReportSkeleton tiles={0} />
        ) : children.isError ? (
          <ErrorState onRetry={() => void children.refetch()} busy={children.isFetching}>
            Nie udało się wczytać pozycji.
          </ErrorState>
        ) : (
          <EmptyState title="Brak sprzedaży i strat w tym okresie">Wybierz inny okres strzałkami u góry.</EmptyState>
        )}
      </ScrollView>
    )
  }

  return (
    <ScrollView
      contentContainerStyle={{ padding: 20, paddingBottom: dockInset }}
      refreshControl={refreshControl}
      stickyHeaderIndices={[1]}
    >
      <View style={{ paddingBottom: 14 }}>{picker}</View>
      <ColumnHeader />
      <PendingContent pending={pending}>
        <TableBody>
          {[...data.rows]
            .sort((a, b) => b.figures.saleValueGross - a.figures.saleValueGross)
            .map((row) => (
              <SummaryRow
                key={row.code || 'brak'}
                code={data.level === 'PRODUCT' ? null : row.code}
                title={data.level === 'PRODUCT' ? (row.name ?? row.code) : lineName(row)}
                subtitle={data.level === 'PRODUCT' ? row.brand : null}
                figures={{
                  ...row.figures,
                  sharePercent: total ? (row.figures.saleValueGross / total) * 100 : null,
                }}
                onPress={() => open(row.code, row.name ? nomenclatureName(row.name) : null)}
              />
            ))}
        </TableBody>
      </PendingContent>
    </ScrollView>
  )
}

const styles = StyleSheet.create({
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 38,
    paddingHorizontal: 14,
    borderTopLeftRadius: 14,
    borderTopRightRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
  },
  column: { flex: 1, fontSize: 13, fontVariant: ['tabular-nums'] },
  columnTitle: { fontSize: 12, fontWeight: '600', paddingRight: 6 },
  chevron: { width: 18 },
  body: {
    borderBottomLeftRadius: 14,
    borderBottomRightRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    borderTopWidth: 0,
    overflow: 'hidden',
  },
  group: { paddingHorizontal: 14, paddingTop: 14, paddingBottom: 6 },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    paddingHorizontal: 14,
    paddingVertical: 11,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  rowTitle: { flexDirection: 'row', alignItems: 'baseline', gap: 12 },
})
