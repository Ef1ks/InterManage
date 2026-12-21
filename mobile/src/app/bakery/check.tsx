import { useQueryClient } from '@tanstack/react-query'
import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { router, Stack, useLocalSearchParams } from 'expo-router'
import { memo, useCallback, useState } from 'react'
import { ActivityIndicator, FlatList, Pressable, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ChevronRightIcon } from '@/components/icons'
import { Badge, Button, Card, ErrorText, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import {
  dropWzPhoto,
  retryWzPhoto,
  sendWzPhoto,
  useBakeryActions,
  useBakeryCheck,
  useWzPhotos,
  type BakeryWz,
  type WzPhoto,
} from '@/lib/bakery'
import { MAX_IMAGES, pickImages, type PickedImage } from '@/lib/chat-images'
import { date, quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'

/**
 * Weryfikacja: kafelek na każdą WZ. Zdjęcie WZ wysyła się i czyta w tle, a ilości trafiają od razu do WZ, więc można
 * od razu fotografować następną. Dotknięcie kafelka otwiera pozycje ze skanu do sprawdzenia i przypisania.
 */
export default function BakeryCheckScreen() {
  const t = useTheme()
  const { store } = useAuth()
  const dockInset = useDockInset()
  const { id } = useLocalSearchParams<{ id: string }>()
  const storeId = store?.id ?? ''
  const check = useBakeryCheck(storeId, id)
  const actions = useBakeryActions(storeId, id)
  const queryClient = useQueryClient()
  const jobs = useWzPhotos(id)
  const [error, setError] = useState<string | null>(null)

  const pick = async (source: 'camera' | 'library', max: number): Promise<PickedImage[]> => {
    setError(null)
    try {
      const picked = await pickImages(source, max)
      if (picked === null) {
        setError(source === 'camera' ? 'Brak zgody na aparat.' : 'Brak zgody na zdjęcia.')
        return []
      }
      return picked
    } catch {
      setError('Nie udało się przygotować zdjęcia.')
      return []
    }
  }

  const photograph = async (wzId: string, source: 'camera' | 'library') => {
    const [photo] = await pick(source, 1)
    if (!photo) return
    sendWzPhoto(queryClient, storeId, id, wzId, photo)
    void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => undefined)
  }

  /** Każde zdjęcie = nowa WZ (numer i datę odczyta AI). */
  const photographNew = async (source: 'camera' | 'library') => {
    const picked = await pick(source, source === 'camera' ? 1 : MAX_IMAGES)
    for (const photo of picked) {
      try {
        const wz = await actions.addWz.mutateAsync()
        sendWzPhoto(queryClient, storeId, id, wz.id, photo)
      } catch (e) {
        setError(e instanceof ApiError ? e.message : 'Nie udało się dodać WZ.')
        return
      }
    }
    if (picked.length > 0) void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => undefined)
  }

  const openWz = useCallback(
    (wzId: string) => router.push({ pathname: '/bakery/wz', params: { check: id, wz: wzId } }),
    [id],
  )

  if (!store || check.isPending) return <Loading />
  if (check.isError) {
    return (
      <View style={{ padding: 20, gap: 12 }}>
        <ErrorText>Nie udało się wczytać weryfikacji.</ErrorText>
        <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void check.refetch()} />
      </View>
    )
  }
  const data = check.data
  // Najpierw WZ bez skanu: to je trzeba jeszcze sfotografować.
  const wz = [...data.wz].sort((a, b) => Number(a.scanId !== null) - Number(b.scanId !== null))

  return (
    <FlatList
      data={wz}
      keyExtractor={(item) => item.id}
      renderItem={({ item }) => (
        <WzRow
          wz={item}
          job={jobs.find((job) => job.wzId === item.id) ?? null}
          canRead={data.scanReading}
          onOpen={openWz}
          onPhoto={(wzId, source) => void photograph(wzId, source)}
        />
      )}
      ListHeaderComponent={
        <View style={{ gap: 14, paddingBottom: 14 }}>
          <Stack.Screen options={{ title: data.supplierName }} />
          {data.scanReading ? (
            <Card>
              <Text style={{ color: t.text, fontSize: 17, fontWeight: '700' }}>Zdjęcia WZ</Text>
              <Muted style={{ lineHeight: 19 }}>
                Zrób zdjęcie WZ przy jej kafelku albo dodaj nową WZ ze zdjęcia. AI wpisze ilości i zwroty w tle, a Ty w
                tym czasie robisz kolejne zdjęcia.
              </Muted>
              <View style={{ gap: 10, marginTop: 4 }}>
                <Button
                  title="Nowa WZ ze zdjęcia"
                  loading={actions.addWz.isPending}
                  onPress={() => void photographNew('camera')}
                />
                <Button title="Nowe WZ z galerii" variant="secondary" onPress={() => void photographNew('library')} />
              </View>
              {error ? <ErrorText>{error}</ErrorText> : null}
            </Card>
          ) : (
            <ErrorText>Odczyt zdjęć przez AI nie jest podłączony na serwerze.</ErrorText>
          )}
          {data.notices.map((notice) => (
            <Muted key={notice}>{notice}</Muted>
          ))}
        </View>
      }
      ListEmptyComponent={<Muted style={{ paddingHorizontal: 4 }}>W tej weryfikacji nie ma jeszcze WZ.</Muted>}
      contentContainerStyle={{ padding: 20, paddingBottom: dockInset }}
      onRefresh={() => void check.refetch()}
      refreshing={check.isRefetching}
    />
  )
}

