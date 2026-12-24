import { router } from 'expo-router'
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native'

import { Avatar } from '@/components/Avatar'
import { showError } from '@/components/Snackbar'
import { useAuth } from '@/lib/auth'
import { useChatActions } from '@/lib/chat'
import type { ChatColors } from '@/lib/chat-themes'
import type { ChatPerson } from '@/lib/types'

/**
 * Karta wysłanego kontaktu w dymku: zdjęcie, imię i „Napisz” (rozmowa z tą osobą, także z innego sklepu).
 * Własna karta (ktoś wysłał mój kontakt) jest bez przycisku.
 */
export function ChatContactCard({ person, colors: c }: { person: ChatPerson; colors: ChatColors }) {
  const { me, store } = useAuth()
  const { direct } = useChatActions()
  const own = person.id === me?.id
  const write = () =>
    direct.mutate(
      { userId: person.id, storeId: store?.id },
      {
        onSuccess: (conversation) => router.push({ pathname: '/chat/[id]', params: { id: conversation.id } }),
        onError: showError('Nie udało się otworzyć rozmowy'),
      },
    )
  return (
    <View style={styles.card}>
      <View style={styles.person}>
        <Avatar name={person.name} size={42} url={person.avatarUrl} />
        <View style={{ flexShrink: 1 }}>
          <Text numberOfLines={1} style={[styles.name, { color: c.text }]}>
            {person.name}
          </Text>
          <Text style={{ color: c.meta, fontSize: 12.5 }}>Kontakt</Text>
        </View>
      </View>
      {own ? null : (
        <Pressable
          onPress={write}
          disabled={direct.isPending}
          accessibilityRole="button"
          accessibilityLabel={`Napisz do: ${person.name}`}
          style={({ pressed }) => [styles.button, { borderTopColor: c.insetOut, opacity: pressed ? 0.6 : 1 }]}
        >
          {direct.isPending ? (
            <ActivityIndicator size="small" color={c.accent} />
          ) : (
            <Text style={{ color: c.accent, fontWeight: '600', fontSize: 14.5 }}>Napisz</Text>
          )}
        </Pressable>
      )}
    </View>
  )
}

const styles = StyleSheet.create({
  card: { minWidth: 220 },
  person: { flexDirection: 'row', alignItems: 'center', gap: 10, paddingVertical: 4 },
  name: { fontSize: 15.5, fontWeight: '600' },
  button: { borderTopWidth: 1, marginTop: 6, minHeight: 40, alignItems: 'center', justifyContent: 'center' },
})
