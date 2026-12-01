import { router, Stack, useLocalSearchParams } from 'expo-router'
import { useState, type ReactNode } from 'react'
import {
  ActivityIndicator,
  Alert,
  Linking,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  useColorScheme,
  useWindowDimensions,
  View,
} from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { Image } from 'expo-image'

import { Avatar } from '@/components/Avatar'
import { ImageViewer } from '@/components/ChatImageViewer'
import { ConversationIcon } from '@/components/ConversationIcon'
import {
  CheckIcon,
  ChevronRightIcon,
  FileIcon,
  PencilIcon,
  PhoneIcon,
  SearchIcon,
  UserPlusIcon,
} from '@/components/icons'
import { ErrorText, Loading } from '@/components/ui'
import { ApiError, imageSource } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { chatImagePath, useChatActions, useChatInfo, useChatMedia, useChatSearch } from '@/lib/chat'
import { pickLogo } from '@/lib/chat-images'
import { CHAT_THEMES, chatThemeColors, requestJump } from '@/lib/chat-themes'
import { conversationTitle, dayLabel, fileSize, lastSeen, messageTime } from '@/lib/chat-format'
import { useTheme, type Theme } from '@/lib/theme'
import type { ChatAttachment, ChatInfo } from '@/lib/types'

type Mode = 'main' | 'media' | 'search' | 'theme'

/**
 * Informacje o rozmowie jak w WhatsAppie: duże logo albo zdjęcie, nazwa, „Zadzwoń” i „Szukaj”, opis grupy,
 * multimedia, powiadomienia i członkowie; przy rozmowie dwóch osób telefon, opis z profilu i wspólne grupy.
 * Zarządzający czatem zmienia tu logo (dotknięcie), nazwę (ołówek) i członków grupy („Dodaj”).
 */
export default function ChatInfoScreen() {
  const { id } = useLocalSearchParams<{ id: string }>()
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { store } = useAuth()
  const info = useChatInfo(id, store?.id)
  const [view, setView] = useState<Mode>('main')
  const [viewing, setViewing] = useState<ChatAttachment | null>(null)
  const direct = info.data?.conversation.kind === 'DIRECT'
  const title =
    view === 'media'
      ? 'Multimedia i dokumenty'
      : view === 'search'
        ? 'Szukaj wiadomości'
        : view === 'theme'
          ? 'Motyw czatu'
          : direct
            ? 'Informacje o kontakcie'
            : info.data?.conversation.kind === 'STORE'
              ? 'Informacje o czacie sklepu'
              : 'Informacje o grupie'

  return (
    <>
      <Stack.Screen options={{ title }} />
      {info.isPending ? (
        <Loading />
      ) : info.isError || !info.data ? (
        <View style={{ padding: 20 }}>
          <ErrorText>{info.error?.message ?? 'Nie udało się wczytać informacji.'}</ErrorText>
        </View>
      ) : view === 'media' ? (
        <MediaView conversationId={id} theme={t} bottom={insets.bottom} onOpen={setViewing} />
      ) : view === 'search' ? (
        <SearchView
          conversationId={id}
          theme={t}
          onPick={(messageId) => {
            requestJump(id, messageId)
            router.back()
          }}
        />
      ) : view === 'theme' ? (
        <ThemeView info={info.data} theme={t} />
      ) : (
        <MainView
          info={info.data}
          theme={t}
          bottom={insets.bottom}
          onMedia={() => setView('media')}
          onSearch={() => setView('search')}
          onTheme={() => setView('theme')}
          onOpenImage={setViewing}
        />
      )}
      {view !== 'main' ? <BackToMain theme={t} onPress={() => setView('main')} /> : null}
      <ImageViewer attachment={viewing} onClose={() => setViewing(null)} />
    </>
  )
}

