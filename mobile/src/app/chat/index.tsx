import { router, Stack } from 'expo-router'
import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  ActivityIndicator,
  FlatList,
  Pressable,
  RefreshControl,
  ScrollView,
  SectionList,
  StyleSheet,
  Text,
  View,
} from 'react-native'

import { Avatar } from '@/components/Avatar'
import { EmptyNote, Highlighted, SearchField, sortConversations, useConversationRows } from '@/components/chat-list'
import { useDockInset } from '@/components/FloatingDock'
import { ArchiveIcon, MessagePlusIcon, MoreVerticalIcon, StarIcon, UsersIcon, UsersRoundIcon } from '@/components/icons'
import { OptionSheet, type SheetOption } from '@/components/OptionSheet'
import { showError, SnackHost } from '@/components/Snackbar'
import { ErrorText, Loading } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { useChatActions, useChatSearchAll, useConversations, usePeople } from '@/lib/chat'
import { conversationTitle, lastSeen, listTime } from '@/lib/chat-format'
import { plainText } from '@/lib/chat-markup'
import { requestJump, useChatColors } from '@/lib/chat-themes'
import { useTheme, type Theme } from '@/lib/theme'
import type { ChatConversation, ChatPeople, ChatSearchHit } from '@/lib/types'

type Tab = 'chats' | 'people'
type Filter = 'all' | 'unread' | 'groups'

const FILTERS: { key: Filter; label: string; empty: string }[] = [
  { key: 'all', label: 'Wszystkie', empty: 'Nie masz jeszcze rozmów.' },
  { key: 'unread', label: 'Nieprzeczytane', empty: 'Wszystko przeczytane.' },
  { key: 'groups', label: 'Grupy', empty: 'Nie masz jeszcze grup.' },
]

/**
 * Czat w telefonie jak w WhatsAppie: rozmowy z szukaniem (także w treści wiadomości) i filtrami, archiwum i nowa
 * rozmowa. Druga zakładka to osoby sklepu (w pracy i pozostali); dotknięcie osoby otwiera rozmowę z nią.
 */
