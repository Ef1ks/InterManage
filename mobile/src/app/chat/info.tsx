import { router, Stack, useLocalSearchParams } from 'expo-router'
import { useState, type ReactNode } from 'react'
import {
  ActivityIndicator,
  Alert,
  Linking,
  Pressable,
  ScrollView,
  StyleSheet,
  Switch,
  Text,
  TextInput,
  useColorScheme,
  useWindowDimensions,
  View,
} from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { Image } from 'expo-image'

import { Avatar } from '@/components/Avatar'
import { EmptyNote, Highlighted, messageText } from '@/components/chat-list'
import { MediaViewer, type GalleryItem } from '@/components/chat-media'
import { MuteSheet } from '@/components/chat-thread-parts'
import { ConversationIcon } from '@/components/ConversationIcon'
import {
  CameraIcon,
  CheckIcon,
  ChevronRightIcon,
  FileIcon,
  ImageIcon,
  LogOutIcon,
  PencilIcon,
  PhoneIcon,
  PlayIcon,
  SearchIcon,
  TrashIcon,
  UserPlusIcon,
} from '@/components/icons'
import { OptionSheet, type SheetOption } from '@/components/OptionSheet'
import { showError, showSnack, SnackHost } from '@/components/Snackbar'
import { ErrorText, Loading } from '@/components/ui'
import { ApiError, imageSource } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { chatImagePath, useChatActions, useChatInfo, useChatMedia, useChatSearch, useStarredMessages } from '@/lib/chat'
import { useLeaveGroup, useMuteChat } from '@/lib/chat-actions'
import { openAttachment } from '@/lib/chat-files'
import { conversationTitle, counted, dayLabel, fileSize, lastSeen, messageTime, untilLabel } from '@/lib/chat-format'
import { pickLogo } from '@/lib/chat-images'
import { plainText } from '@/lib/chat-markup'
import { CHAT_THEMES, chatThemeColors, requestJump, useChatColors } from '@/lib/chat-themes'
import { useTheme, type Theme } from '@/lib/theme'
import type { ChatConversation, ChatInfo, ChatMediaItem } from '@/lib/types'

type Mode = 'main' | 'media' | 'search' | 'theme' | 'starred'

/** Zdjęcie albo film otwarty na cały ekran razem z listą, po której się przesuwa. */
type Viewing = { items: GalleryItem[]; id: string }

/**
 * Informacje o rozmowie jak w WhatsAppie: duże logo albo zdjęcie, nazwa, „Zadzwoń” i „Szukaj”, opis grupy,
 * multimedia, powiadomienia i członkowie; przy rozmowie dwóch osób telefon, opis z profilu i wspólne grupy.
 * Zarządzający czatem zmienia tu logo (dotknięcie), nazwę (ołówek) i członków grupy („Dodaj”).
 */
export default function ChatInfoScreen() {
  // Multimedia, szukanie, motyw i gwiazdki to ten sam ekran z `view`, więc „Wstecz” wraca do informacji.
  const { id, view = 'main' } = useLocalSearchParams<{ id: string; view?: Mode }>()
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { store } = useAuth()
  const info = useChatInfo(id, store?.id)
  const setView = (next: Mode) => router.push({ pathname: '/chat/info', params: { id, view: next } })
  const [viewing, setViewing] = useState<Viewing | null>(null)
  const pick = (messageId: string) => {
    requestJump(id, messageId)
    router.dismissTo({ pathname: '/chat/[id]', params: { id } })
  }
  const direct = info.data?.conversation.kind === 'DIRECT'
  const title =
    view === 'media'
      ? 'Multimedia i dokumenty'
      : view === 'search'
        ? 'Szukaj wiadomości'
        : view === 'theme'
          ? 'Motyw czatu'
          : view === 'starred'
            ? 'Wiadomości z gwiazdką'
            : direct
              ? 'Informacje o kontakcie'
              : info.data?.conversation.kind === 'STORE'
                ? 'Informacje o czacie sklepu'
                : info.data?.conversation.kind === 'SYSTEM'
                  ? 'Informacje o rozmowie'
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
        <SearchView conversationId={id} theme={t} onPick={pick} />
      ) : view === 'starred' ? (
        <StarredView conversationId={id} theme={t} onPick={pick} />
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
          onStarred={() => setView('starred')}
          onOpenMedia={setViewing}
        />
      )}
      <SnackHost bottom={insets.bottom + 12} />
      <MediaViewer items={viewing?.items ?? []} openId={viewing?.id ?? null} onClose={() => setViewing(null)} />
    </>
  )
}