/** Podwidok (multimedia, szukanie) wraca do informacji przyciskiem na dole, bo „Wstecz” zamyka cały ekran. */
function BackToMain({ theme: t, onPress }: { theme: Theme; onPress: () => void }) {
  const insets = useSafeAreaInsets()
  return (
    <View style={{ position: 'absolute', left: 0, right: 0, bottom: insets.bottom + 12, alignItems: 'center' }}>
      <Pressable
        onPress={onPress}
        accessibilityRole="button"
        style={({ pressed }) => [styles.backPill, { backgroundColor: t.primary, opacity: pressed ? 0.85 : 1 }]}
      >
        <Text style={{ color: t.primaryText, fontWeight: '600' }}>Wróć do informacji</Text>
      </Pressable>
    </View>
  )
}

function MainView({
  info,
  theme: t,
  bottom,
  onMedia,
  onSearch,
  onTheme,
  onOpenImage,
}: {
  info: ChatInfo
  theme: Theme
  bottom: number
  onMedia: () => void
  onSearch: () => void
  onTheme: () => void
  onOpenImage: (attachment: ChatAttachment) => void
}) {
  const conversation = info.conversation
  const title = conversationTitle(conversation)
  const peer = info.peer
  const phone = peer?.phone ?? null
  const { width } = useWindowDimensions()
  const thumb = (width - 40 - 3 * 6) / 4
  const { setLogo, removeLogo, restoreLogo } = useChatActions()
  const [picking, setPicking] = useState(false)
  const logoBusy = picking || setLogo.isPending || removeLogo.isPending

  const fail = (error: unknown) =>
    Alert.alert('Nie udało się zmienić logo', error instanceof ApiError ? error.message : undefined)

  // Po wymianie albo usunięciu: „Przywróć” oddaje poprzednie logo (nic nie znika bezpowrotnie).
  const offerRestore = (previousLogoId: string | null, done: string) => {
    if (!previousLogoId) return
    Alert.alert(done, undefined, [
      { text: 'OK', style: 'cancel' },
      {
        text: 'Przywróć',
        onPress: () =>
          restoreLogo.mutate({ conversationId: conversation.id, logoId: previousLogoId }, { onError: fail }),
      },
    ])
  }

  const upload = (source: 'library' | 'camera') => {
    setPicking(true)
    pickLogo(source)
      .then((uri) => {
        if (uri === null) {
          Alert.alert('Brak zgody', 'Zezwól aplikacji na zdjęcia albo aparat w ustawieniach telefonu.')
          return
        }
        if (!uri) return
        setLogo.mutate(
          { conversationId: conversation.id, uri },
          { onSuccess: (change) => offerRestore(change.previousLogoId, 'Logo zmienione'), onError: fail },
        )
      })
      .catch(fail)
      .finally(() => setPicking(false))
  }

  const changeLogo = () =>
    Alert.alert('Logo', undefined, [
      { text: 'Z galerii', onPress: () => upload('library') },
      { text: 'Zrób zdjęcie', onPress: () => upload('camera') },
      ...(conversation.logoUrl
        ? [
            {
              text: 'Usuń logo',
              style: 'destructive' as const,
              onPress: () =>
                removeLogo.mutate(conversation.id, {
                  onSuccess: (change) => offerRestore(change.previousLogoId, 'Logo usunięte'),
                  onError: fail,
                }),
            },
          ]
        : []),
      { text: 'Anuluj', style: 'cancel' as const },
    ])

  return (
    <ScrollView style={{ backgroundColor: t.background }} contentContainerStyle={{ paddingBottom: bottom + 24 }}>
      <View style={styles.hero}>
        <Pressable
          disabled={!conversation.canEdit || logoBusy}
          onPress={changeLogo}
          accessibilityRole="button"
          accessibilityLabel={conversation.canEdit ? 'Zmień logo' : undefined}
          style={({ pressed }) => ({ opacity: pressed ? 0.8 : 1 })}
        >
          <ConversationIcon conversation={conversation} title={title} size={112} theme={t} />
          {logoBusy ? (
            <View style={[styles.logoBusy, { backgroundColor: 'rgba(0,0,0,0.35)' }]}>
              <ActivityIndicator color="#fff" />
            </View>
          ) : null}
        </Pressable>
        <Pressable
          disabled={!conversation.canEdit}
          onPress={() => router.push({ pathname: '/chat/group', params: { id: conversation.id } })}
          style={styles.nameRow}
        >
          <Text style={[styles.name, { color: t.text }]}>{phone ?? title}</Text>
          {conversation.canEdit ? <PencilIcon color={t.mutedText} size={18} /> : null}
        </Pressable>
        {peer ? (
          <>
            {phone ? <Text style={[styles.sub, { color: t.mutedText }]}>{title}</Text> : null}
            {peer.nickname ? <Text style={[styles.sub, { color: t.mutedText }]}>~{peer.nickname}</Text> : null}
            <Text style={[styles.small, { color: peer.online ? t.up : t.mutedText }]}>
              {[peer.rankName, peer.position].filter(Boolean).join(' · ')}
              {peer.rankName || peer.position ? ' · ' : ''}
              {peer.online ? 'online' : `ostatnio ${lastSeen(peer.lastSeenAt, false)}`}
            </Text>
          </>
        ) : (
          <Text style={[styles.sub, { color: t.mutedText }]}>
            {conversation.kind === 'STORE' ? 'Czat sklepu' : 'Grupa'} ·{' '}
            <Text style={{ color: t.up, fontWeight: '700' }}>{membersLabel(info.members.length)}</Text>
          </Text>
        )}
        <View style={styles.actions}>
          {phone ? (
            <RoundAction
              theme={t}
              label="Zadzwoń"
              onPress={() => void Linking.openURL(`tel:${phone.replace(/[^\d+]/g, '')}`)}
            >
              <PhoneIcon color={t.text} size={20} />
            </RoundAction>
          ) : null}
          {conversation.canManage ? (
            <RoundAction
              theme={t}
              label="Dodaj"
              onPress={() => router.push({ pathname: '/chat/group', params: { id: conversation.id } })}
            >
              <UserPlusIcon color={t.text} size={20} />
            </RoundAction>
          ) : null}
          <RoundAction theme={t} label="Szukaj" onPress={onSearch}>
            <SearchIcon color={t.text} size={20} />
          </RoundAction>
        </View>
      </View>

      {peer ? (
        peer.about ? (
          <Section theme={t}>
            <Text style={[styles.label, { color: t.mutedText }]}>Informacje</Text>
            <Text style={[styles.text, { color: t.text }]}>{peer.about}</Text>
          </Section>
        ) : null
      ) : (
        <Description info={info} theme={t} />
      )}

      <Section theme={t} flush>
        <Pressable
          onPress={onMedia}
          style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
        >
          <Text style={[styles.rowText, { color: t.text }]}>Multimedia i dokumenty</Text>
          <Text style={[styles.count, { color: t.mutedText }]}>{info.media.images + info.media.files}</Text>
          <ChevronRightIcon color={t.mutedText} size={18} />
        </Pressable>
        {info.media.recent.length > 0 ? (
          <View style={styles.thumbs}>
            {info.media.recent.slice(0, 4).map((item) => (
              <Pressable key={item.attachment.id} onPress={() => onOpenImage(item.attachment)}>
                <Image
                  source={imageSource(chatImagePath(item.attachment.id))}
                  contentFit="cover"
                  cachePolicy="memory-disk"
                  style={{ width: thumb, height: thumb, borderRadius: 10, backgroundColor: t.muted }}
                />
              </Pressable>
            ))}
          </View>
        ) : null}
      </Section>

      <MuteRow info={info} theme={t} />

      <Section theme={t} flush>
        <Pressable
          onPress={onTheme}
          style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
        >
          <View style={{ flex: 1 }}>
            <Text style={[styles.rowText, { color: t.text }]}>Motyw czatu</Text>
            <Text style={[styles.small, { color: t.mutedText }]}>
              {CHAT_THEMES.find((item) => item.key === info.theme)?.label ?? 'Domyślny'} · widzisz go tylko Ty
            </Text>
          </View>
          <ChevronRightIcon color={t.mutedText} size={18} />
        </Pressable>
      </Section>

      {!peer ? (
        <Section theme={t} flush>
          <Text style={[styles.label, { color: t.mutedText, paddingHorizontal: 20, paddingBottom: 4 }]}>
            {membersLabel(info.members.length)}
          </Text>
          {info.members.map((member) => (
            <View key={member.id} style={styles.person}>
              <View>
                <Avatar name={member.name} size={40} url={member.avatarUrl} />
                {member.online ? (
                  <View style={[styles.onlineDot, { borderColor: t.background, backgroundColor: t.up }]} />
                ) : null}
              </View>
              <View style={{ flex: 1, minWidth: 0 }}>
                <Text numberOfLines={1} style={[styles.personName, { color: t.text }]}>
                  {member.me ? 'Ty' : member.name}
                </Text>
                {member.rankName ? (
                  <Text numberOfLines={1} style={[styles.small, { color: t.mutedText }]}>
                    {member.rankName}
                  </Text>
                ) : null}
              </View>
            </View>
          ))}
        </Section>
      ) : info.commonGroups.length > 0 ? (
        <Section theme={t} flush>
          <Text style={[styles.label, { color: t.mutedText, paddingHorizontal: 20, paddingBottom: 4 }]}>
            {commonLabel(info.commonGroups.length)}
          </Text>
          {info.commonGroups.map((group) => {
            const name = conversationTitle(group.conversation)
            return (
              <Pressable
                key={group.conversation.id}
                onPress={() => router.replace(`/chat/${group.conversation.id}`)}
                style={({ pressed }) => [styles.person, pressed ? { backgroundColor: t.muted } : null]}
              >
                <ConversationIcon conversation={group.conversation} title={name} size={40} theme={t} />
                <View style={{ flex: 1, minWidth: 0 }}>
                  <Text numberOfLines={1} style={[styles.personName, { color: t.text }]}>
                    {name}
                  </Text>
                  <Text numberOfLines={1} style={[styles.small, { color: t.mutedText }]}>
                    {group.memberNames.join(', ')}
                  </Text>
                </View>
              </Pressable>
            )
          })}
        </Section>
      ) : null}
    </ScrollView>
  )
}

