import { router } from 'expo-router'
import { useState, type ReactNode } from 'react'
import { Pressable, RefreshControl, ScrollView, StyleSheet, Text, View } from 'react-native'

import { Chip, ChipScroll, FilterChips } from '@/components/FilterChips'
import { useDockInset } from '@/components/FloatingDock'
import { ChevronRightIcon } from '@/components/icons'
import { PendingContent, PeriodPicker, ReportList, ReportRow, useReportPeriod } from '@/components/report-parts'
import { ReportSkeleton } from '@/components/Skeleton'
import { EmptyState, ErrorState, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { nomenclatureName, percent, quantity, zloty } from '@/lib/format'
import { useCounterReport, useCounterStores } from '@/lib/reports'
import { useTheme } from '@/lib/theme'
import type { CounterFigures, CounterReport, CounterValues } from '@/lib/types'
import { useRefresh } from '@/lib/use-refresh'

const REGIONS = [
  { code: '24', label: 'Mięso' },
  { code: '36', label: 'Garmaż' },
  { code: '46', label: 'Drób' },
]

type Metric = 'SALE' | 'MARGIN_PERCENT' | 'MARGIN' | 'QUANTITY' | 'LOSSES' | 'SHARE'

const METRICS: { value: Metric; label: string }[] = [
  { value: 'SALE', label: 'Sprzedaż' },
  { value: 'MARGIN_PERCENT', label: 'Marża %' },
  { value: 'MARGIN', label: 'Marża zł' },
  { value: 'QUANTITY', label: 'Ilość' },
  { value: 'LOSSES', label: 'Likwidacje' },
  { value: 'SHARE', label: 'Udział' },
]

/** Jak w przeglądarce: bez kolorów najwyższej i najniższej wartości przy likwidacjach. */
const UNCOLORED: Metric[] = ['LOSSES']

/** Najwyżej 6 sklepów razem z bieżącym (CounterReportService.MAX_STORES). */
const MAX_OTHER_STORES = 5

function value(metric: Metric, figures: CounterFigures | null): number | null {
  if (!figures) return null
  switch (metric) {
    case 'SALE':
      return figures.saleValueGross
    case 'MARGIN':
      return figures.marginValue
    case 'MARGIN_PERCENT':
      return figures.marginPercent
    case 'QUANTITY':
      return figures.quantity
    case 'LOSSES':
      return figures.lossValue
    case 'SHARE':
      return figures.sharePercent
  }
}

function format(metric: Metric, amount: number | null) {
  if (amount == null) return '–'
  if (metric === 'MARGIN_PERCENT' || metric === 'SHARE') return percent(amount)
  if (metric === 'QUANTITY') return quantity(Math.round(amount * 10) / 10)
  return zloty(amount)
}

/**
 * Raport lady (mięso 24, garmaż 36, drób 46; następca arkusza „36 szczegółowo”): rejon → rodzina → podrodzina → artykuł,
 * marża po likwidacjach, porównanie z innymi sklepami (najwyższa wartość zielona, najniższa czerwona).
 */
export default function CounterScreen() {
  const t = useTheme()
  const { store } = useAuth()
  const dockInset = useDockInset()
  const storeId = store?.id ?? ''
  const period = useReportPeriod(storeId, 'week')
  const [regions, setRegions] = useState(REGIONS.map((region) => region.code))
  const [others, setOthers] = useState<string[]>([])
  const [metric, setMetric] = useState<Metric>('SALE')
  const storeOptions = useCounterStores(storeId)
  const report = useCounterReport(storeId, period.range, regions, others)
  const data = report.data
  const { refreshing, onRefresh } = useRefresh(report.refetch)

  const toggleRegion = (code: string) => {
    setRegions((current) =>
      current.includes(code)
        ? current.length > 1
          ? current.filter((item) => item !== code)
          : current
        : REGIONS.map((region) => region.code).filter((item) => item === code || current.includes(item)),
    )
  }
  const toggleStore = (id: string) => {
    setOthers((current) =>
      current.includes(id)
        ? current.filter((item) => item !== id)
        : current.length < MAX_OTHER_STORES
          ? [...current, id]
          : current,
    )
  }

  return (
    <ScrollView
      contentContainerStyle={{ padding: 20, gap: 18, paddingBottom: dockInset }}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />}
    >
      <PeriodPicker period={period} pending={report.isPlaceholderData} />

      <View style={{ gap: 14 }}>
        <Filter label="Rejony">
          <ChipScroll>
            {REGIONS.map((region) => (
              <Chip
                key={region.code}
                multiple
                label={`${region.code} ${region.label}`}
                selected={regions.includes(region.code)}
                onPress={() => toggleRegion(region.code)}
              />
            ))}
          </ChipScroll>
        </Filter>
        {storeOptions.data && storeOptions.data.length > 0 ? (
          <Filter
            label={
              others.length === MAX_OTHER_STORES
                ? `Porównaj ze sklepami (wybrane ${MAX_OTHER_STORES}, więcej się nie da)`
                : 'Porównaj ze sklepami'
            }
          >
            <ChipScroll>
              {storeOptions.data.map((option) => (
                <Chip
                  key={option.id}
                  multiple
                  label={option.number}
                  selected={others.includes(option.id)}
                  disabled={others.length === MAX_OTHER_STORES && !others.includes(option.id)}
                  onPress={() => toggleStore(option.id)}
                />
              ))}
            </ChipScroll>
          </Filter>
        ) : null}
        <Filter label="Pokaż">
          <FilterChips options={METRICS} value={metric} onChange={setMetric} />
        </Filter>
      </View>

      {period.overview.isPending || (period.range && report.isPending) ? (
        <ReportSkeleton tiles={0} rows={7} />
      ) : report.isError ? (
        <ErrorState onRetry={() => void report.refetch()} busy={report.isFetching}>
          Nie udało się wczytać raportu lady.
        </ErrorState>
      ) : !data ? (
        <EmptyState title="Sklep nie ma jeszcze sprzedaży">
          Raport pojawi się po wgraniu pierwszego raportu sprzedaży.
        </EmptyState>
      ) : (
        <PendingContent pending={report.isPlaceholderData}>
          <View style={{ gap: 18 }}>
            <StoreTotals report={data} />
            {metric === 'MARGIN' || metric === 'MARGIN_PERCENT' ? (
              <Muted style={{ lineHeight: 19 }}>
                Marża po likwidacjach: sprzedaż netto − zakup FIFO − likwidacje z okresu, % od sprzedaży brutto.
              </Muted>
            ) : null}
            <CounterTree report={data} metric={metric} />
          </View>
        </PendingContent>
      )}
      <Muted style={{ paddingHorizontal: 4 }}>Wydruk i łączenie artykułów sklepów są w przeglądarce.</Muted>
    </ScrollView>
  )
}