export default function ChatScreen() {
  const t = useTheme()
  const c = useChatColors()
  const dockInset = useDockInset()
  const { me, store } = useAuth()
  const [tab, setTab] = useState<Tab>('chats')
  const [filter, setFilter] = useState<Filter>('all')
  const [query, setQuery] = useState('')
  const [menu, setMenu] = useState(false)
  const conversations = useConversations(store?.id)
  const people = usePeople(tab === 'people' ? store?.id : undefined)
  const { direct } = useChatActions()
  const { renderRow, open, sheets } = useConversationRows()
  // Grupę zakłada zarządzający czatem (CHAT:EDIT) w którymkolwiek sklepie, jak w przeglądarce.
  const canCreateGroup =
    !!me && (me.owner || Object.values(me.storePermissions ?? {}).some((value) => value?.CHAT === 'EDIT'))

  const all = useMemo(() => sortConversations(conversations.data ?? []), [conversations.data])
  const archived = all.filter((conversation) => conversation.archived)
  const archivedUnread = archived.filter((item) => item.unread > 0 || item.markedUnread).length
  const shown = all.filter(
    (conversation) =>
      !conversation.archived &&
      (filter === 'all' ||
        (filter === 'unread'
          ? conversation.unread > 0 || conversation.markedUnread
          : conversation.kind === 'STORE' || conversation.kind === 'GROUP')),
  )
  const text = query.trim()

  const openPerson = (userId: string) =>
    direct.mutate(
      { userId, storeId: store?.id },
      {
        onSuccess: (conversation) => open(conversation),
        onError: showError('Nie udało się otworzyć rozmowy'),
      },
    )
  const renderItem = useCallback(({ item }: { item: ChatConversation }) => <>{renderRow(item)}</>, [renderRow])

  const options: SheetOption[] = [
    {
      label: 'Wiadomości z gwiazdką',
      icon: (color) => <StarIcon color={color} size={20} />,
      onPress: () => router.push('/chat/starred'),
    },
    {
      label: 'Zarchiwizowane',
      icon: (color) => <ArchiveIcon color={color} size={20} />,
      onPress: () => router.push('/chat/archived'),
    },
  ]
  if (canCreateGroup) {
    options.unshift({
      label: 'Nowa grupa',
      icon: (color) => <UsersRoundIcon color={color} size={20} />,
      onPress: () => router.push('/chat/group'),
    })
  }

  return (
    <View style={{ flex: 1 }}>
      <Stack.Screen
        options={{
          headerRight: () => (
            <View style={{ flexDirection: 'row' }}>
              <Pressable
                onPress={() => router.push('/chat/new')}
                accessibilityRole="button"
                accessibilityLabel="Nowa rozmowa"
                style={({ pressed }) => [styles.headerButton, { opacity: pressed ? 0.6 : 1 }]}
              >
                <MessagePlusIcon color={t.text} size={22} />
              </Pressable>
              <Pressable
                onPress={() => setMenu(true)}
                accessibilityRole="button"
                accessibilityLabel="Opcje czatu"
                style={({ pressed }) => [styles.headerButton, { opacity: pressed ? 0.6 : 1 }]}
              >
                <MoreVerticalIcon color={t.text} size={22} />
              </Pressable>
            </View>
          ),
        }}
      />
      <View style={styles.top}>
        <SearchField
          value={query}
          onChange={(value) => {
            setQuery(value)
            if (value) setTab('chats')
          }}
          placeholder="Szukaj rozmowy albo wiadomości"
        />
        {text ? null : (
          <ScrollView
            horizontal
            showsHorizontalScrollIndicator={false}
            style={{ flexGrow: 0, marginHorizontal: -16 }}
            contentContainerStyle={{ gap: 8, paddingHorizontal: 16 }}
          >
            {FILTERS.map((item) => (
              <Chip
                key={item.key}
                label={item.label}
                active={tab === 'chats' && filter === item.key}
                onPress={() => {
                  setTab('chats')
                  setFilter(item.key)
                }}
              />
            ))}
            <Chip label="Osoby w sklepie" active={tab === 'people'} onPress={() => setTab('people')} />
          </ScrollView>
        )}
      </View>
      {tab === 'people' ? (
        <PeopleList
          data={people.data}
          loading={people.isPending}
          meId={me?.id ?? ''}
          theme={t}
          onOpen={openPerson}
          opening={direct.isPending ? (direct.variables?.userId ?? null) : null}
          bottom={dockInset}
        />
      ) : conversations.isPending ? (
        <Loading />
      ) : !conversations.data ? (
        <View style={{ padding: 20 }}>
          <ErrorText>{conversations.error?.message}</ErrorText>
        </View>
      ) : text ? (
        <SearchResults query={text} conversations={all} renderRow={renderRow} open={open} bottom={dockInset} />
      ) : (
        <FlatList
          data={shown}
          keyExtractor={(item) => item.id}
          renderItem={renderItem}
          contentContainerStyle={{ paddingBottom: dockInset }}
          ListHeaderComponent={
            filter === 'all' && archived.length > 0 ? (
              <Pressable
                onPress={() => router.push('/chat/archived')}
                accessibilityRole="button"
                style={({ pressed }) => [styles.archive, pressed ? { backgroundColor: t.muted } : null]}
              >
                <View style={{ width: 50, alignItems: 'center' }}>
                  <ArchiveIcon color={c.accent} size={21} />
                </View>
                <Text style={{ flex: 1, color: t.text, fontSize: 16, fontWeight: '600' }}>Zarchiwizowane</Text>
                {archivedUnread > 0 ? (
                  <Text style={{ color: c.accent, fontSize: 13, fontWeight: '700' }}>{archivedUnread}</Text>
                ) : null}
              </Pressable>
            ) : undefined
          }
          ListEmptyComponent={<EmptyNote>{FILTERS.find((item) => item.key === filter)?.empty}</EmptyNote>}
          refreshControl={
            <RefreshControl
              refreshing={conversations.isRefetching}
              onRefresh={() => void conversations.refetch()}
              tintColor={t.mutedText}
            />
          }
        />
      )}
      <SnackHost bottom={dockInset} />
      <OptionSheet visible={menu} options={options} onClose={() => setMenu(false)} />
      {sheets}
    </View>
  )
}

function Chip({ label, active, onPress }: { label: string; active: boolean; onPress: () => void }) {
  const t = useTheme()
  const c = useChatColors()
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="tab"
      accessibilityState={{ selected: active }}
      hitSlop={{ top: 6, bottom: 6 }}
      style={({ pressed }) => [
        styles.chip,
        { backgroundColor: active ? c.accent : t.muted, opacity: pressed ? 0.7 : 1 },
      ]}
    >
      <Text style={{ color: active ? c.accentText : t.mutedText, fontSize: 14, fontWeight: '600' }}>{label}</Text>
    </Pressable>
  )
}