function RoundAction({
  theme: t,
  label,
  onPress,
  children,
}: {
  theme: Theme
  label: string
  onPress: () => void
  children: ReactNode
}) {
  return (
    <Pressable onPress={onPress} accessibilityRole="button" accessibilityLabel={label} style={styles.action}>
      {({ pressed }) => (
        <>
          <View style={[styles.actionCircle, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}>
            {children}
          </View>
          <Text style={[styles.small, { color: t.text }]}>{label}</Text>
        </>
      )}
    </Pressable>
  )
}

function Section({ theme: t, flush, children }: { theme: Theme; flush?: boolean; children: ReactNode }) {
  return (
    <View
      style={{
        borderTopWidth: StyleSheet.hairlineWidth,
        borderColor: t.border,
        paddingHorizontal: flush ? 0 : 20,
        paddingVertical: flush ? 8 : 14,
      }}
    >
      {children}
    </View>
  )
}

function Description({ info, theme: t }: { info: ChatInfo; theme: Theme }) {
  const { describe } = useChatActions()
  const [draft, setDraft] = useState<string | null>(null)
  const canEdit = info.conversation.canEdit
  if (!info.description && !canEdit) return null

  if (draft !== null) {
    return (
      <Section theme={t}>
        <TextInput
          autoFocus
          value={draft}
          onChangeText={setDraft}
          maxLength={500}
          multiline
          placeholder="Opis grupy"
          placeholderTextColor={t.mutedText}
          style={[styles.input, { color: t.text, backgroundColor: t.card, borderColor: t.border }]}
        />
        <View style={{ flexDirection: 'row', justifyContent: 'flex-end', gap: 16, marginTop: 10 }}>
          <Pressable onPress={() => setDraft(null)} hitSlop={8}>
            <Text style={{ color: t.mutedText, fontWeight: '600' }}>Anuluj</Text>
          </Pressable>
          <Pressable
            hitSlop={8}
            disabled={describe.isPending}
            onPress={() =>
              describe.mutate(
                { conversationId: info.conversation.id, description: draft },
                {
                  onSuccess: () => setDraft(null),
                  onError: (error) =>
                    Alert.alert('Nie udało się zapisać opisu', error instanceof ApiError ? error.message : undefined),
                },
              )
            }
          >
            {describe.isPending ? (
              <ActivityIndicator color={t.text} />
            ) : (
              <Text style={{ color: t.text, fontWeight: '700' }}>Zapisz</Text>
            )}
          </Pressable>
        </View>
      </Section>
    )
  }

  return (
    <Section theme={t}>
      <Pressable disabled={!canEdit} onPress={() => setDraft(info.description ?? '')}>
        {info.description ? (
          <Text style={[styles.text, { color: t.text }]}>{info.description}</Text>
        ) : (
          <Text style={[styles.text, { color: t.up, fontWeight: '600' }]}>Dodaj opis grupy</Text>
        )}
        {canEdit && info.description ? (
          <Text style={[styles.small, { color: t.mutedText, marginTop: 6 }]}>Dotknij, żeby zmienić</Text>
        ) : null}
      </Pressable>
    </Section>
  )
}

function MuteRow({ info, theme: t }: { info: ChatInfo; theme: Theme }) {
  const { muteUser, muteConversation } = useChatActions()
  const peerId = info.conversation.kind === 'DIRECT' ? info.conversation.peer?.id : undefined
  const pending = muteUser.isPending || muteConversation.isPending
  const toggle = () => {
    const next = !info.muted
    const onError = (error: Error) =>
      Alert.alert('Nie udało się zmienić wyciszenia', error instanceof ApiError ? error.message : undefined)
    if (peerId) muteUser.mutate({ userId: peerId, muted: next }, { onError })
    else muteConversation.mutate({ conversationId: info.conversation.id, muted: next }, { onError })
  }
  return (
    <Section theme={t} flush>
      <Pressable
        onPress={toggle}
        disabled={pending}
        accessibilityRole="switch"
        accessibilityState={{ checked: !info.muted }}
        style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
      >
        <View style={{ flex: 1 }}>
          <Text style={[styles.rowText, { color: t.text }]}>Powiadomienia</Text>
          <Text style={[styles.small, { color: t.mutedText }]}>
            {info.muted
              ? peerId
                ? 'Osoba wyciszona, oznaczenie dalej powiadamia'
                : 'Wyciszone, oznaczenie i odpowiedź dalej powiadamiają'
              : 'Włączone'}
          </Text>
        </View>
        {pending ? (
          <ActivityIndicator color={t.text} />
        ) : (
          <View style={[styles.switch, { backgroundColor: info.muted ? t.barMuted : t.up }]}>
            <View style={[styles.knob, { alignSelf: info.muted ? 'flex-start' : 'flex-end' }]} />
          </View>
        )}
      </Pressable>
    </Section>
  )
}

function MediaView({
  conversationId,
  theme: t,
  bottom,
  onOpen,
}: {
  conversationId: string
  theme: Theme
  bottom: number
  onOpen: (attachment: ChatAttachment) => void
}) {
  const media = useChatMedia(conversationId)
  const { width } = useWindowDimensions()
  const tile = (width - 32 - 2 * 6) / 3
  if (media.isPending) return <Loading />
  const images = (media.data ?? []).filter((item) => item.attachment.kind === 'IMAGE')
  const files = (media.data ?? []).filter((item) => item.attachment.kind !== 'IMAGE')
  return (
    <ScrollView contentContainerStyle={{ padding: 16, gap: 18, paddingBottom: bottom + 80 }}>
      {images.length === 0 && files.length === 0 ? (
        <Text style={{ color: t.mutedText }}>W tej rozmowie nie ma jeszcze zdjęć ani plików.</Text>
      ) : null}
      {images.length > 0 ? (
        <View style={{ gap: 8 }}>
          <Text style={[styles.label, { color: t.mutedText }]}>Zdjęcia · widoczne 7 dni od wysłania</Text>
          <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 6 }}>
            {images.map((item) => (
              <Pressable key={item.attachment.id} onPress={() => onOpen(item.attachment)}>
                <Image
                  source={imageSource(chatImagePath(item.attachment.id))}
                  contentFit="cover"
                  cachePolicy="memory-disk"
                  style={{ width: tile, height: tile, borderRadius: 10, backgroundColor: t.muted }}
                />
              </Pressable>
            ))}
          </View>
        </View>
      ) : null}
      {files.length > 0 ? (
        <View style={{ gap: 4 }}>
          <Text style={[styles.label, { color: t.mutedText }]}>Dokumenty (pobierzesz w przeglądarce)</Text>
          {files.map((item) => (
            <View key={item.attachment.id} style={[styles.fileRow, { borderColor: t.border }]}>
              <FileIcon color={t.mutedText} size={18} />
              <View style={{ flex: 1, minWidth: 0 }}>
                <Text numberOfLines={1} style={{ color: t.text }}>
                  {item.attachment.fileName}
                </Text>
                <Text style={[styles.small, { color: t.mutedText }]}>
                  {fileSize(item.attachment.sizeBytes)} · {item.authorName ?? ''} · {dayLabel(item.createdAt)}
                </Text>
              </View>
            </View>
          ))}
        </View>
      ) : null}
    </ScrollView>
  )
}

