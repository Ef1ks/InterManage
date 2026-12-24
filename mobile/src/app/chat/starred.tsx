import { router } from 'expo-router'
import { FlatList, Pressable, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { Avatar } from '@/components/Avatar'
import { EmptyNote, messageText } from '@/components/chat-list'
import { Loading } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { useConversations, useStarredMessages } from '@/lib/chat'
import { conversationTitle, listTime } from '@/lib/chat-format'
import { requestJump } from '@/lib/chat-themes'
import { useTheme } from '@/lib/theme'

/** Moje wiadomości z gwiazdką ze wszystkich rozmów, od najnowszej; dotknięcie otwiera rozmowę w tym miejscu. */
export default function ChatStarredScreen() {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { me, store } = useAuth()
  const { data, isPending, isError } = useStarredMessages()
  const { data: conversations } = useConversations(store?.id)
  const titles = new Map((conversations ?? []).map((item) => [item.id, conversationTitle(item)]))
  if (isPending) return <Loading />
  return (
    <FlatList
      data={data ?? []}
      keyExtractor={(item) => item.message.id}
      contentContainerStyle={{ paddingBottom: insets.bottom + 24 }}
      ListEmptyComponent={
        <EmptyNote>
          {isError
            ? 'Nie udało się wczytać wiadomości z gwiazdką.'
            : 'Oznacz wiadomość gwiazdką w jej menu, a znajdziesz ją tutaj.'}
        </EmptyNote>
      }
      renderItem={({ item: { conversationId, message } }) => (
        <Pressable
          onPress={() => {
            requestJump(conversationId, message.id)
            router.push({ pathname: '/chat/[id]', params: { id: conversationId } })
          }}
          accessibilityRole="button"
          style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
        >
          <Avatar name={message.authorName ?? '?'} size={40} url={message.authorAvatarUrl} />
          <View style={{ flex: 1, minWidth: 0, gap: 2 }}>
            <View style={{ flexDirection: 'row', alignItems: 'baseline', gap: 8 }}>
              <Text numberOfLines={1} style={{ flex: 1, color: t.mutedText, fontSize: 14 }}>
                <Text style={{ color: t.text, fontWeight: '600' }}>
                  {message.authorId === me?.id ? 'Ty' : (message.authorName ?? 'Ktoś')}
                </Text>
                {` · ${titles.get(conversationId) ?? 'Rozmowa'}`}
              </Text>
              <Text style={{ color: t.mutedText, fontSize: 12, fontVariant: ['tabular-nums'] }}>
                {listTime(message.createdAt)}
              </Text>
            </View>
            <Text numberOfLines={3} style={{ color: t.text, fontSize: 14.5, lineHeight: 20 }}>
              {messageText(message)}
            </Text>
          </View>
        </Pressable>
      )}
    />
  )
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row', gap: 12, paddingHorizontal: 16, paddingVertical: 11 },
})