function MainView({
  info,
  theme: t,
  bottom,
  onMedia,
  onSearch,
  onTheme,
  onStarred,
  onOpenMedia,
}: {
  info: ChatInfo
  theme: Theme
  bottom: number
  onMedia: () => void
  onSearch: () => void
  onTheme: () => void
  onStarred: () => void
  onOpenMedia: (viewing: Viewing) => void
}) {
  const { store } = useAuth()
  const conversation = info.conversation
  const title = conversationTitle(conversation)
  const peer = info.peer
  const phone = peer?.phone ?? null
  const { width } = useWindowDimensions()
  const thumb = Math.floor((width - 40 - 3 * 6) / 4)
  const { setLogo, removeLogo, restoreLogo, direct } = useChatActions()
  const writeTo = (userId: string) =>
    direct.mutate(
      { userId, storeId: store?.id },
      {
        onSuccess: (opened) => router.push({ pathname: '/chat/[id]', params: { id: opened.id } }),
        onError: showError('Nie udało się otworzyć rozmowy'),
      },
    )
  const [picking, setPicking] = useState(false)
  const [logoOpen, setLogoOpen] = useState(false)
  const logoBusy = picking || setLogo.isPending || removeLogo.isPending

  const fail = (error: unknown) =>
    Alert.alert('Nie udało się zmienić logo', error instanceof ApiError ? error.message : undefined)

  // Po wymianie albo usunięciu: „Przywróć” oddaje poprzednie logo (nic nie znika bezpowrotnie).
  const offerRestore = (previousLogoId: string | null, done: string) => {
    if (!previousLogoId) return
    showSnack(done, {
      action: {
        label: 'Przywróć',
        run: () => restoreLogo.mutate({ conversationId: conversation.id, logoId: previousLogoId }, { onError: fail }),
      },
    })
  }

  const upload = (source: 'library' | 'camera') => {
    setPicking(true)
    pickLogo(source)
      .then((uri) => {
        if (uri === null) {
          Alert.alert('Brak zgody', 'Zezwól aplikacji na aparat w ustawieniach telefonu.')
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

  const logoOptions: SheetOption[] = [
    {
      label: 'Zrób zdjęcie',
      icon: (color) => <CameraIcon color={color} size={20} />,
      opens: true,
      onPress: () => upload('camera'),
    },
    {
      label: 'Zdjęcie z galerii',
      icon: (color) => <ImageIcon color={color} size={20} />,
      opens: true,
      onPress: () => upload('library'),
    },
    ...(conversation.logoUrl
      ? [
          {
            label: 'Usuń logo',
            icon: (color: string) => <TrashIcon color={color} size={20} />,
            danger: true,
            onPress: () =>
              removeLogo.mutate(conversation.id, {
                onSuccess: (change) => offerRestore(change.previousLogoId, 'Logo usunięte'),
                onError: fail,
              }),
          },
        ]
      : []),
  ]

  return (
    <ScrollView style={{ backgroundColor: t.background }} contentContainerStyle={{ paddingBottom: bottom + 24 }}>
      <OptionSheet visible={logoOpen} title="Logo grupy" options={logoOptions} onClose={() => setLogoOpen(false)} />
      <View style={styles.hero}>
        <Pressable
          disabled={!conversation.canEdit || logoBusy}
          onPress={() => setLogoOpen(true)}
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
        ) : conversation.kind === 'SYSTEM' ? (
          <Text style={[styles.sub, { color: t.mutedText, textAlign: 'center' }]}>
            Aplikacja pisze tu o sprawach, które ktoś w sklepie musi załatwić. Widzisz je tylko Ty.
          </Text>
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
      ) : conversation.kind === 'SYSTEM' ? null : (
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
              <MediaTile
                key={item.attachment.id}
                item={item}
                size={thumb}
                theme={t}
                onPress={() => onOpenMedia({ items: info.media.recent, id: item.attachment.id })}
              />
            ))}
          </View>
        ) : null}
      </Section>

      <Section theme={t} flush>
        <Pressable
          onPress={onStarred}
          style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
        >
          <Text style={[styles.rowText, { color: t.text }]}>Wiadomości z gwiazdką</Text>
          <ChevronRightIcon color={t.mutedText} size={18} />
        </Pressable>
      </Section>

      {conversation.self ? null : <MuteRow info={info} theme={t} />}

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

      {conversation.kind !== 'DIRECT' && conversation.canManage ? (
        <PostingRow conversation={conversation} theme={t} />
      ) : null}

      {conversation.kind === 'STORE' || conversation.kind === 'GROUP' ? (
        <Section theme={t} flush>
          <Text style={[styles.label, { color: t.mutedText, paddingHorizontal: 20, paddingBottom: 4 }]}>
            {membersLabel(info.members.length)}
          </Text>
          {info.members.map((member) => (
            <Pressable
              key={member.id}
              disabled={member.me || direct.isPending}
              onPress={() => writeTo(member.id)}
              accessibilityRole="button"
              accessibilityLabel={member.me ? 'Ty' : `Napisz do: ${member.name}`}
              style={({ pressed }) => [styles.person, pressed ? { backgroundColor: t.muted } : null]}
            >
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
              {direct.isPending && direct.variables.userId === member.id ? (
                <ActivityIndicator size="small" color={t.mutedText} />
              ) : null}
            </Pressable>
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

      {conversation.kind === 'GROUP' ? <LeaveRow conversation={conversation} theme={t} /> : null}
    </ScrollView>
  )
}

/** Miniatura zdjęcia albo filmu (film ma znaczek odtwarzania zamiast klatki, bo tę trzeba by najpierw pobrać). */
function MediaTile({
  item,
  size,
  theme: t,
  onPress,
}: {
  item: ChatMediaItem
  size: number
  theme: Theme
  onPress: () => void
}) {
  const video = item.attachment.kind === 'VIDEO'
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="imagebutton"
      accessibilityLabel={video ? 'Film, otwórz na cały ekran' : 'Zdjęcie, otwórz na cały ekran'}
      style={({ pressed }) => [
        styles.tile,
        { width: size, height: size, backgroundColor: video ? '#292524' : t.muted, opacity: pressed ? 0.8 : 1 },
      ]}
    >
      {video ? (
        <PlayIcon color="#fff" fill="#fff" size={22} />
      ) : (
        <Image
          source={imageSource(chatImagePath(item.attachment.id))}
          contentFit="cover"
          cachePolicy="memory-disk"
          style={{ width: size, height: size }}
        />
      )}
    </Pressable>
  )
}

/** Grupa informacyjna: piszą tylko osoby zarządzające czatem, reszta czyta i reaguje. */
function PostingRow({ conversation, theme: t }: { conversation: ChatConversation; theme: Theme }) {
  const c = useChatColors()
  const { setPosting } = useChatActions()
  const adminsOnly = setPosting.isPending ? setPosting.variables.adminsOnly : conversation.adminsOnly
  return (
    <Section theme={t} flush>
      <View style={styles.row}>
        <View style={{ flex: 1 }}>
          <Text style={{ fontSize: 15, color: t.text }}>Piszą tylko osoby zarządzające</Text>
          <Text style={[styles.small, { color: t.mutedText }]}>Pozostali czytają, reagują i głosują w ankietach.</Text>
        </View>
        <Switch
          value={adminsOnly}
          disabled={setPosting.isPending}
          onValueChange={(next) =>
            setPosting.mutate(
              { conversationId: conversation.id, adminsOnly: next },
              { onError: showError('Nie udało się zmienić ustawienia') },
            )
          }
          accessibilityLabel="Piszą tylko osoby zarządzające"
          trackColor={{ true: c.accent, false: t.barMuted }}
          thumbColor={adminsOnly ? c.accentText : '#ffffff'}
        />
      </View>
    </Section>
  )
}

/** Opuszczenie grupy: powrót na listę rozmów, a tam pasek z „Wróć do grupy”. */
function LeaveRow({ conversation, theme: t }: { conversation: ChatConversation; theme: Theme }) {
  const leave = useLeaveGroup()
  return (
    <Section theme={t} flush>
      <Pressable
        onPress={() => leave(conversation, () => router.dismissTo('/chat'))}
        accessibilityRole="button"
        style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
      >
        <LogOutIcon color={t.danger} size={20} />
        <Text style={[styles.rowText, { color: t.danger }]}>Opuść grupę</Text>
      </Pressable>
    </Section>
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
  const { unmute, pending } = useMuteChat()
  const [choosing, setChoosing] = useState(false)
  const person = info.conversation.kind === 'DIRECT'
  return (
    <Section theme={t} flush>
      <Pressable
        onPress={() => (info.muted ? unmute(info.conversation) : setChoosing(true))}
        disabled={pending}
        accessibilityRole="button"
        accessibilityHint={info.muted ? 'Włącza powiadomienia' : 'Wycisza na wybrany czas'}
        style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
      >
        <View style={{ flex: 1 }}>
          <Text style={{ fontSize: 15, color: t.text }}>Powiadomienia</Text>
          <Text style={[styles.small, { color: t.mutedText }]}>
            {info.muted
              ? `${person ? 'Osoba wyciszona' : 'Wyciszone'} ${info.mutedUntil ? untilLabel(info.mutedUntil) : 'na zawsze'}`
              : 'Włączone'}
          </Text>
        </View>
        {pending ? (
          <ActivityIndicator color={t.text} />
        ) : (
          <Text style={{ color: t.text, fontSize: 14.5, fontWeight: '600' }}>{info.muted ? 'Włącz' : 'Wycisz'}</Text>
        )}
      </Pressable>
      <MuteSheet conversation={choosing ? info.conversation : null} onClose={() => setChoosing(false)} />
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
  onOpen: (viewing: Viewing) => void
}) {
  const media = useChatMedia(conversationId)
  const { width } = useWindowDimensions()
  const tile = Math.floor((width - 32 - 2 * 6) / 3)
  if (media.isPending) return <Loading />
  const visual = (item: ChatMediaItem) => item.attachment.kind === 'IMAGE' || item.attachment.kind === 'VIDEO'
  const images = (media.data ?? []).filter(visual)
  const files = (media.data ?? []).filter((item) => item.attachment.kind === 'FILE')
  return (
    <ScrollView contentContainerStyle={{ padding: 16, gap: 18, paddingBottom: bottom + 80 }}>
      {images.length === 0 && files.length === 0 ? (
        <Text style={{ color: t.mutedText }}>W tej rozmowie nie ma jeszcze zdjęć ani plików.</Text>
      ) : null}
      {images.length > 0 ? (
        <View style={{ gap: 8 }}>
          <Text style={[styles.label, { color: t.mutedText }]}>Zdjęcia i filmy · widoczne 7 dni od wysłania</Text>
          <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 6 }}>
            {images.map((item) => (
              <MediaTile
                key={item.attachment.id}
                item={item}
                size={tile}
                theme={t}
                onPress={() => onOpen({ items: images, id: item.attachment.id })}
              />
            ))}
          </View>
        </View>
      ) : null}
      {files.length > 0 ? (
        <View style={{ gap: 4 }}>
          <Text style={[styles.label, { color: t.mutedText }]}>Dokumenty</Text>
          {files.map((item) => (
            <FileRow key={item.attachment.id} item={item} theme={t} />
          ))}
        </View>
      ) : null}
    </ScrollView>
  )
}

/** Dokument z rozmowy: dotknięcie pobiera go raz i otwiera w aplikacji telefonu. */
function FileRow({ item, theme: t }: { item: ChatMediaItem; theme: Theme }) {
  const [opening, setOpening] = useState(false)
  return (
    <Pressable
      disabled={opening}
      onPress={() => {
        setOpening(true)
        openAttachment(item.attachment)
          .catch(showError('Nie udało się otworzyć pliku'))
          .finally(() => setOpening(false))
      }}
      accessibilityRole="button"
      accessibilityLabel={`Otwórz dokument: ${item.attachment.fileName}`}
      style={({ pressed }) => [styles.fileRow, { borderColor: t.border, opacity: pressed ? 0.6 : 1 }]}
    >
      {opening ? <ActivityIndicator size="small" color={t.mutedText} /> : <FileIcon color={t.mutedText} size={20} />}
      <View style={{ flex: 1, minWidth: 0 }}>
        <Text numberOfLines={1} style={{ color: t.text }}>
          {item.attachment.fileName}
        </Text>
        <Text style={[styles.small, { color: t.mutedText }]}>
          {fileSize(item.attachment.sizeBytes)} · {item.authorName ?? ''} · {dayLabel(item.createdAt)}
        </Text>
      </View>
    </Pressable>
  )
}

function StarredView({
  conversationId,
  theme: t,
  onPick,
}: {
  conversationId: string
  theme: Theme
  onPick: (messageId: string) => void
}) {
  const { data, isPending, isError } = useStarredMessages()
  if (isPending) return <Loading />
  const here = (data ?? []).filter((item) => item.conversationId === conversationId)
  return (
    <ScrollView contentContainerStyle={{ padding: 16, paddingBottom: 32 }}>
      {here.length === 0 ? (
        <EmptyNote>
          {isError
            ? 'Nie udało się wczytać wiadomości z gwiazdką.'
            : 'Oznacz wiadomość gwiazdką w jej menu, a znajdziesz ją tutaj. Gwiazdki widzisz tylko Ty.'}
        </EmptyNote>
      ) : null}
      {here.map(({ message }) => (
        <MessageHit
          key={message.id}
          author={message.authorName}
          at={message.createdAt}
          theme={t}
          onPress={() => onPick(message.id)}
        >
          {messageText(message)}
        </MessageHit>
      ))}
    </ScrollView>
  )
}

/** Wiadomość na liście wyników i gwiazdek: dotknięcie przewija do niej w rozmowie. */
function MessageHit({
  author,
  at,
  theme: t,
  onPress,
  children,
}: {
  author: string | null
  at: string
  theme: Theme
  onPress: () => void
  children: ReactNode
}) {
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      style={({ pressed }) => [styles.hit, { borderColor: t.border }, pressed ? { backgroundColor: t.muted } : null]}
    >
      <View style={{ flexDirection: 'row', justifyContent: 'space-between', gap: 8 }}>
        <Text numberOfLines={1} style={[styles.small, { color: t.mutedText, fontWeight: '600', flex: 1 }]}>
          {author ?? 'Ktoś'}
        </Text>
        <Text style={[styles.small, { color: t.mutedText }]}>
          {dayLabel(at)} {messageTime(at)}
        </Text>
      </View>
      <Text numberOfLines={4} style={{ color: t.text, marginTop: 2, fontSize: 14.5, lineHeight: 20 }}>
        {children}
      </Text>
    </Pressable>
  )
}

function ThemeView({ info, theme: t }: { info: ChatInfo; theme: Theme }) {
  const { setTheme } = useChatActions()
  const c = useChatColors()
  const dark = useColorScheme() === 'dark'
  const { width } = useWindowDimensions()
  const tile = Math.floor((width - 32 - 2 * 12) / 3)
  const current = setTheme.isPending ? setTheme.variables?.theme : info.theme
  return (
    <ScrollView contentContainerStyle={{ padding: 16, gap: 14, paddingBottom: 32 }}>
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
                    backgroundColor: colors.background,
                    borderColor: active ? t.text : t.border,
                    borderWidth: active ? 2.5 : 1,
                  },
                ]}
              >
                <View style={[styles.swatchBubble, { backgroundColor: c.in, alignSelf: 'flex-start' }]} />
                <View style={[styles.swatchBubble, { backgroundColor: c.out, alignSelf: 'flex-end', width: '45%' }]} />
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
  const c = useChatColors()
  const [query, setQuery] = useState('')
  const search = useChatSearch(conversationId, query)
  const enough = query.trim().length >= 2
  return (
    <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={{ padding: 16, gap: 10, paddingBottom: 32 }}>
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
          <MessageHit
            key={hit.messageId}
            author={hit.authorName}
            at={hit.createdAt}
            theme={t}
            onPress={() => onPick(hit.messageId)}
          >
            <Highlighted text={plainText(hit.preview)} query={query} color={c.accent} />
          </MessageHit>
        ))
      )}
    </ScrollView>
  )
}

const membersLabel = (count: number) => counted(count, 'osoba', 'osoby', 'osób')

const commonLabel = (count: number) => counted(count, 'wspólna grupa', 'wspólne grupy', 'wspólnych grup')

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
  tile: { borderRadius: 10, overflow: 'hidden', alignItems: 'center', justifyContent: 'center' },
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
})