function ThemeView({ info, theme: t }: { info: ChatInfo; theme: Theme }) {
  const { setTheme } = useChatActions()
  const dark = useColorScheme() === 'dark'
  const { width } = useWindowDimensions()
  const tile = (width - 32 - 2 * 12) / 3
  const current = setTheme.isPending ? setTheme.variables?.theme : info.theme
  return (
    <ScrollView contentContainerStyle={{ padding: 16, gap: 14, paddingBottom: 100 }}>
      <Text style={{ color: t.mutedText }}>Tło tej rozmowy, w telefonie i w przeglądarce. Widzisz je tylko Ty.</Text>
      <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 12 }}>
        {CHAT_THEMES.map((item) => {
          const colors = chatThemeColors(item.key, dark)
          const active = current === item.key
          return (
            <Pressable
              key={item.key}
              onPress={() =>
                setTheme.mutate(
                  { conversationId: info.conversation.id, theme: item.key },
                  {
                    onError: (error) =>
                      Alert.alert(
                        'Nie udało się zmienić motywu',
                        error instanceof ApiError ? error.message : undefined,
                      ),
                  },
                )
              }
              accessibilityRole="radio"
              accessibilityState={{ checked: active }}
              accessibilityLabel={item.label}
              style={{ width: tile, alignItems: 'center', gap: 6 }}
            >
              <View
                style={[
                  styles.swatch,
                  {
                    width: tile,
                    height: tile * 1.3,
                    backgroundColor: colors?.background ?? t.background,
                    borderColor: active ? t.text : t.border,
                    borderWidth: active ? 2.5 : 1,
                  },
                ]}
              >
                <View style={[styles.swatchBubble, { backgroundColor: t.muted, alignSelf: 'flex-start' }]} />
                <View
                  style={[styles.swatchBubble, { backgroundColor: t.primary, alignSelf: 'flex-end', width: '45%' }]}
                />
                {active ? <CheckIcon color={t.text} size={18} strokeWidth={3} /> : null}
              </View>
              <Text style={[styles.small, { color: t.text }]}>{item.label}</Text>
            </Pressable>
          )
        })}
      </View>
    </ScrollView>
  )
}