function Filter({ label, children }: { label: string; children: ReactNode }) {
  const t = useTheme()
  return (
    <View style={{ gap: 8 }}>
      <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '600' }}>{label}</Text>
      {children}
    </View>
  )
}

/** Sprzedaż i marża po likwidacjach całej lady, jeden wiersz na sklep. */
function StoreTotals({ report }: { report: CounterReport }) {
  const t = useTheme()
  return (
    <ReportList>
      {report.stores.map((store, index) => {
        const figures = report.total[index]
        return (
          <ReportRow
            key={store.id}
            flush
            title={`Sklep ${store.number}`}
            subtitle={index === 0 && report.stores.length > 1 ? 'ten sklep' : null}
            value={
              <Text style={{ color: t.text, fontSize: 18, fontWeight: '700', fontVariant: ['tabular-nums'] }}>
                {zloty(figures?.saleValueGross)}
              </Text>
            }
            aside={
              <View style={{ alignItems: 'flex-end', gap: 1 }}>
                <Muted style={{ fontVariant: ['tabular-nums'] }}>
                  marża {percent(figures?.marginPercent)} · {zloty(figures?.marginValue)}
                </Muted>
                <Muted style={{ fontVariant: ['tabular-nums'] }}>likwidacje {zloty(figures?.lossValue)}</Muted>
              </View>
            }
          />
        )
      })}
    </ReportList>
  )
}

function CounterTree({ report, metric }: { report: CounterReport; metric: Metric }) {
  const [open, setOpen] = useState<Set<string>>(() => new Set())
  const toggle = (key: string) =>
    setOpen((current) => {
      const next = new Set(current)
      if (next.has(key)) next.delete(key)
      else next.add(key)
      return next
    })
  const numbers = report.stores.map((store) => store.number)

  return (
    <View style={{ gap: 16 }}>
      {report.regions.map((region) => (
        <View key={region.code} style={{ gap: 8 }}>
          <ValuesRow
            title={`${region.code} ${nomenclatureName(region.name ?? '')}`}
            values={region.values}
            metric={metric}
            numbers={numbers}
            level="region"
          />
          <ReportList>
            {region.families.map((family) => {
              const familyKey = `f${family.code}`
              const familyOpen = open.has(familyKey)
              return (
                <View key={family.code}>
                  <ValuesRow
                    title={`${family.code.slice(2)} ${nomenclatureName(family.name ?? '')}`}
                    values={family.values}
                    metric={metric}
                    numbers={numbers}
                    level="family"
                    expanded={familyOpen}
                    onPress={() => toggle(familyKey)}
                  />
                  {familyOpen
                    ? family.subfamilies.map((subfamily) => {
                        const subKey = `s${subfamily.code}`
                        const subOpen = open.has(subKey)
                        return (
                          <View key={subfamily.code}>
                            <ValuesRow
                              title={`${subfamily.code.slice(4)} ${nomenclatureName(subfamily.name ?? '')}`}
                              values={subfamily.values}
                              metric={metric}
                              numbers={numbers}
                              level="subfamily"
                              expanded={subOpen}
                              onPress={() => toggle(subKey)}
                            />
                            {subOpen
                              ? subfamily.articles.map((article) => (
                                  <ValuesRow
                                    key={article.itm8}
                                    title={article.name ?? article.itm8}
                                    subtitle={article.brand}
                                    values={article.values}
                                    metric={metric}
                                    numbers={numbers}
                                    level="article"
                                    onPress={() =>
                                      router.push({ pathname: '/article/[itm8]', params: { itm8: article.itm8 } })
                                    }
                                  />
                                ))
                              : null}
                          </View>
                        )
                      })
                    : null}
                </View>
              )
            })}
          </ReportList>
        </View>
      ))}
    </View>
  )
}

