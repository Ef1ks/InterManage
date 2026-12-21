import { useQueryClient } from '@tanstack/react-query'
import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { router } from 'expo-router'
import { memo, useCallback, useState } from 'react'
import { ActivityIndicator, FlatList, Pressable, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ChartIcon, ChevronRightIcon } from '@/components/icons'
import { Segmented } from '@/components/report-parts'
import { Badge, Button, Card, ErrorText, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { MAX_IMAGES, pickImages } from '@/lib/chat-images'
import { addDays, date } from '@/lib/format'
import {
  dropMeatUpload,
  retryMeatUpload,
  uploadMeatScans,
  useMeatDeliveries,
  useMeatScanActions,
  useMeatScanQueue,
  useMeatUploads,
  type MeatDeliverySummary,
  type MeatScanJob,
  type MeatUpload,
} from '@/lib/meat'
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
 * wprowadzone dokumenty. Zdjęcie idzie na serwer i AI czyta je w tle, więc od razu można robić następne; gotowe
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
  const queryClient = useQueryClient()
  const [error, setError] = useState<string | null>(null)
  const open = useCallback((id: string) => router.push({ pathname: '/meat/document', params: { id } }), [])
  const canEdit = !!me && (me.owner || me.permissions.MEAT_PURCHASES === 'EDIT')
  const queue = useMeatScanQueue(storeId, canEdit)
  const uploads = useMeatUploads(storeId)
  const scanActions = useMeatScanActions(storeId)
  /** Odrzucone przed chwilą: zostają w liście z „Przywróć”, póki ekran jest otwarty. */
  const [dismissed, setDismissed] = useState<MeatScanJob[]>([])

  if (!me || !store) return <Loading />

  const take = async (source: 'camera' | 'library') => {
    setError(null)
    try {
      const picked = await pickImages(source, source === 'camera' ? 1 : MAX_IMAGES)
      if (picked === null) {
        setError(source === 'camera' ? 'Brak zgody na aparat.' : 'Brak zgody na zdjęcia.')
        return
      }
      if (picked.length === 0) return
      uploadMeatScans(queryClient, storeId, picked)
      void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => undefined)
    } catch {
      setError('Nie udało się przygotować zdjęcia.')
    }
  }

  const fail = (e: Error) => setError(e instanceof ApiError ? e.message : 'Nie udało się.')
  const dismiss = (job: MeatScanJob) =>
    scanActions.dismiss.mutate(job.scanId, {
      onSuccess: () => setDismissed((current) => [job, ...current.filter((item) => item.scanId !== job.scanId)]),
      onError: fail,
    })
  const restore = (job: MeatScanJob) =>
    scanActions.restore.mutate(job.scanId, {
      onSuccess: () => setDismissed((current) => current.filter((item) => item.scanId !== job.scanId)),
      onError: fail,
    })
  const jobs = (queue.data ?? []).filter((job) => !dismissed.some((item) => item.scanId === job.scanId))
  const waiting = uploads.length + jobs.length

  const header = (
    <View style={{ gap: 20, paddingBottom: 14 }}>
      {canEdit ? (
        <Card>
          <Text style={{ color: t.text, fontSize: 17, fontWeight: '700' }}>Nowy dokument WZ</Text>
          <Muted style={{ lineHeight: 19 }}>
            Zrób zdjęcie całego dokumentu. AI odczyta w tle dostawcę, numer, datę i ceny netto za kg, a Ty w tym czasie
            możesz fotografować kolejne WZ. Gotowe odczyty sprawdzisz przed zapisem.
          </Muted>
          <View style={{ gap: 10, marginTop: 4 }}>
            <Button title="Zrób zdjęcie WZ" onPress={() => void take('camera')} />
            <Button title="Wybierz z galerii" variant="secondary" onPress={() => void take('library')} />
            <Button title="Wpisz ręcznie" variant="ghost" onPress={() => router.push('/meat/document')} />
          </View>
          {error ? <ErrorText>{error}</ErrorText> : null}
        </Card>
      ) : null}
      {canEdit && (waiting > 0 || dismissed.length > 0) ? (
        <View style={{ gap: 10 }}>
          <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '600', paddingHorizontal: 4 }}>
            Zdjęcia WZ{waiting > 0 ? ` · ${waiting}` : ''}
          </Text>
          {uploads.map((upload) => (
            <UploadRow key={upload.key} upload={upload} />
          ))}
          {jobs.map((job) => (
            <JobRow
              key={job.scanId}
              job={job}
              busy={scanActions.retry.isPending && scanActions.retry.variables === job.scanId}
              onRetry={(scanId) => scanActions.retry.mutate(scanId, { onError: fail })}
              onDismiss={dismiss}
            />
          ))}
          {dismissed.map((job) => (
            <View key={job.scanId} style={[styles.row, styles.dismissed, { borderColor: t.border }]}>
              <Text style={{ flex: 1, color: t.mutedText, fontSize: 14 }} numberOfLines={1}>
                Odrzucono{job.supplierName ? `: ${job.supplierName}` : ''}
              </Text>
              <Button title="Przywróć" variant="ghost" onPress={() => restore(job)} />
            </View>
          ))}
          {queue.isError ? <ErrorText>Nie udało się wczytać zdjęć w odczycie.</ErrorText> : null}
        </View>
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

/** Zdjęcie jeszcze w drodze na serwer albo niewysłane (wtedy z „Ponów”). */
const UploadRow = memo(function UploadRow({ upload }: { upload: MeatUpload }) {
  const t = useTheme()
  const queryClient = useQueryClient()
  return (
    <View style={[styles.row, styles.flat, { backgroundColor: t.card, borderColor: t.border }]}>
      <Image source={{ uri: upload.photo.uri }} style={[styles.thumb, { backgroundColor: t.muted }]} />
      <View style={{ flex: 1, gap: 6 }}>
        {upload.error ? (
          <>
            <Text style={{ color: t.danger, fontSize: 14, fontWeight: '600' }}>{upload.error}</Text>
            <View style={styles.actions}>
              <Button title="Ponów" variant="secondary" onPress={() => retryMeatUpload(queryClient, upload.key)} />
              <Button title="Usuń zdjęcie" variant="ghost" onPress={() => dropMeatUpload(upload.key)} />
            </View>
          </>
        ) : (
          <View style={styles.reading} accessibilityLiveRegion="polite">
            <ActivityIndicator color={t.text} />
            <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Wysyłam zdjęcie…</Text>
          </View>
        )}
      </View>
    </View>
  )
})

/** Zdjęcie na serwerze: czytane, gotowe do sprawdzenia (dotknięcie otwiera) albo nieudane. */
const JobRow = memo(function JobRow({
  job,
  busy,
  onRetry,
  onDismiss,
}: {
  job: MeatScanJob
  busy: boolean
  onRetry: (scanId: string) => void
  onDismiss: (job: MeatScanJob) => void
}) {
  const t = useTheme()
  if (job.status === 'READING') {
    return (
      <View style={[styles.row, styles.flat, { backgroundColor: t.card, borderColor: t.border }]}>
        <View style={styles.reading} accessibilityLiveRegion="polite">
          <ActivityIndicator color={t.text} />
          <View style={{ gap: 1 }}>
            <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Odczytuję dokument…</Text>
            <Muted>wysłane o {time(job.createdAt)}</Muted>
          </View>
        </View>
      </View>
    )
  }
  if (job.status === 'FAILED') {
    return (
      <View style={[styles.row, styles.flat, { backgroundColor: t.card, borderColor: t.border }]}>
        <View style={{ flex: 1, gap: 6 }}>
          <Text style={{ color: t.danger, fontSize: 14, fontWeight: '600' }}>
            {job.error ?? 'Nie udało się odczytać dokumentu.'}
          </Text>
          <Muted>wysłane o {time(job.createdAt)}</Muted>
          <View style={styles.actions}>
            <Button title="Odczytaj ponownie" variant="secondary" loading={busy} onPress={() => onRetry(job.scanId)} />
            <Button title="Odrzuć" variant="ghost" onPress={() => onDismiss(job)} />
          </View>
        </View>
      </View>
    )
  }
  return (
    <Pressable
      onPress={() => router.push({ pathname: '/meat/document', params: { scan: job.scanId } })}
      onLongPress={() => onDismiss(job)}
      accessibilityRole="button"
      accessibilityHint="Otwiera odczyt do sprawdzenia, przytrzymanie odrzuca"
      style={({ pressed }) => [
        styles.row,
        styles.flat,
        { backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
      ]}
    >
      <View style={{ flex: 1, gap: 3 }}>
        <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
          {job.supplierName ?? 'Dostawca nierozpoznany'}
        </Text>
        <Muted>
          {[job.deliveryDate && date(job.deliveryDate), job.documentNumber, `pozycji: ${job.lineCount}`]
            .filter(Boolean)
            .join(' · ')}
        </Muted>
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 6, marginTop: 2 }}>
          {job.duplicateId ? <Badge tone="warn">już wprowadzony</Badge> : <Badge tone="info">do sprawdzenia</Badge>}
        </View>
      </View>
      <ChevronRightIcon color={t.mutedText} size={18} />
    </Pressable>
  )
})

const time = (iso: string) => {
  const value = new Date(iso)
  return `${value.getHours()}:${String(value.getMinutes()).padStart(2, '0')}`
}

const styles = StyleSheet.create({
  reading: { flexDirection: 'row', alignItems: 'center', gap: 10, paddingVertical: 4 },
  thumb: { width: 44, height: 56, borderRadius: 8 },
  actions: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  flat: { marginBottom: 0 },
  dismissed: { marginBottom: 0, borderStyle: 'dashed' },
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
