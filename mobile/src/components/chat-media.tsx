import { Image, type ImageSource } from 'expo-image'
import { createVideoPlayer, useVideoPlayer, VideoView, type VideoThumbnail } from 'expo-video'
import { useCallback, useEffect, useState } from 'react'
import {
  ActivityIndicator,
  FlatList,
  Modal,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  useWindowDimensions,
  View,
  type StyleProp,
  type ViewStyle,
} from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { CloseIcon, PlayIcon, ShareIcon, VideoIcon } from '@/components/icons'
import { showError } from '@/components/Snackbar'
import { imageSource } from '@/lib/api'
import { chatImagePath } from '@/lib/chat'
import { downloadAttachment, localFileUri, sentFileUri, shareAttachment } from '@/lib/chat-files'
import { dayLabel, fileSize, messageTime } from '@/lib/chat-format'
import type { PickedFile } from '@/lib/chat-images'
import type { ChatAttachment } from '@/lib/types'

/*
 * Zdjęcia i filmy w czacie: miniatury w dymku (jedno w swoich proporcjach, cztery i więcej jako album 2 x 2) i oglądanie
 * na cały ekran z przesuwaniem między wszystkimi z rozmowy. Film pobiera się dopiero po dotknięciu, żeby nie zużywać
 * internetu w telefonie.
 */

export const isMedia = (type: string) => /^(image|video)\//.test(type)

/** Zdjęcie i film są dostępne 7 dni; potem zostaje sam napis. */
export function isExpired(attachment: ChatAttachment, now: number): boolean {
  return attachment.expiresAt != null && new Date(attachment.expiresAt).getTime() <= now
}

type Item = {
  key: string
  video: boolean
  width?: number | null
  height?: number | null
  sizeBytes?: number
  source: ImageSource | null
  /** Film w telefonie (mój, właśnie wysłany albo już pobrany): z niego jest miniatura. */
  localVideo: string | null
  attachment: ChatAttachment | null
  expired: boolean
}

function fromAttachment(attachment: ChatAttachment, now: number): Item {
  const video = attachment.kind === 'VIDEO'
  const sent = sentFileUri(attachment.id)
  const expired = isExpired(attachment, now)
  return {
    key: attachment.id,
    video,
    width: attachment.width,
    height: attachment.height,
    sizeBytes: attachment.sizeBytes,
    source: video || expired ? null : sent ? { uri: sent } : imageSource(chatImagePath(attachment.id)),
    localVideo: video && !expired ? localFileUri(attachment) : null,
    attachment,
    expired,
  }
}

function fromFile(file: PickedFile): Item {
  const video = file.type.startsWith('video/')
  return {
    key: file.uri,
    video,
    width: file.width,
    height: file.height,
    sizeBytes: file.sizeBytes,
    source: video ? null : { uri: file.uri },
    localVideo: video ? file.uri : null,
    attachment: null,
    expired: false,
  }
}

const GAP = 3
/** Od tylu zdjęć album: siatka 2 x 2, a na ostatnim „+ile jeszcze”. */
const ALBUM_FROM = 4

/** Zdjęcie w swoich proporcjach (bez przycinania), a większe od granic zmniejszone. Bez znanych wymiarów: 4:3. */
function sizeOf(item: Item, tile: number, single: boolean) {
  const maxHeight = single ? 340 : tile * 1.4
  if (item.expired) return { width: tile, height: single ? 96 : tile }
  if (!item.width || !item.height) return { width: tile, height: Math.round(tile * 0.75) }
  const scale = Math.min(single ? tile / item.width : 1, tile / item.width, maxHeight / item.height)
  // Bardzo wąskie zdjęcie dostaje najmniejszą szerokość: godzina na zdjęciu musi się zmieścić.
  return { width: Math.max(110, Math.round(item.width * scale)), height: Math.max(80, Math.round(item.height * scale)) }
}

