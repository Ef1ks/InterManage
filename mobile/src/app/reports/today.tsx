import { useQueryClient } from '@tanstack/react-query'
import { RefreshControl, ScrollView, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ReportSkeleton } from '@/components/Skeleton'
import { Card, EmptyState, ErrorState, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { nomenclatureName, percent, zloty } from '@/lib/format'
import { useTodayPanel } from '@/lib/queries'
import { useTheme } from '@/lib/theme'
import type { TodayPanel } from '@/lib/types'
import { useRefresh } from '@/lib/use-refresh'

/** Największe działy trwającego dnia; na ekranie głównym zostaje sam obrót, klienci i koszyk. */
export default function TodaySalesScreen() {
  const { store } = useAuth()
  if (!store) return null
  return <Today key={store.id} storeId={store.id} />
}

function Today({ storeId }: { storeId: string }) {
  const t = useTheme()
  const dockInset = useDockInset()
  const queryClient = useQueryClient()
  const { data, isError, isFetching, refetch } = useTodayPanel(storeId)
  const { refreshing, onRefresh } = useRefresh(() =>
    queryClient.refetchQueries({ queryKey: ['stores', storeId, 'today'] }),
  )

  if (!data) {
    return isError ? (
      <ErrorState onRetry={() => void refetch()} busy={isFetching}>
        Nie udało się wczytać sprzedaży.
      </ErrorState>
    ) : (
      <ReportSkeleton tiles={0} />
    )
  }
  return (
    <ScrollView
      contentContainerStyle={{ padding: 20, gap: 12, paddingBottom: dockInset }}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />}
    >
      {data.departments.length > 0 ? (
        <Departments data={data} />
      ) : (
        <EmptyState title="Nie ma jeszcze działów">
          Pojawią się po pierwszym dzisiejszym pobraniu sprzedaży z Mercalys.
        </EmptyState>
      )}
    </ScrollView>
  )
}

function Departments({ data }: { data: TodayPanel }) {
  const t = useTheme()
  const largest = Math.max(1, ...data.departments.map((row) => row.gross))
  return (
    <Card style={{ gap: 14 }}>
      <Muted>Największe działy{data.departmentsAt ? ` · stan na ${data.departmentsAt.slice(11, 16)}` : ''}</Muted>
      {data.departments.map((row) => (
        <View key={row.code} style={{ gap: 5 }}>
          <View style={styles.row}>
            <Text style={[styles.name, { color: t.text }]} numberOfLines={1}>
              {row.name ? nomenclatureName(row.name) : 'Bez nomenklatury'}
            </Text>
            <Text style={[styles.value, { color: t.text }]}>{zloty(row.gross)}</Text>
          </View>
          <View style={[styles.track, { backgroundColor: t.muted }]}>
            <View style={[styles.bar, { backgroundColor: t.chartNow, width: `${(row.gross / largest) * 100}%` }]} />
          </View>
          <Muted style={{ fontSize: 12 }}>
            {percent(row.share)} obrotu{row.previousShare != null ? `, tydzień temu ${percent(row.previousShare)}` : ''}
          </Muted>
        </View>
      ))}
    </Card>
  )
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  name: { flex: 1, fontSize: 15 },
  value: { fontSize: 15, fontWeight: '600', fontVariant: ['tabular-nums'] },
  track: { height: 6, borderRadius: 3, overflow: 'hidden' },
  bar: { height: 6, borderRadius: 3 },
})
