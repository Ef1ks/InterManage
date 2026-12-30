import { router } from 'expo-router'
import { memo, useCallback, useState } from 'react'
import { FlatList, Pressable, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ChartIcon, ChevronRightIcon } from '@/components/icons'
import { MeatScanQueue, NewMeatDocument } from '@/components/meat-scans'
import { Segmented } from '@/components/report-parts'
import { SnackHost } from '@/components/Snackbar'
import { Badge, Button, ErrorText, Loading, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { addDays, date } from '@/lib/format'
import { useMeatDeliveries, type MeatDeliverySummary } from '@/lib/meat'
import { useTheme } from '@/lib/theme'
import { todayIso } from '@/lib/week'

type Range = '30' | '90' | '365'

const RANGES: { value: Range; label: string }[] = [
  { value: '30', label: '30 dni' },
  { value: '90', label: '90 dni' },
  { value: '365', label: 'Rok' },
]

/**
 * Zakup mięsa: zdjęcia papierowego WZ zakładu, z których AI odczytuje dostawcę, numer, datę i ceny netto za kg, oraz
 * wprowadzone dokumenty. Zdjęcia idą na serwer i AI czyta je w tle, więc od razu można robić następne; gotowe
 * odczyty czekają w kolejce, a sprawdza się je i zapisuje na ekranie dokumentu.
 */
export default function MeatScreen() {
  const t = useTheme()
  const { me, store } = useAuth()
  const dockInset = useDockInset()
  const [range, setRange] = useState<Range>('30')
  const today = todayIso()
  const storeId = store?.id ?? ''
  const deliveries = useMeatDeliveries(storeId, addDays(today, -Number(range)), today)
  const open = useCallback((id: string) => router.push({ pathname: '/meat/document', params: { id } }), [])
  const canEdit = !!me && (me.owner || me.permissions.MEAT_PURCHASES === 'EDIT')

  if (!me || !store) return <Loading />

  const header = (
    <View style={{ gap: 20, paddingBottom: 14 }}>
      {canEdit ? <NewMeatDocument storeId={storeId} /> : null}
      {canEdit ? <MeatScanQueue storeId={storeId} /> : null}
      <Pressable
        onPress={() => router.push('/meat/report')}
        accessibilityRole="link"
        style={({ pressed }) => [
          styles.row,
          { backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1, marginBottom: 0 },
        ]}
      >
        <ChartIcon color={t.chartNow} size={22} />
        <View style={{ flex: 1, gap: 1 }}>
          <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Porównanie cen</Text>
          <Muted>Zakup, sprzedaż i marża w sklepach</Muted>
        </View>
        <ChevronRightIcon color={t.mutedText} size={18} />
      </Pressable>
      <View style={{ gap: 10 }}>
        <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '600', paddingHorizontal: 4 }}>
          Wprowadzone dokumenty{deliveries.data ? ` · ${deliveries.data.length}` : ''}
        </Text>
        <Segmented options={RANGES} value={range} onChange={setRange} />
      </View>
    </View>
  )

  return (
    <View style={{ flex: 1 }}>
      <FlatList
        data={deliveries.data}
        keyExtractor={(item) => item.id}
        renderItem={({ item }) => <DeliveryRow delivery={item} onOpen={open} />}
        ListHeaderComponent={header}
        ListEmptyComponent={
          deliveries.isPending ? (
            <Loading />
          ) : deliveries.isError ? (
            <View style={{ gap: 12 }}>
              <ErrorText>Nie udało się wczytać dokumentów.</ErrorText>
              <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void deliveries.refetch()} />
            </View>
          ) : (
            <Muted style={{ paddingHorizontal: 4 }}>W tym okresie nie wprowadzono dokumentów WZ.</Muted>
          )
        }
        contentContainerStyle={{ padding: 20, paddingBottom: dockInset }}
        onRefresh={() => void deliveries.refetch()}
        refreshing={deliveries.isRefetching}
      />
      <SnackHost bottom={dockInset} />
    </View>
  )
}

const DeliveryRow = memo(function DeliveryRow({
  delivery,
  onOpen,
}: {
  delivery: MeatDeliverySummary
  onOpen: (id: string) => void
}) {
  const t = useTheme()
  return (
    <Pressable
      onPress={() => onOpen(delivery.id)}
      accessibilityRole="button"
      style={({ pressed }) => [
        styles.row,
        { backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
      ]}
    >
      <View style={{ flex: 1, gap: 3 }}>
        <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
          {delivery.supplier.name}
        </Text>
        <Muted>
          {date(delivery.deliveryDate)} · {delivery.documentNumber} · pozycji: {delivery.lineCount}
        </Muted>
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 6, marginTop: 2 }}>
          {delivery.batchNumber ? <Badge>partia {delivery.batchNumber}</Badge> : null}
          {delivery.fromKsef ? <Badge tone="info">z KSeF</Badge> : null}
          {delivery.hasScan ? <Badge tone="ok">ze skanem</Badge> : null}
        </View>
      </View>
      <ChevronRightIcon color={t.mutedText} size={18} />
    </Pressable>
  )
})

const styles = StyleSheet.create({
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 56,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 14,
    paddingVertical: 12,
    marginBottom: 10,
  },
})