function SearchView({
  conversationId,
  theme: t,
  onPick,
}: {
  conversationId: string
  theme: Theme
  onPick: (messageId: string) => void
}) {
  const [query, setQuery] = useState('')
  const search = useChatSearch(conversationId, query)
  const enough = query.trim().length >= 2
  return (
    <ScrollView
      keyboardShouldPersistTaps="handled"
      contentContainerStyle={{ padding: 16, gap: 10, paddingBottom: 100 }}
    >
      <TextInput
        autoFocus
        value={query}
        onChangeText={setQuery}
        placeholder="Szukaj w tej rozmowie"
        placeholderTextColor={t.mutedText}
        returnKeyType="search"
        style={[styles.input, { minHeight: 44, color: t.text, backgroundColor: t.card, borderColor: t.border }]}
      />
      {!enough ? (
        <Text style={{ color: t.mutedText }}>Wpisz co najmniej 2 znaki.</Text>
      ) : search.isPending ? (
        <ActivityIndicator color={t.text} />
      ) : (search.data ?? []).length === 0 ? (
        <Text style={{ color: t.mutedText }}>Nic nie znaleziono.</Text>
      ) : (
        (search.data ?? []).map((hit) => (
          <Pressable
            key={hit.messageId}
            onPress={() => onPick(hit.messageId)}
            style={({ pressed }) => [
              styles.hit,
              { borderColor: t.border },
              pressed ? { backgroundColor: t.muted } : null,
            ]}
          >
            <View style={{ flexDirection: 'row', justifyContent: 'space-between', gap: 8 }}>
              <Text numberOfLines={1} style={[styles.small, { color: t.mutedText, fontWeight: '600', flex: 1 }]}>
                {hit.authorName ?? 'Ktoś'}
              </Text>
              <Text style={[styles.small, { color: t.mutedText }]}>
                {dayLabel(hit.createdAt)} {messageTime(hit.createdAt)}
              </Text>
            </View>
            <Text style={{ color: t.text, marginTop: 2 }}>{hit.preview}</Text>
          </Pressable>
        ))
      )}
    </ScrollView>
  )
}