/**
 * Miniatury w dymku. Wiadomość z kolejki pokazuje pliki z telefonu w tym samym układzie co po wysłaniu, żeby dymek nie
 * zmieniał wielkości i rozmowa nie skakała.
 */
export function MediaGrid({
  attachments,
  files,
  onOpen,
  onLongPress,
}: {
  attachments?: ChatAttachment[]
  files?: PickedFile[]
  onOpen?: (attachment: ChatAttachment) => void
  onLongPress?: () => void
}) {
  const { width: screen } = useWindowDimensions()
  // Chwila wyświetlenia dymka: zdjęcie, które wygaśnie w trakcie oglądania, pokaże się jak dotąd.
  const [now] = useState(() => Date.now())
  const items = attachments ? attachments.map((file) => fromAttachment(file, now)) : (files ?? []).map(fromFile)
  const full = Math.min(Math.round(screen * 0.7), 290)
  const single = items.length === 1
  const album = items.length >= ALBUM_FROM
  const tile = single ? full : (full - GAP) / 2
  return (
    <View style={[styles.grid, { maxWidth: full }]}>
      {(album ? items.slice(0, ALBUM_FROM) : items).map((item, index) => {
        const more = album && index === ALBUM_FROM - 1 ? items.length - ALBUM_FROM : 0
        const { attachment } = item
        return (
          <Pressable
            key={item.key}
            disabled={!attachment || item.expired || !onOpen}
            onPress={() => attachment && onOpen?.(attachment)}
            onLongPress={onLongPress}
            delayLongPress={350}
            accessibilityRole="imagebutton"
            accessibilityLabel={
              item.expired
                ? item.video
                  ? 'Film wygasł'
                  : 'Zdjęcie wygasło'
                : `${item.video ? 'Film' : 'Zdjęcie'}, otwórz na cały ekran`
            }
            style={({ pressed }) => [{ opacity: pressed ? 0.85 : 1 }]}
          >
            <Thumb item={item} style={album ? { width: tile, height: tile } : sizeOf(item, tile, single)} />
            {more > 0 ? (
              <View style={[StyleSheet.absoluteFill, styles.more]}>
                <Text style={styles.moreText}>+{more}</Text>
              </View>
            ) : null}
          </Pressable>
        )
      })}
    </View>
  )
}

function Thumb({ item, style }: { item: Item; style: StyleProp<ViewStyle> }) {
  const thumbnail = useVideoThumbnail(item.localVideo)
  if (item.expired) {
    return (
      <View style={[styles.tile, styles.expired, style]}>
        <Text style={styles.expiredText}>{item.video ? 'Film wygasł' : 'Zdjęcie wygasło'}</Text>
      </View>
    )
  }
  return (
    <View style={[styles.tile, style, item.video ? { backgroundColor: '#1f2428' } : null]}>
      {item.source || thumbnail ? (
        <Image
          source={item.source ?? thumbnail}
          contentFit="cover"
          cachePolicy="memory-disk"
          recyclingKey={item.key}
          transition={item.source && !item.source.headers ? 0 : 120}
          style={StyleSheet.absoluteFill}
        />
      ) : null}
      {item.video ? (
        <>
          <View style={styles.play}>
            <PlayIcon color="#fff" fill="#fff" size={22} />
          </View>
          <View style={styles.videoInfo}>
            <VideoIcon color="#fff" size={13} />
            {item.sizeBytes ? <Text style={styles.videoSize}>{fileSize(item.sizeBytes)}</Text> : null}
          </View>
        </>
      ) : null}
    </View>
  )
}

const thumbnails = new Map<string, Promise<VideoThumbnail | null>>()

function thumbnailOf(uri: string) {
  const known = thumbnails.get(uri)
  if (known) return known
  const player = createVideoPlayer(uri)
  const task = player
    .generateThumbnailsAsync(0.1, { maxWidth: 640, maxHeight: 640 })
    .then((list) => list[0] ?? null)
    .catch(() => null)
    .finally(() => player.release())
  thumbnails.set(uri, task)
  return task
}