/** Wartość z opóźnieniem: szukanie w wiadomościach rusza dopiero po chwili od ostatniej litery. */
function useDebounced(value: string, delayMs: number) {
  const [debounced, setDebounced] = useState(value)
  useEffect(() => {
    const timer = setTimeout(() => setDebounced(value), delayMs)
    return () => clearTimeout(timer)
  }, [value, delayMs])
  return debounced
}

/** Szukanie: rozmowy po nazwie od razu, wiadomości ze wszystkich rozmów po chwili od wpisania. */
function SearchResults({
  query,
  conversations,
  renderRow,
  open,
  bottom,
}: {
  query: string
  conversations: ChatConversation[]
  renderRow: (conversation: ChatConversation) => React.ReactNode
  open: (conversation: Pick<ChatConversation, 'id' | 'markedUnread'>) => void
  bottom: number
}) {
  const t = useTheme()
  const c = useChatColors()
  const debounced = useDebounced(query, 300)
  const { data, isFetching, isError } = useChatSearchAll(debounced)
  const needle = query.toLowerCase()
  const chats = conversations.filter((item) => conversationTitle(item).toLowerCase().includes(needle))
  const enough = query.length >= 2
  const waiting = enough && !isError && (isFetching || debounced !== query) && !data?.length
  const titles = new Map(conversations.map((item) => [item.id, conversationTitle(item)]))
  const pick = (hit: ChatSearchHit) => {
    requestJump(hit.conversationId, hit.messageId)
    open(
      conversations.find((item) => item.id === hit.conversationId) ?? { id: hit.conversationId, markedUnread: false },
    )
  }
  const heading = (label: string) => (
    <Text accessibilityRole="header" style={[styles.heading, { color: c.accent }]}>
      {label}
    </Text>
  )
  return (
    <FlatList
      data={waiting ? [] : (data ?? [])}
      keyExtractor={(hit) => hit.messageId}
      keyboardShouldPersistTaps="handled"
      contentContainerStyle={{ paddingBottom: bottom }}
      ListHeaderComponent={
        <>
          {chats.length > 0 ? heading('Czaty') : null}
          {chats.map((conversation) => (
            <View key={conversation.id}>{renderRow(conversation)}</View>
          ))}
          {waiting ? <ActivityIndicator color={t.mutedText} style={{ margin: 24 }} /> : null}
          {!waiting && data?.length ? heading('Wiadomości') : null}
        </>
      }
      ListEmptyComponent={
        waiting || (chats.length > 0 && !isError) ? undefined : (
          <EmptyNote>
            {isError
              ? 'Nie udało się przeszukać wiadomości.'
              : enough
                ? 'Nic nie znaleziono.'
                : 'Wpisz co najmniej 2 znaki.'}
          </EmptyNote>
        )
      }
      renderItem={({ item: hit }) => (
        <Pressable
          onPress={() => pick(hit)}
          accessibilityRole="button"
          style={({ pressed }) => [styles.hit, pressed ? { backgroundColor: t.muted } : null]}
        >
          <View style={{ flexDirection: 'row', alignItems: 'baseline', gap: 8 }}>
            <Text numberOfLines={1} style={{ flex: 1, color: t.text, fontSize: 15.5, fontWeight: '600' }}>
              {titles.get(hit.conversationId) ?? 'Rozmowa'}
            </Text>
            <Text style={{ color: t.mutedText, fontSize: 12, fontVariant: ['tabular-nums'] }}>
              {listTime(hit.createdAt)}
            </Text>
          </View>
          <Text numberOfLines={2} style={{ color: t.mutedText, fontSize: 14, lineHeight: 19 }}>
            {hit.authorName ? `${hit.authorName.split(' ')[0]}: ` : ''}
            <Highlighted text={plainText(hit.preview)} query={query} color={c.accent} />
          </Text>
        </Pressable>
      )}
    />
  )
}