function membersLabel(count: number) {
  return count === 1 ? '1 członek' : `${count} członków`
}

function commonLabel(count: number) {
  if (count === 1) return '1 wspólna grupa'
  const last = count % 10
  const lastTwo = count % 100
  return last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? `${count} wspólne grupy` : `${count} wspólnych grup`
}

const styles = StyleSheet.create({
  hero: { alignItems: 'center', paddingHorizontal: 20, paddingTop: 24, paddingBottom: 20, gap: 4 },
  nameRow: { flexDirection: 'row', alignItems: 'center', gap: 6, marginTop: 12 },
  name: { fontSize: 22, fontWeight: '700', textAlign: 'center', flexShrink: 1 },
  logoBusy: {
    position: 'absolute',
    inset: 0,
    borderRadius: 56,
    alignItems: 'center',
    justifyContent: 'center',
  },
  sub: { fontSize: 15, textAlign: 'center' },
  small: { fontSize: 12 },
  actions: { flexDirection: 'row', gap: 16, marginTop: 16 },
  action: { alignItems: 'center', gap: 6, width: 72 },
  actionCircle: { width: 52, height: 52, borderRadius: 26, alignItems: 'center', justifyContent: 'center' },
  label: { fontSize: 13, fontWeight: '600' },
  text: { fontSize: 15, lineHeight: 21 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 20, paddingVertical: 12 },
  rowText: { flex: 1, fontSize: 15 },
  count: { fontSize: 15, fontVariant: ['tabular-nums'] },
  thumbs: { flexDirection: 'row', gap: 6, paddingHorizontal: 20, paddingBottom: 8 },
  person: { flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 20, paddingVertical: 8 },
  personName: { fontSize: 15, fontWeight: '500' },
  onlineDot: { position: 'absolute', right: 0, bottom: 0, width: 12, height: 12, borderRadius: 6, borderWidth: 2 },
  input: { borderWidth: 1, borderRadius: 12, paddingHorizontal: 12, paddingVertical: 10, fontSize: 15, minHeight: 90 },
  switch: { width: 44, height: 26, borderRadius: 13, padding: 3, justifyContent: 'center' },
  knob: { width: 20, height: 20, borderRadius: 10, backgroundColor: '#fff' },
  fileRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    paddingVertical: 10,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  swatch: { borderRadius: 14, padding: 8, gap: 6, justifyContent: 'center', alignItems: 'center', overflow: 'hidden' },
  swatchBubble: { height: 10, width: '55%', borderRadius: 5 },
  hit: {
    paddingVertical: 10,
    paddingHorizontal: 4,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  backPill: { paddingHorizontal: 18, paddingVertical: 10, borderRadius: 999 },
})