/** Pierwsza klatka filmu z telefonu. */
export function useVideoThumbnail(uri: string | null) {
  const [found, setFound] = useState<{ uri: string; thumbnail: VideoThumbnail | null } | null>(null)
  useEffect(() => {
    if (!uri) return
    let alive = true
    void thumbnailOf(uri).then((thumbnail) => alive && setFound({ uri, thumbnail }))
    return () => {
      alive = false
    }
  }, [uri])
  return found && found.uri === uri ? found.thumbnail : null
}

// ---------------------------------------------------------------- cały ekran

export type GalleryItem = { attachment: ChatAttachment; authorName: string | null; createdAt: string }

/** Zdjęcia i filmy rozmowy na cały ekran; przesunięcie palcem przechodzi do następnego. */
export function MediaViewer({
  items,
  openId,
  onClose,
}: {
  items: GalleryItem[]
  openId: string | null
  onClose: () => void
}) {
  return (
    <Modal
      visible={openId !== null}
      animationType="fade"
      onRequestClose={onClose}
      statusBarTranslucent
      navigationBarTranslucent
      supportedOrientations={['portrait', 'landscape']}
    >
      {openId ? <Gallery items={items} openId={openId} onClose={onClose} /> : null}
    </Modal>
  )
}

function Gallery({ items, openId, onClose }: { items: GalleryItem[]; openId: string; onClose: () => void }) {
  const insets = useSafeAreaInsets()
  const { width, height } = useWindowDimensions()
  // Lista z chwili otwarcia: nowe zdjęcie w rozmowie nie przesuwa oglądanego.
  const [list] = useState(items)
  const [index, setIndex] = useState(() =>
    Math.max(
      0,
      items.findIndex((item) => item.attachment.id === openId),
    ),
  )
  const [sharing, setSharing] = useState(false)
  const item = list[index]
  const renderItem = useCallback(
    ({ item: page, index: at }: { item: GalleryItem; index: number }) => (
      <View style={{ width, height, justifyContent: 'center' }}>
        {page.attachment.kind === 'VIDEO' ? (
          at === index ? (
            <VideoPage attachment={page.attachment} />
          ) : null
        ) : (
          <ScrollView
            maximumZoomScale={4}
            minimumZoomScale={1}
            centerContent
            contentContainerStyle={{ flexGrow: 1, justifyContent: 'center' }}
          >
            <Image
              source={
                sentFileUri(page.attachment.id)
                  ? { uri: sentFileUri(page.attachment.id)! }
                  : imageSource(chatImagePath(page.attachment.id))
              }
              contentFit="contain"
              cachePolicy="memory-disk"
              accessibilityLabel="Zdjęcie"
              style={{ width, height }}
            />
          </ScrollView>
        )}
      </View>
    ),
    [width, height, index],
  )
  return (
    <View style={{ flex: 1, backgroundColor: '#000' }}>
      <FlatList
        data={list}
        horizontal
        pagingEnabled
        initialScrollIndex={index}
        getItemLayout={(_, at) => ({ length: width, offset: width * at, index: at })}
        keyExtractor={(entry) => entry.attachment.id}
        renderItem={renderItem}
        extraData={index}
        windowSize={3}
        showsHorizontalScrollIndicator={false}
        onMomentumScrollEnd={(event) => setIndex(Math.round(event.nativeEvent.contentOffset.x / width))}
      />
      <View style={[styles.bar, { paddingTop: insets.top + 6 }]}>
        <Pressable
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Zamknij"
          hitSlop={10}
          style={styles.barButton}
        >
          <CloseIcon color="#fff" size={24} />
        </Pressable>
        <View style={{ flex: 1 }}>
          <Text numberOfLines={1} style={styles.barTitle}>
            {item?.authorName ?? ''}
          </Text>
          <Text style={styles.barDetail}>
            {item ? `${dayLabel(item.createdAt)}, ${messageTime(item.createdAt)}` : ''}
            {list.length > 1 ? ` · ${index + 1} z ${list.length}` : ''}
          </Text>
        </View>
        <Pressable
          disabled={sharing || !item}
          onPress={() => {
            setSharing(true)
            shareAttachment(item.attachment)
              .catch(() => showError('Nie udało się pobrać pliku')(null))
              .finally(() => setSharing(false))
          }}
          accessibilityRole="button"
          accessibilityLabel="Zapisz albo udostępnij"
          hitSlop={10}
          style={styles.barButton}
        >
          {sharing ? <ActivityIndicator color="#fff" /> : <ShareIcon color="#fff" size={22} />}
        </Pressable>
      </View>
    </View>
  )
}

