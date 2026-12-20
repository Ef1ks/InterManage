import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Image } from 'expo-image'
import { useState } from 'react'
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native'

import { PhotoViewer } from '@/components/PhotoViewer'
import { ErrorText, Muted } from '@/components/ui'
import { api, filePart, imageSource } from '@/lib/api'
import { pickImages } from '@/lib/chat-images'
import { useTheme } from '@/lib/theme'

type Photo = {
  url: string | null
  thumbnailUrl: string | null
  ean: string | null
  /** Zdjęcie dodane przez nas; tylko takie da się usunąć. */
  ownId: string | null
  source: 'OPEN_FOOD_FACTS' | null
}
type PhotoChange = { id: string | null; previousId: string | null }
type Action = { kind: 'camera' | 'library' } | { kind: 'remove' | 'restore'; id: string }

/** Dłuższy bok zdjęcia produktu: wystarczy na karcie i w powiększeniu, a mało waży. */
const MAX_SIDE = 1024
const UPLOAD_TIMEOUT_MS = 60_000

/**
 * Zdjęcie produktu na karcie artykułu: własne, z katalogu Grupy Muszkieterów albo z Open Food Facts. Własne robi się
 * aparatem albo bierze z galerii; widzą je wszystkie sklepy, a zmianę i usunięcie da się cofnąć.
 */
export function ProductPhoto({ storeId, itm8, name }: { storeId: string; itm8: string; name: string }) {
  const t = useTheme()
  const queryClient = useQueryClient()
  const [open, setOpen] = useState(false)
  const [previousId, setPreviousId] = useState<string | null>(null)
  const path = `/stores/${storeId}/products`
  const queryKey = ['stores', storeId, 'product-photo', itm8]
  const { data: photo, isPending } = useQuery({
    queryKey,
    queryFn: () => api<Photo>(`${path}/photo?itm8=${itm8}`),
    staleTime: 60 * 60_000,
  })
  const {
    mutate: change,
    isPending: changing,
    error,
  } = useMutation({
    mutationFn: async (action: Action): Promise<PhotoChange | null> => {
      if (action.kind === 'remove') return api(`${path}/photo/${action.id}`, { method: 'DELETE' })
      if (action.kind === 'restore') return api(`${path}/photo/${action.id}/restore`, { method: 'POST' })
      if (action.kind !== 'camera' && action.kind !== 'library') return null
      const picked = await pickImages(action.kind, 1, MAX_SIDE)
      if (picked === null) {
        throw new Error(
          action.kind === 'camera'
            ? 'Zezwól aplikacji na aparat w ustawieniach telefonu.'
            : 'Zezwól aplikacji na zdjęcia w ustawieniach telefonu.',
        )
      }
      if (!picked.length) return null
      const form = new FormData()
      form.append('file', filePart(picked[0].uri, picked[0].name, picked[0].type))
      return api<PhotoChange>(`${path}/${itm8}/photo`, { method: 'PUT', form, timeoutMs: UPLOAD_TIMEOUT_MS })
    },
    onSuccess: async (result, action) => {
      if (!result) return
      setPreviousId(action.kind === 'restore' ? null : result.previousId)
      await queryClient.invalidateQueries({ queryKey })
    },
  })

  const ownId = photo?.ownId ?? null
  const thumbnail = photo?.thumbnailUrl ?? photo?.url ?? null

  return (
    <View style={{ gap: 8 }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 14 }}>
        <Pressable
          onPress={() => (thumbnail ? setOpen(true) : change({ kind: 'camera' }))}
          disabled={isPending || changing}
          accessibilityRole="button"
          accessibilityLabel={thumbnail ? 'Powiększ zdjęcie' : 'Zrób zdjęcie produktu'}
          style={({ pressed }) => [
            styles.frame,
            {
              backgroundColor: thumbnail ? '#fff' : t.muted,
              borderColor: t.border,
              opacity: pressed ? 0.8 : 1,
            },
          ]}
        >
          {isPending || changing ? (
            <ActivityIndicator color={thumbnail ? '#444' : t.text} />
          ) : thumbnail ? (
            <Image
              source={imageSource(thumbnail)}
              contentFit="contain"
              cachePolicy="memory-disk"
              accessibilityLabel={name}
              style={styles.image}
            />
          ) : (
            <Muted>Brak zdjęcia</Muted>
          )}
        </Pressable>
        <View style={{ flex: 1, alignItems: 'flex-start', gap: 2 }}>
          <Link title="Zrób zdjęcie" disabled={changing} onPress={() => change({ kind: 'camera' })} />
          <Link title="Wybierz z galerii" disabled={changing} onPress={() => change({ kind: 'library' })} />
          {previousId ? (
            <Link
              title="Przywróć poprzednie"
              disabled={changing}
              onPress={() => change({ kind: 'restore', id: previousId })}
            />
          ) : ownId ? (
            <Link title="Usuń zdjęcie" disabled={changing} onPress={() => change({ kind: 'remove', id: ownId })} />
          ) : null}
        </View>
      </View>
      {photo?.source === 'OPEN_FOOD_FACTS' ? <Muted>Zdjęcie: Open Food Facts, CC BY-SA</Muted> : null}
      {error ? <ErrorText>{error.message}</ErrorText> : null}
      <PhotoViewer
        source={open && photo?.url ? imageSource(photo.url) : null}
        title={name}
        onClose={() => setOpen(false)}
      />
    </View>
  )
}

function Link({ title, disabled, onPress }: { title: string; disabled: boolean; onPress: () => void }) {
  const t = useTheme()
  return (
    <Pressable
      onPress={onPress}
      disabled={disabled}
      accessibilityRole="button"
      style={({ pressed }) => [styles.link, { opacity: disabled ? 0.5 : pressed ? 0.6 : 1 }]}
    >
      <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>{title}</Text>
    </Pressable>
  )
}

const styles = StyleSheet.create({
  frame: {
    width: 120,
    height: 120,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    overflow: 'hidden',
    alignItems: 'center',
    justifyContent: 'center',
  },
  image: { width: '100%', height: '100%' },
  link: { minHeight: 40, justifyContent: 'center' },
})
