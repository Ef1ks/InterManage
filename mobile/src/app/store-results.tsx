import * as Haptics from 'expo-haptics'
import { router } from 'expo-router'
import { useMemo, useRef } from 'react'
import { Pressable, RefreshControl, ScrollView, StyleSheet, Text, View, type ScrollViewInstance } from 'react-native'
import { useQueryClient } from '@tanstack/react-query'

import { useDockInset } from '@/components/FloatingDock'
import { ChevronRightIcon } from '@/components/icons'
import {
  ChangeText,
  CompareTile,
  GoalBar,
  marginShare,
  PointsText,
  ReportList,
  TileGrid,
} from '@/components/report-parts'
import { Bone, Skeleton } from '@/components/Skeleton'
import { StoreResultsCard, StoreWeekRow } from '@/components/StoreResultsCard'
import { Card, EmptyState, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { date, percent, zloty } from '@/lib/format'
import { yearAgoRange } from '@/lib/periods'
import { useReportsOverview } from '@/lib/queries'
import { useProfitTargetProgress, useSalesComparison } from '@/lib/reports'
import { useTheme } from '@/lib/theme'
import type { StoreSummary } from '@/lib/types'
import { useRefresh } from '@/lib/use-refresh'

/**
 * Wyniki wszystkich sklepów konta z uprawnieniem Wyniki sklepów, jak strona w przeglądarce: w każdym sklepie cel marży,
 * wykres tygodnia wobec roku temu i ostatni dzień ze sprzedażą. U góry wszystkie sklepy obok siebie (tydzień i zmiana);
 * dotknięcie wiersza przewija do sklepu.
 */
export default function StoreResultsScreen() {
  const t = useTheme()
  const { resultStores, store } = useAuth()
  const dockInset = useDockInset()
  const queryClient = useQueryClient()
  const scroll = useRef<ScrollViewInstance>(null)
  const positions = useRef<Record<string, number>>({})
  const { refreshing, onRefresh } = useRefresh(() => queryClient.invalidateQueries({ queryKey: ['stores'] }))

  if (resultStores.length === 0) {
    return (
      <View style={{ padding: 20 }}>
        <EmptyState title="Brak dostępu do wyników">Żaden z Twoich sklepów nie pokazuje Ci wyników.</EmptyState>
      </View>
    )
  }

  const jump = (id: string) => {
    void Haptics.selectionAsync().catch(() => undefined)
    scroll.current?.scrollTo({ y: Math.max(0, (positions.current[id] ?? 0) - 12) })
  }

  return (
    <ScrollView
      ref={scroll}
      contentContainerStyle={{ padding: 20, gap: 32, paddingBottom: dockInset }}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />}
    >
      {resultStores.length > 1 ? (
        <ReportList>
          {resultStores.map((item, index) => (
            <StoreWeekRow
              key={item.id}
              store={item}
              current={item.id === store?.id}
              last={index === resultStores.length - 1}
              onPress={() => jump(item.id)}
            />
          ))}
        </ReportList>
      ) : null}
      {resultStores.map((item) => (
        <View
          key={item.id}
          onLayout={(event) => (positions.current[item.id] = event.nativeEvent.layout.y)}
          style={{ gap: 12 }}
        >
          <StoreSection store={item} />
        </View>
      ))}
    </ScrollView>
  )
}

function StoreSection({ store }: { store: StoreSummary }) {
  const t = useTheme()
  const overview = useReportsOverview(store.id)
  const lastSaleDate = overview.data?.lastSaleDate ?? null
  const progress = useProfitTargetProgress(store.id, lastSaleDate)

  return (
    <>
      <Text style={{ color: t.text, fontSize: 20, fontWeight: '700', paddingHorizontal: 4 }} accessibilityRole="header">
        {store.number} {store.name}
      </Text>
      {progress.data ? (
        <Card>
          <GoalBar progress={progress.data} label="Marża po likwidacjach wobec celu roku" />
        </Card>
      ) : null}
      <StoreResultsCard storeId={store.id} storeNumber={store.number} titled={false} />
      {lastSaleDate ? <LastDay store={store} day={lastSaleDate} /> : null}
    </>
  )
}

/** Ostatni dzień ze sprzedażą wobec tego samego dnia tygodnia rok temu; klik otwiera porównanie w tym sklepie. */
function LastDay({ store, day }: { store: StoreSummary; day: string }) {
  const t = useTheme()
  const { me, selectStore } = useAuth()
  const periods = useMemo(() => {
    const current = { from: day, to: day }
    return { current, previous: yearAgoRange(current) }
  }, [day])
  const comparison = useSalesComparison(store.id, periods)
  const canCompare = !!me && (me.owner || !!me.storePermissions?.[store.id]?.SALES)
  const data = comparison.data
  const now = data?.currentTotal
  const before = data?.previousTotal

  const open = () => {
    selectStore(store.id)
    router.push({ pathname: '/reports/comparison', params: { okres: 'day', data: day } })
  }

  return (
    <Pressable
      onPress={canCompare ? open : undefined}
      disabled={!canCompare}
      accessibilityRole={canCompare ? 'link' : undefined}
    >
      {({ pressed }) => (
        <View style={{ gap: 8, opacity: pressed ? 0.8 : 1 }}>
          <View style={styles.dayHeader}>
            <Muted>
              Ostatni dzień: <Text style={{ color: t.text, fontWeight: '600' }}>{date(day)}</Text> wobec{' '}
              {date(periods.previous.from)}
            </Muted>
            {canCompare ? <ChevronRightIcon color={t.mutedText} size={16} /> : null}
          </View>
          {comparison.isError ? (
            <Muted>Nie udało się wczytać porównania dnia.</Muted>
          ) : !now || !before ? (
            <Skeleton>
              <TileGrid>
                {[0, 1].map((index) => (
                  <View key={index} style={{ flexGrow: 1, flexBasis: '45%' }}>
                    <Bone height={98} radius={14} />
                  </View>
                ))}
              </TileGrid>
            </Skeleton>
          ) : (
            <TileGrid>
              <CompareTile
                label="Sprzedaż brutto"
                value={zloty(now.saleValueGross)}
                change={<ChangeText previous={before.saleValueGross} current={now.saleValueGross} />}
                previousLabel={before.saleValueGross > 0 ? zloty(before.saleValueGross) : null}
              />
              <CompareTile
                label="Marża"
                value={zloty(now.marginValue)}
                detail={`${percent(marginShare(now.marginValue, now.saleValueGross))} od brutto`}
                change={
                  <PointsText
                    previous={marginShare(before.marginValue, before.saleValueGross)}
                    current={marginShare(now.marginValue, now.saleValueGross)}
                  />
                }
                previousLabel={
                  before.saleValueGross > 0 ? percent(marginShare(before.marginValue, before.saleValueGross)) : null
                }
              />
            </TileGrid>
          )}
        </View>
      )}
    </Pressable>
  )
}

const styles = StyleSheet.create({
  dayHeader: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', paddingHorizontal: 4 },
})
