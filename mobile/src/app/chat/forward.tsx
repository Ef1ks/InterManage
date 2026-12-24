import { router, useLocalSearchParams } from 'expo-router'
import { useMemo, useState } from 'react'
import { ActivityIndicator, FlatList, Pressable, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { Avatar } from '@/components/Avatar'
import { EmptyNote, SearchField, sortConversations } from '@/components/chat-list'
import { ConversationIcon } from '@/components/ConversationIcon'
import { CheckIcon, SendIcon } from '@/components/icons'
import { showError, showSnack } from '@/components/Snackbar'
import { Loading } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { useCandidates, useChatActions, useConversations } from '@/lib/chat'
import { conversationTitle, counted } from '@/lib/chat-format'
import { useChatColors } from '@/lib/chat-themes'
import { useTheme } from '@/lib/theme'
import type { ChatConversation, ChatPerson } from '@/lib/types'

/** Tyle rozmów naraz (jak w WhatsAppie i na serwerze). */
const MAX_TARGETS = 5

type Target = { key: string; title: string; conversation?: ChatConversation; person?: ChatPerson }

/** Przekazanie wiadomości `ids`: rozmowy od najświeższej i osoby, z którymi jeszcze nie mam rozmowy. */
export default function ChatForwardScreen() {
  const { ids } = useLocalSearchParams<{ ids: string }>()
  const messageIds = ids.split(',')
  const t = useTheme()
  const c = useChatColors()
  const insets = useSafeAreaInsets()
  const { me, store } = useAuth()
  const conversations = useConversations(store?.id)
  const candidates = useCandidates(store?.id, true)
  const { forward, direct } = useChatActions()
  const [query, setQuery] = useState('')
  const [chosen, setChosen] = useState<Target[]>([])
  const [sending, setSending] = useState(false)

  const targets = useMemo<Target[]>(() => {
    const chats = sortConversations((conversations.data ?? []).filter((item) => item.canPost))
    const known = new Set((conversations.data ?? []).map((item) => item.peer?.id).filter(Boolean))
    return [
      ...chats.map((conversation) => ({ key: conversation.id, title: conversationTitle(conversation), conversation })),
      ...(candidates.data ?? [])
        .filter((person) => !known.has(person.id) && person.id !== me?.id)
        .sort((a, b) => a.name.localeCompare(b.name, 'pl'))
        .map((person) => ({ key: person.id, title: person.name, person })),
    ]
  }, [conversations.data, candidates.data, me?.id])
  const needle = query.trim().toLowerCase()
  const shown = targets.filter((target) => target.title.toLowerCase().includes(needle))

  const toggle = (target: Target) =>
    setChosen((current) => {
      if (current.some((item) => item.key === target.key)) return current.filter((item) => item.key !== target.key)
      if (current.length >= MAX_TARGETS) {
        showSnack(`Jednym razem przekażesz najwyżej do ${MAX_TARGETS} rozmów`)
        return current
      }
      return [...current, target]
    })

  const send = async () => {
    setSending(true)
    try {
      const conversationIds: string[] = []
      for (const target of chosen) {
        // Osoba bez rozmowy: najpierw zakłada się rozmowa z nią.
        const id = target.conversation?.id ?? (await direct.mutateAsync({ userId: target.key, storeId: store?.id })).id
        conversationIds.push(id)
      }
      await forward.mutateAsync({ messageIds, conversationIds })
      showSnack(
        messageIds.length === 1
          ? 'Wiadomość przekazana'
          : `Przekazano ${counted(messageIds.length, 'wiadomość', 'wiadomości', 'wiadomości')}`,
      )
      // Jedna rozmowa: od razu do niej; kilka: z powrotem tam, skąd przekazano.
      if (conversationIds.length === 1) {
        router.replace({ pathname: '/chat/[id]', params: { id: conversationIds[0] } })
      } else router.back()
    } catch (error) {
      showError('Nie udało się przekazać wiadomości')(error)
      setSending(false)
    }
  }

  return (
    <View style={{ flex: 1 }}>
      <View style={{ paddingHorizontal: 16, paddingVertical: 10 }}>
        <SearchField value={query} onChange={setQuery} placeholder="Szukaj rozmowy albo osoby" />
      </View>
      {conversations.isPending ? (
        <Loading />
      ) : (
        <FlatList
          data={shown}
          extraData={chosen}
          keyExtractor={(item) => item.key}
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={{ paddingBottom: insets.bottom + 96 }}
          ListEmptyComponent={<EmptyNote>Nic nie znaleziono.</EmptyNote>}
          renderItem={({ item }) => {
            const selected = chosen.some((target) => target.key === item.key)
            return (
              <Pressable
                onPress={() => toggle(item)}
                disabled={sending}
                accessibilityRole="checkbox"
                accessibilityState={{ checked: selected }}
                style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
              >
                {item.conversation ? (
                  <ConversationIcon conversation={item.conversation} title={item.title} size={44} theme={t} />
                ) : (
                  <Avatar name={item.title} size={44} url={item.person?.avatarUrl} />
                )}
                <Text numberOfLines={1} style={{ flex: 1, color: t.text, fontSize: 16 }}>
                  {item.title}
                </Text>
                <View
                  style={[
                    styles.check,
                    selected ? { backgroundColor: c.accent, borderColor: c.accent } : { borderColor: t.mutedText },
                  ]}
                >
                  {selected ? <CheckIcon color={c.accentText} size={15} strokeWidth={3} /> : null}
                </View>
              </Pressable>
            )
          }}
        />
      )}
      {chosen.length > 0 ? (
        <View
          style={[
            styles.bar,
            { backgroundColor: t.card, borderTopColor: t.border, paddingBottom: Math.max(insets.bottom, 12) },
          ]}
        >
          <Text numberOfLines={2} style={{ flex: 1, color: t.text, fontSize: 14.5, lineHeight: 20 }}>
            {chosen.map((target) => target.title).join(', ')}
          </Text>
          <Pressable
            onPress={() => void send()}
            disabled={sending}
            accessibilityRole="button"
            accessibilityLabel="Przekaż"
            style={({ pressed }) => [
              styles.send,
              { backgroundColor: c.accent },
              pressed ? { transform: [{ scale: 0.95 }] } : null,
            ]}
          >
            {sending ? <ActivityIndicator color={c.accentText} /> : <SendIcon color={c.accentText} size={21} />}
          </Pressable>
        </View>
      ) : null}
    </View>
  )
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row', alignItems: 'center', gap: 13, paddingHorizontal: 16, paddingVertical: 8 },
  check: {
    width: 24,
    height: 24,
    borderRadius: 12,
    borderWidth: 2,
    alignItems: 'center',
    justifyContent: 'center',
  },
  bar: {
    position: 'absolute',
    left: 0,
    right: 0,
    bottom: 0,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 14,
    paddingHorizontal: 16,
    paddingTop: 12,
    borderTopWidth: StyleSheet.hairlineWidth,
  },
  send: { width: 50, height: 50, borderRadius: 25, alignItems: 'center', justifyContent: 'center' },
})