const INDENT = { region: 0, family: 0, subfamily: 16, article: 40 }

/** Wiersz drzewa: nazwa, a pod nią wartości miary w każdym sklepie (przy jednym sklepie po prawej). */
function ValuesRow({
  title,
  subtitle,
  values,
  metric,
  numbers,
  level,
  expanded,
  onPress,
}: {
  title: string
  subtitle?: string | null
  values: CounterValues
  metric: Metric
  numbers: string[]
  level: keyof typeof INDENT
  expanded?: boolean
  onPress?: () => void
}) {
  const t = useTheme()
  const amounts = values.map((figures) => value(metric, figures))
  const known = amounts.filter((amount): amount is number => amount != null)
  const colored = numbers.length > 1 && known.length > 1 && !UNCOLORED.includes(metric)
  const max = colored ? Math.max(...known) : null
  const min = colored ? Math.min(...known) : null
  const single = numbers.length === 1
  const isRegion = level === 'region'
  const tree = level === 'family' || level === 'subfamily'

  const amountText = (amount: number | null, index: number) => {
    const color =
      amount != null && max !== min && amount === max
        ? t.up
        : amount != null && max !== min && amount === min
          ? t.danger
          : t.text
    return (
      <Text
        key={index}
        style={{ color, fontSize: single ? 15 : 13, fontWeight: '700', fontVariant: ['tabular-nums'] }}
        numberOfLines={1}
      >
        {format(metric, amount)}
      </Text>
    )
  }

  return (
    <Pressable
      onPress={onPress}
      disabled={!onPress}
      accessibilityRole={onPress ? 'button' : undefined}
      accessibilityState={tree ? { expanded: !!expanded } : undefined}
      style={({ pressed }) => [
        styles.row,
        { borderColor: t.border, paddingLeft: 14 + INDENT[level] },
        isRegion && styles.regionRow,
        pressed && onPress ? { backgroundColor: t.muted } : null,
      ]}
    >
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 8 }}>
        {tree ? (
          <View style={{ transform: [{ rotate: expanded ? '90deg' : '0deg' }] }}>
            <ChevronRightIcon color={t.mutedText} size={16} />
          </View>
        ) : null}
        <View style={{ flex: 1, gap: 1 }}>
          <Text
            style={{
              color: t.text,
              fontSize: isRegion ? 17 : 14,
              fontWeight: isRegion ? '700' : level === 'article' ? '400' : '600',
            }}
            numberOfLines={2}
          >
            {title}
          </Text>
          {subtitle ? <Muted style={{ fontSize: 12 }}>{subtitle}</Muted> : null}
        </View>
        {single ? amountText(amounts[0], 0) : null}
        {level === 'article' ? <ChevronRightIcon color={t.mutedText} size={16} /> : null}
      </View>
      {!single ? (
        <View style={styles.storeValues}>
          {amounts.map((amount, index) => (
            <View key={numbers[index]} style={styles.storeValue}>
              <Text style={{ color: t.mutedText, fontSize: 11 }}>{numbers[index]}</Text>
              {amountText(amount, index)}
            </View>
          ))}
        </View>
      ) : null}
    </Pressable>
  )
}

const styles = StyleSheet.create({
  row: {
    minHeight: 48,
    justifyContent: 'center',
    paddingRight: 14,
    paddingVertical: 11,
    gap: 6,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  regionRow: { borderBottomWidth: 0, paddingVertical: 4, paddingLeft: 4 },
  storeValues: { flexDirection: 'row', flexWrap: 'wrap', gap: 12, paddingLeft: 24 },
  storeValue: { minWidth: 70, gap: 1 },
})