function PeopleList({
  data,
  loading,
  meId,
  theme: t,
  onOpen,
  opening,
  bottom,
}: {
  data: ChatPeople | undefined
  loading: boolean
  meId: string
  theme: Theme
  onOpen: (userId: string) => void
  /** Osoba, z którą rozmowa właśnie się otwiera: kółko przy niej, reszta zablokowana do końca. */
  opening: string | null
  bottom: number
}) {
  if (loading || !data) return <Loading />
  const short = (value: string | null) => (value ? value.slice(0, 5) : '')
  const sections = [
    {
      title: `W pracy (${data.working.filter((person) => person.punched).length} z ${data.working.length})`,
      data: data.working.map((person) => ({
        id: person.userId,
        name: person.name,
        avatarUrl: person.avatarUrl,
        active: person.punched,
        // Godziny zmian i odbić tylko z dostępem do Czasu pracy (`data.hours`).
        detail: data.hours
          ? `${person.start ? `${short(person.start)}–${short(person.end)}` : 'poza grafikiem'} · ${
              person.since ? `od ${person.since.slice(11, 16)}` : 'nie odbił(a) karty'
            }`
          : `${person.position ? `${person.position} · ` : ''}${person.punched ? 'w pracy' : 'nie odbił(a) karty'}`,
      })),
    },
    {
      title: 'Pozostali',
      data: data.others.map((person) => ({
        id: person.userId,
        name: person.name,
        avatarUrl: person.avatarUrl,
        active: person.online,
        detail: lastSeen(person.lastSeenAt, person.online),
      })),
    },
  ].filter((section) => section.data.length > 0)
  return (
    <SectionList
      sections={sections}
      keyExtractor={(item) => item.id}
      stickySectionHeadersEnabled={false}
      contentContainerStyle={{ paddingBottom: bottom }}
      ListEmptyComponent={
        <View style={{ alignItems: 'center', paddingTop: 40 }}>
          <UsersIcon color={t.mutedText} size={26} />
          <EmptyNote>Nikogo tu jeszcze nie ma.</EmptyNote>
        </View>
      }
      renderSectionHeader={({ section }) => (
        <Text accessibilityRole="header" style={[styles.section, { color: t.mutedText }]}>
          {section.title}
        </Text>
      )}
      renderItem={({ item }) => (
        <Pressable
          disabled={item.id === meId || opening !== null}
          onPress={() => onOpen(item.id)}
          style={({ pressed }) => [styles.person, pressed ? { backgroundColor: t.muted } : null]}
        >
          <View>
            <Avatar name={item.name} size={44} url={item.avatarUrl} />
            {opening === item.id && (
              <View style={[StyleSheet.absoluteFill, styles.opening, { backgroundColor: `${t.background}b3` }]}>
                <ActivityIndicator size="small" color={t.text} />
              </View>
            )}
            <View
              style={[styles.dot, { borderColor: t.background, backgroundColor: item.active ? '#22c55e' : t.barMuted }]}
            />
          </View>
          <View style={{ flex: 1, minWidth: 0 }}>
            <Text numberOfLines={1} style={{ color: t.text, fontSize: 16 }}>
              {item.id === meId ? `${item.name} (Ty)` : item.name}
            </Text>
            <Text numberOfLines={1} style={{ color: t.mutedText, fontSize: 14, marginTop: 2 }}>
              {item.detail}
            </Text>
          </View>
        </Pressable>
      )}
    />
  )
}

const styles = StyleSheet.create({
  headerButton: { width: 42, height: 42, alignItems: 'center', justifyContent: 'center' },
  top: { gap: 10, paddingHorizontal: 16, paddingTop: 10, paddingBottom: 8 },
  chip: { paddingHorizontal: 14, paddingVertical: 7, borderRadius: 999 },
  archive: { flexDirection: 'row', alignItems: 'center', gap: 13, paddingHorizontal: 16, minHeight: 50 },
  heading: { fontSize: 14, fontWeight: '700', paddingHorizontal: 16, paddingTop: 14, paddingBottom: 4 },
  hit: { gap: 2, paddingHorizontal: 16, paddingVertical: 10 },
  section: { paddingHorizontal: 16, paddingTop: 14, paddingBottom: 4, fontSize: 13.5, fontWeight: '600' },
  person: { flexDirection: 'row', alignItems: 'center', gap: 13, paddingHorizontal: 16, paddingVertical: 9 },
  opening: { alignItems: 'center', justifyContent: 'center', borderRadius: 22 },
  dot: { position: 'absolute', right: -1, bottom: -1, width: 13, height: 13, borderRadius: 7, borderWidth: 2 },
})