const WzRow = memo(function WzRow({
  wz,
  job,
  canRead,
  onOpen,
  onPhoto,
}: {
  wz: BakeryWz
  job: WzPhoto | null
  canRead: boolean
  onOpen: (wzId: string) => void
  onPhoto: (wzId: string, source: 'camera' | 'library') => void
}) {
  const t = useTheme()
  const queryClient = useQueryClient()
  const filled = wz.lines.filter((line) => line.quantity)
  const total = filled.reduce((sum, line) => sum + (line.quantity ?? 0), 0)
  const returned = wz.lines.reduce((sum, line) => sum + (line.returnQuantity ?? 0), 0)
  const unmatched = wz.scanLines.filter((line) => line.article === null).length

  return (
    <View style={[styles.card, { backgroundColor: t.card, borderColor: t.border }]}>
      <Pressable
        onPress={() => onOpen(wz.id)}
        accessibilityRole="button"
        style={({ pressed }) => [styles.head, { opacity: pressed ? 0.7 : 1 }]}
      >
        <View style={{ flex: 1, gap: 3 }}>
          <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
            WZ {wz.number ?? 'bez numeru'}
          </Text>
          <Muted>
            {[
              wz.deliveryDate ? `${wz.dateEstimated ? 'ok. ' : ''}${date(wz.deliveryDate)}` : 'bez daty',
              filled.length > 0 ? `pozycji ${filled.length} · razem ${quantity(total)}` : 'bez ilości',
              returned > 0 && `zwrot ${quantity(returned)}`,
            ]
              .filter(Boolean)
              .join(' · ')}
          </Muted>
          <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 6, marginTop: 2 }}>
            {wz.scanId ? <Badge tone="ok">ze zdjęciem</Badge> : <Badge>bez zdjęcia</Badge>}
            {unmatched > 0 ? <Badge tone="warn">bez artykułu: {unmatched}</Badge> : null}
          </View>
        </View>
        <ChevronRightIcon color={t.mutedText} size={18} />
      </Pressable>

      {job ? (
        job.error ? (
          <View style={{ gap: 8 }}>
            <Text style={{ color: t.danger, fontSize: 14, fontWeight: '600' }}>{job.error}</Text>
            <View style={styles.actions}>
              <Button title="Ponów" variant="secondary" onPress={() => retryWzPhoto(queryClient, wz.id)} />
              <Button title="Pomiń" variant="ghost" onPress={() => dropWzPhoto(wz.id)} />
            </View>
          </View>
        ) : (
          <View style={styles.reading} accessibilityLiveRegion="polite">
            <Image source={{ uri: job.photo.uri }} style={[styles.thumb, { backgroundColor: t.muted }]} />
            <ActivityIndicator color={t.text} />
            <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
              {job.step === 'sending' ? 'Wysyłam zdjęcie…' : 'Odczytuję WZ…'}
            </Text>
          </View>
        )
      ) : canRead ? (
        <View style={styles.actions}>
          <Button
            title={wz.scanId ? 'Nowe zdjęcie' : 'Zrób zdjęcie'}
            variant={wz.scanId ? 'ghost' : 'secondary'}
            onPress={() => onPhoto(wz.id, 'camera')}
          />
          <Button title="Z galerii" variant="ghost" onPress={() => onPhoto(wz.id, 'library')} />
        </View>
      ) : null}
    </View>
  )
})

const styles = StyleSheet.create({
  card: {
    gap: 10,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 14,
    paddingVertical: 12,
    marginBottom: 10,
  },
  head: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  reading: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  thumb: { width: 36, height: 46, borderRadius: 6 },
  actions: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
})
