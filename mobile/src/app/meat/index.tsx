import * as Haptics from 'expo-haptics'
import { router } from 'expo-router'
import { memo, useCallback, useState } from 'react'
import { ActivityIndicator, FlatList, Pressable, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ChartIcon, ChevronRightIcon } from '@/components/icons'
import { Segmented } from '@/components/report-parts'
import { Badge, Button, Card, ErrorText, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { pickImages } from '@/lib/chat-images'
import { addDays, date } from '@/lib/format'
import { useMeatDeliveries, useScanMeatDocument, type MeatDeliverySummary } from '@/lib/meat'
import { useTheme } from '@/lib/theme'
import { todayIso } from '@/lib/week'

type Range = '30' | '90' | '365'

const RANGES: { value: Range; label: string }[] = [
  { value: '30', label: '30 dni' },
  { value: '90', label: '90 dni' },
  { value: '365', label: 'Rok' },
]

/**
 * Zakup mięsa: zdjęcie papierowego WZ zakładu, z którego AI odczytuje dostawcę, numer, datę i ceny netto za kg, oraz
 * wprowadzone dokumenty. Odczyt sprawdza się i zapisuje na ekranie dokumentu.
 */
export default function MeatScreen() {
  const t = useTheme()
  const { me, store } = useAuth()
  const dockInset = useDockInset()
  const [range, setRange] = useState<Range>('30')
  const today = todayIso()
  const storeId = store?.id ?? ''
  const deliveries = useMeatDeliveries(storeId, addDays(today, -Number(range)), today)
  const scan = useScanMeatDocument(storeId)
  const [error, setError] = useState<string | null>(null)
  const open = useCallback((id: string) => router.push({ pathname: '/meat/document', params: { id } }), [])

  if (!me || !store) return <Loading />
  const canEdit = me.owner || me.permissions.MEAT_PURCHASES === 'EDIT'

  const take = async (source: 'camera' | 'library') => {
    setError(null)
    try {
      const picked = await pickImages(source, 1)
      if (picked === null) {
        setError(source === 'camera' ? 'Brak zgody na aparat.' : 'Brak zgody na zdjęcia.')
        return
      }
      if (!picked[0]) return
      const result = await scan.mutateAsync(picked[0])
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined)
      if (result.scanId) router.push({ pathname: '/meat/document', params: { scan: result.scanId } })
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'Nie udało się odczytać dokumentu.')
    }
  }

  const header = (
    <View style={{ gap: 20, paddingBottom: 14 }}>
      {canEdit ? (
        <Card>
          <Text style={{ color: t.text, fontSize: 17, fontWeight: '700' }}>Nowy dokument WZ</Text>
          <Muted style={{ lineHeight: 19 }}>
            Zrób zdjęcie całego dokumentu. AI odczyta dostawcę, numer, datę i ceny netto za kg, a Ty sprawdzisz je przed
            zapisem.
          </Muted>
          {scan.isPending ? (
            <View style={styles.reading} accessibilityLiveRegion="polite">
              <ActivityIndicator color={t.text} />
              <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Odczytuję dokument…</Text>
            </View>
          ) : (
            <View style={{ gap: 10, marginTop: 4 }}>
              <Button title="Zrób zdjęcie WZ" onPress={() => void take('camera')} />
              <Button title="Wybierz z galerii" variant="secondary" onPress={() => void take('library')} />
              <Button title="Wpisz ręcznie" variant="ghost" onPress={() => router.push('/meat/document')} />
            </View>
          )}
          {error ? <ErrorText>{error}</ErrorText> : null}
        </Card>
      ) : null}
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
  reading: { flexDirection: 'row', alignItems: 'center', gap: 10, paddingVertical: 14 },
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