/** Film: najpierw pobranie (raz), potem odtwarzanie z telefonu ze sterowaniem systemu. */
function VideoPage({ attachment }: { attachment: ChatAttachment }) {
  const [uri, setUri] = useState(() => localFileUri(attachment))
  const [failed, setFailed] = useState(false)
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    if (uri) return
    let alive = true
    downloadAttachment(attachment)
      .then((local) => alive && setUri(local))
      .catch(() => alive && setFailed(true))
    return () => {
      alive = false
    }
  }, [attachment, uri, attempt])
  if (uri) return <LocalVideo uri={uri} />
  return (
    <View style={styles.loading}>
      {failed ? (
        <Pressable
          onPress={() => {
            setFailed(false)
            setAttempt((value) => value + 1)
          }}
          accessibilityRole="button"
          hitSlop={12}
        >
          <Text style={styles.loadingText}>Nie udało się pobrać filmu. Dotknij, żeby spróbować jeszcze raz.</Text>
        </Pressable>
      ) : (
        <>
          <ActivityIndicator color="#fff" size="large" />
          <Text style={styles.loadingText}>Pobieram film ({fileSize(attachment.sizeBytes)})…</Text>
        </>
      )}
    </View>
  )
}

function LocalVideo({ uri }: { uri: string }) {
  const player = useVideoPlayer(uri, (created) => created.play())
  return <VideoView player={player} nativeControls contentFit="contain" style={{ flex: 1 }} />
}

const styles = StyleSheet.create({
  grid: { flexDirection: 'row', flexWrap: 'wrap', gap: GAP },
  tile: {
    borderRadius: 8,
    overflow: 'hidden',
    backgroundColor: 'rgba(120,120,120,0.22)',
    alignItems: 'center',
    justifyContent: 'center',
  },
  expired: { padding: 8 },
  expiredText: { fontSize: 13, color: '#78716c', textAlign: 'center' },
  more: { backgroundColor: 'rgba(0,0,0,0.5)', borderRadius: 8, alignItems: 'center', justifyContent: 'center' },
  moreText: { color: '#fff', fontSize: 26, fontWeight: '600' },
  play: {
    width: 48,
    height: 48,
    borderRadius: 24,
    backgroundColor: 'rgba(0,0,0,0.55)',
    alignItems: 'center',
    justifyContent: 'center',
    paddingLeft: 3,
  },
  videoInfo: {
    position: 'absolute',
    left: 6,
    bottom: 6,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
    borderRadius: 999,
    backgroundColor: 'rgba(0,0,0,0.5)',
    paddingHorizontal: 7,
    paddingVertical: 3,
  },
  videoSize: { color: '#fff', fontSize: 11, fontVariant: ['tabular-nums'] },
  bar: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    paddingHorizontal: 14,
    paddingBottom: 10,
    backgroundColor: 'rgba(0,0,0,0.45)',
  },
  barButton: { width: 40, height: 40, alignItems: 'center', justifyContent: 'center' },
  barTitle: { color: '#fff', fontSize: 15, fontWeight: '600' },
  barDetail: { color: 'rgba(255,255,255,0.8)', fontSize: 12.5, fontVariant: ['tabular-nums'] },
  loading: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: 14, padding: 32 },
  loadingText: { color: '#fff', fontSize: 14, textAlign: 'center' },
})
