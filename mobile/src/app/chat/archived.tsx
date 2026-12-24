import { FlatList, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { EmptyNote, sortConversations, useConversationRows } from '@/components/chat-list'
import { SnackHost } from '@/components/Snackbar'
import { Loading } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { useConversations } from '@/lib/chat'
import { useTheme } from '@/lib/theme'

/** Rozmowy odłożone do archiwum; wracają na listę z menu po przytrzymaniu. */
export default function ChatArchivedScreen() {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { store } = useAuth()
  const conversations = useConversations(store?.id)
  const { renderRow, sheets } = useConversationRows()
  if (conversations.isPending) return <Loading />
  const archived = sortConversations((conversations.data ?? []).filter((conversation) => conversation.archived))
  return (
    <View style={{ flex: 1 }}>
      <FlatList
        data={archived}
        keyExtractor={(item) => item.id}
        renderItem={({ item }) => <>{renderRow(item)}</>}
        contentContainerStyle={{ paddingBottom: insets.bottom + 24 }}
        ListHeaderComponent={
          <Text style={[styles.note, { color: t.mutedText }]}>
            Rozmowy z archiwum nie powiadamiają o nowych wiadomościach, poza oznaczeniem i odpowiedzią dla Ciebie.
          </Text>
        }
        ListEmptyComponent={<EmptyNote>Archiwum jest puste. Rozmowę dodasz z jej menu na liście.</EmptyNote>}
      />
      <SnackHost bottom={insets.bottom + 12} />
      {sheets}
    </View>
  )
}

const styles = StyleSheet.create({
  note: { fontSize: 13, lineHeight: 18, paddingHorizontal: 16, paddingVertical: 12 },
})
