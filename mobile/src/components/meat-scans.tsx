import { useQueryClient } from '@tanstack/react-query'
import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { router } from 'expo-router'
import { memo, useState } from 'react'
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native'

import { CameraIcon, ChevronRightIcon, ImageIcon, TrashIcon } from '@/components/icons'
import { showError, showSnack } from '@/components/Snackbar'
import { Badge, Button, Card, ErrorText, Muted } from '@/components/ui'
import { pickImages, type PickedImage } from '@/lib/chat-images'
import { date, timeOf } from '@/lib/format'
import {
  dropMeatUpload,
  MAX_MEAT_PAGES,
  restoreMeatUpload,
  retryMeatUpload,
  setMeatPages,
  uploadMeatScans,
  useMeatPages,
  useMeatScanActions,
  useMeatScanQueue,
  useMeatUploads,
  type MeatScanJob,
  type MeatUpload,
} from '@/lib/meat'
import { useTheme } from '@/lib/theme'

const photoCount = (count: number) => {
  if (count === 1) return '1 zdjęcie'
  const last = count % 10
  return `${count} ${last >= 2 && last <= 4 && (count < 12 || count > 14) ? 'zdjęcia' : 'zdjęć'}`
}

/**
 * Nowy dokument WZ: jedno albo kilka zdjęć (kolejne strony), które AI czyta razem. Zdjęcia czekają tu do „Odczytaj
 * dokument”, a po wysłaniu od razu można fotografować następny WZ.
 */
