import { router } from 'expo-router'
import { ActivityIndicator, Alert, Pressable, StyleSheet, Text, View } from 'react-native'

import { Avatar } from '@/components/Avatar'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { useChatActions } from '@/lib/chat'
import type { Theme } from '@/lib/theme'
import type { ChatPerson } from '@/lib/types'

/**
 * Karta wysłanego kontaktu w dymku: zdjęcie, imię i „Napisz” (rozmowa z tą osobą, także z innego sklepu).
 * Własna karta (ktoś wysłał mój kontakt) jest bez przycisku.
 */
export function ChatContactCard({ person, mine, theme: t }: { person: ChatPerson; mine: boolean; theme: Theme }) {
  const { me, store } = useAuth()
  const { direct } = useChatActions()
  const own = person.id === me?.id
  const textColor = mine ? t.primaryText : t.text
  const write = () =>
    direct.mutate(
      { userId: person.id, storeId: store?.id },
      {
        onSuccess: (conversation) => router.push({ pathname: '/chat/[id]', params: { id: conversation.id } }),
        onError: (error) =>
          Alert.alert('Nie udało się otworzyć rozmowy', error instanceof ApiError ? error.message : undefined),
      },
    )
  return (
    <View style={[styles.card, { backgroundColor: mine ? 'rgba(255,255,255,0.15)' : t.card }]}>
      <View style={styles.person}>
        <Avatar name={person.name} size={40} url={person.avatarUrl} />
        <View style={{ flexShrink: 1 }}>
          <Text numberOfLines={1} style={[styles.name, { color: textColor }]}>
            {person.name}
          </Text>
          <Text style={{ color: textColor, opacity: 0.7, fontSize: 12 }}>Kontakt</Text>
        </View>
      </View>
      {own ? null : (
        <Pressable
          onPress={write}
          disabled={direct.isPending}
          accessibilityRole="button"
          accessibilityLabel={`Napisz do: ${person.name}`}
          style={({ pressed }) => [
            styles.button,
            { borderColor: mine ? 'rgba(255,255,255,0.4)' : t.border },
            pressed ? { opacity: 0.7 } : null,
          ]}
        >
          {direct.isPending ? (
            <ActivityIndicator size="small" color={textColor} />
          ) : (
            <Text style={{ color: textColor, fontWeight: '600', fontSize: 14 }}>Napisz</Text>
          )}
        </Pressable>
      )}
    </View>
  )
}

const styles = StyleSheet.create({
  card: { borderRadius: 14, padding: 8, gap: 8, marginTop: 2, marginBottom: 2, minWidth: 200 },
  person: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  name: { fontSize: 15, fontWeight: '700' },
  button: { borderWidth: 1, borderRadius: 10, paddingVertical: 7, alignItems: 'center', minHeight: 34 },
})