export function NewMeatDocument({ storeId }: { storeId: string }) {
  const t = useTheme()
  const queryClient = useQueryClient()
  const pages = useMeatPages(storeId)
  const [error, setError] = useState<string | null>(null)
  const [preparing, setPreparing] = useState(false)
  const full = pages.length >= MAX_MEAT_PAGES

  const add = async (source: 'camera' | 'library') => {
    setError(null)
    setPreparing(true)
    try {
      const picked = await pickImages(source, source === 'camera' ? 1 : MAX_MEAT_PAGES - pages.length)
      if (picked === null) setError('Brak zgody na aparat. Włącz ją w ustawieniach telefonu.')
      else if (picked.length > 0) setMeatPages(storeId, (current) => [...current, ...picked])
    } catch {
      setError('Nie udało się przygotować zdjęcia.')
    } finally {
      setPreparing(false)
    }
  }

  const removePage = (photo: PickedImage) => {
    const index = pages.indexOf(photo)
    setMeatPages(storeId, (current) => current.filter((item) => item !== photo))
    showSnack('Zdjęcie usunięte', {
      action: {
        label: 'Przywróć',
        run: () => setMeatPages(storeId, (current) => [...current.slice(0, index), photo, ...current.slice(index)]),
      },
    })
  }

  const send = (documents: PickedImage[][]) => {
    uploadMeatScans(queryClient, storeId, documents)
    setMeatPages(storeId, () => [])
    void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => undefined)
  }

  if (pages.length === 0) {
    return (
      <Card>
        <Text style={[styles.title, { color: t.text }]}>Nowy dokument WZ</Text>
        <Muted style={styles.hint}>
          Zrób zdjęcie całego dokumentu. Gdy ma kilka stron, dodasz kolejne zdjęcia przed odczytem. AI odczyta w tle
          dostawcę, numer, datę i ceny netto za kg.
        </Muted>
        <View style={styles.buttons}>
          <Button title="Zrób zdjęcie WZ" loading={preparing} onPress={() => void add('camera')} />
          <Button
            title="Wybierz z galerii"
            variant="secondary"
            disabled={preparing}
            onPress={() => void add('library')}
          />
          <Button title="Wpisz ręcznie" variant="ghost" onPress={() => router.push('/meat/document')} />
        </View>
        {error ? <ErrorText>{error}</ErrorText> : null}
      </Card>
    )
  }
  return (
    <Card>
      <Text style={[styles.title, { color: t.text }]}>Nowy dokument WZ · {photoCount(pages.length)}</Text>
      <Muted style={styles.hint}>
        {full
          ? `To już ${MAX_MEAT_PAGES} zdjęć, więcej nie zmieści się w jednym dokumencie.`
          : 'Dokument ma więcej stron? Dodaj je teraz, zostaną odczytane razem.'}
      </Muted>
      <View style={styles.pages}>
        {pages.map((photo, index) => (
          <PageTile key={photo.uri} photo={photo} number={index + 1} onRemove={removePage} />
        ))}
      </View>
      <View style={styles.buttons}>
        {full ? null : (
          <View style={styles.addRow}>
            <View style={{ flex: 1 }}>
              <Button
                title="Kolejna strona"
                variant="secondary"
                loading={preparing}
                icon={<CameraIcon color={t.text} size={20} />}
                onPress={() => void add('camera')}
              />
            </View>
            <Pressable
              onPress={() => void add('library')}
              disabled={preparing}
              accessibilityRole="button"
              accessibilityLabel="Dodaj strony z galerii"
              style={({ pressed }) => [styles.gallery, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
            >
              <ImageIcon color={t.text} size={22} />
            </Pressable>
          </View>
        )}
        <Button title="Odczytaj dokument" disabled={preparing} onPress={() => send([pages])} />
        {pages.length > 1 ? (
          <Button
            title="Każde zdjęcie to osobny WZ"
            variant="ghost"
            disabled={preparing}
            onPress={() => send(pages.map((photo) => [photo]))}
          />
        ) : null}
      </View>
      {error ? <ErrorText>{error}</ErrorText> : null}
    </Card>
  )
}

const PageTile = memo(function PageTile({
  photo,
  number,
  onRemove,
}: {
  photo: PickedImage
  number: number
  onRemove: (photo: PickedImage) => void
}) {
  const t = useTheme()
  return (
    <View style={styles.tile}>
      <Image
        source={{ uri: photo.uri }}
        accessibilityLabel={`Strona ${number}`}
        style={[styles.tileImage, { backgroundColor: t.muted, borderColor: t.border }]}
        contentFit="cover"
      />
      <Pressable
        onPress={() => onRemove(photo)}
        accessibilityRole="button"
        accessibilityLabel={`Usuń stronę ${number}`}
        style={({ pressed }) => [styles.tileButton, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
      >
        <TrashIcon color={t.danger} size={18} />
        <Text style={{ color: t.danger, fontSize: 14, fontWeight: '600' }}>Usuń</Text>
      </Pressable>
    </View>
  )
})

/** Wysłane dokumenty: w drodze, czytane, gotowe do sprawdzenia i nieudane. */
export function MeatScanQueue({ storeId }: { storeId: string }) {
  const t = useTheme()
  const queue = useMeatScanQueue(storeId, true)
  const uploads = useMeatUploads(storeId)
  const jobs = queue.data ?? []
  const waiting = uploads.length + jobs.length
  if (waiting === 0 && !queue.isError) return null
  return (
    <View style={{ gap: 10 }}>
      <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '600', paddingHorizontal: 4 }}>
        Wysłane WZ{waiting > 0 ? ` · ${waiting}` : ''}
      </Text>
      {uploads.map((upload) => (
        <UploadRow key={upload.key} upload={upload} />
      ))}
      {jobs.map((job) => (
        <JobRow key={job.scanId} storeId={storeId} job={job} />
      ))}
      {queue.isError ? <ErrorText>Nie udało się wczytać zdjęć w odczycie.</ErrorText> : null}
    </View>
  )
}

/** Usunięcie odczytu, z którego nie powstał jeszcze dokument; „Przywróć” w pasku na dole. */
export function useRemoveMeatScan(storeId: string) {
  const { dismiss, restore } = useMeatScanActions(storeId)
  return {
    pending: dismiss.isPending,
    remove: (scanId: string, onRemoved?: () => void) =>
      dismiss.mutate(scanId, {
        onSuccess: () => {
          showSnack('Usunięto odczyt WZ', {
            action: {
              label: 'Przywróć',
              run: () => void restore.mutateAsync(scanId).catch(showError('Nie udało się przywrócić')),
            },
          })
          onRemoved?.()
        },
        onError: showError('Nie udało się usunąć'),
      }),
  }
}

/** Dokument jeszcze w drodze na serwer albo niewysłany (wtedy z „Ponów”). */
const UploadRow = memo(function UploadRow({ upload }: { upload: MeatUpload }) {
  const t = useTheme()
  const queryClient = useQueryClient()
  const remove = () => {
    dropMeatUpload(upload.key)
    showSnack('Usunięto zdjęcia WZ', { action: { label: 'Przywróć', run: () => restoreMeatUpload(upload) } })
  }
  return (
    <View style={[styles.row, { backgroundColor: t.card, borderColor: t.border }]}>
      <Image source={{ uri: upload.photos[0].uri }} style={[styles.thumb, { backgroundColor: t.muted }]} />
      <View style={{ flex: 1, gap: 6 }}>
        {upload.error ? (
          <>
            <Text style={{ color: t.danger, fontSize: 14, fontWeight: '600' }}>{upload.error}</Text>
            <View style={styles.actions}>
              <Button title="Ponów" variant="secondary" onPress={() => retryMeatUpload(queryClient, upload.key)} />
              <Button title="Usuń" variant="ghost" onPress={remove} />
            </View>
          </>
        ) : (
          <View style={styles.reading} accessibilityLiveRegion="polite">
            <ActivityIndicator color={t.text} />
            <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
              Wysyłam {photoCount(upload.photos.length)}…
            </Text>
          </View>
        )}
      </View>
    </View>
  )
})

/** Dokument na serwerze: czytany, gotowy do sprawdzenia (dotknięcie otwiera) albo nieudany. */
const JobRow = memo(function JobRow({ storeId, job }: { storeId: string; job: MeatScanJob }) {
  const t = useTheme()
  const { retry } = useMeatScanActions(storeId)
  const { remove, pending } = useRemoveMeatScan(storeId)
  const sent = `wysłane o ${timeOf(job.createdAt)}${job.pageCount > 1 ? ` · ${photoCount(job.pageCount)}` : ''}`
  if (job.status === 'READING') {
    return (
      <View style={[styles.row, { backgroundColor: t.card, borderColor: t.border }]}>
        <View style={styles.reading} accessibilityLiveRegion="polite">
          <ActivityIndicator color={t.text} />
          <View style={{ gap: 1 }}>
            <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Odczytuję dokument…</Text>
            <Muted>{sent}</Muted>
          </View>
        </View>
      </View>
    )
  }
  if (job.status === 'FAILED') {
    return (
      <View style={[styles.row, { backgroundColor: t.card, borderColor: t.border }]}>
        <View style={{ flex: 1, gap: 6 }}>
          <Text style={{ color: t.danger, fontSize: 14, fontWeight: '600' }}>
            {job.error ?? 'Nie udało się odczytać dokumentu.'}
          </Text>
          <Muted>{sent}</Muted>
          <View style={styles.actions}>
            <Button
              title="Odczytaj ponownie"
              variant="secondary"
              loading={retry.isPending}
              onPress={() => retry.mutate(job.scanId, { onError: showError('Nie udało się') })}
            />
            <Button title="Usuń" variant="ghost" loading={pending} onPress={() => remove(job.scanId)} />
          </View>
        </View>
      </View>
    )
  }
  const name = job.supplierName ?? 'Dostawca nierozpoznany'
  const details = [
    job.deliveryDate && date(job.deliveryDate),
    job.documentNumber,
    `pozycji: ${job.lineCount}`,
    job.pageCount > 1 && photoCount(job.pageCount),
  ]
  return (
    <View style={[styles.row, styles.ready, { backgroundColor: t.card, borderColor: t.border }]}>
      <Pressable
        onPress={() => router.push({ pathname: '/meat/document', params: { scan: job.scanId } })}
        accessibilityRole="button"
        accessibilityHint="Otwiera odczyt do sprawdzenia"
        style={({ pressed }) => [styles.open, { opacity: pressed ? 0.7 : 1 }]}
      >
        <View style={{ flex: 1, gap: 3 }}>
          <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
            {name}
          </Text>
          <Muted>{details.filter(Boolean).join(' · ')}</Muted>
          <View style={styles.badges}>
            {job.duplicateId ? <Badge tone="warn">już wprowadzony</Badge> : <Badge tone="info">do sprawdzenia</Badge>}
          </View>
        </View>
        <ChevronRightIcon color={t.mutedText} size={18} />
      </Pressable>
      <Pressable
        onPress={() => remove(job.scanId)}
        disabled={pending}
        accessibilityRole="button"
        accessibilityLabel={`Usuń odczyt: ${name}`}
        style={({ pressed }) => [styles.trash, { borderColor: t.border, opacity: pending || pressed ? 0.5 : 1 }]}
      >
        <TrashIcon color={t.danger} size={20} />
      </Pressable>
    </View>
  )
})

const styles = StyleSheet.create({
  title: { fontSize: 17, fontWeight: '700' },
  hint: { lineHeight: 19 },
  buttons: { gap: 10, marginTop: 4 },
  addRow: { flexDirection: 'row', gap: 10 },
  gallery: { width: 56, minHeight: 50, borderRadius: 12, alignItems: 'center', justifyContent: 'center' },
  pages: { flexDirection: 'row', flexWrap: 'wrap', gap: 10 },
  tile: { width: 92, gap: 6 },
  tileImage: { width: 92, height: 116, borderRadius: 10, borderWidth: 1 },
  tileButton: {
    height: 44,
    borderRadius: 10,
    flexDirection: 'row',
    gap: 6,
    alignItems: 'center',
    justifyContent: 'center',
  },
  reading: { flexDirection: 'row', alignItems: 'center', gap: 10, paddingVertical: 4 },
  thumb: { width: 44, height: 56, borderRadius: 8 },
  actions: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  badges: { flexDirection: 'row', flexWrap: 'wrap', gap: 6, marginTop: 2 },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 56,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 14,
    paddingVertical: 12,
  },
  ready: { paddingHorizontal: 0, paddingVertical: 0, gap: 0, alignItems: 'stretch' },
  open: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    paddingLeft: 14,
    paddingRight: 10,
    paddingVertical: 12,
  },
  trash: { width: 56, alignItems: 'center', justifyContent: 'center', borderLeftWidth: StyleSheet.hairlineWidth },
})
