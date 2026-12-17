import { router, useLocalSearchParams } from 'expo-router'
import { useMemo, useState } from 'react'
import { Alert, FlatList, Pressable, StyleSheet, Text, TextInput, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { Avatar } from '@/components/Avatar'
import { Loading } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { useCandidates, useChatActions } from '@/lib/chat'
import { useTheme } from '@/lib/theme'
import type { ChatPerson } from '@/lib/types'

/**
 * Wysłanie kontaktu do rozmowy `id`: osoby ze wszystkich moich sklepów, dotknięcie wysyła kartę osoby i wraca do
 * rozmowy. Kto dostanie kartę, może napisać do tej osoby, także z innego sklepu.
 */
export default function ChatContactScreen() {
  const { id } = useLocalSearchParams<{ id: string }>()
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { store } = useAuth()
  const [query, setQuery] = useState('')
  const candidates = useCandidates(store?.id, true)
  const { sendContact } = useChatActions()
  const people = useMemo(() => {
    const needle = query.trim().toLowerCase()
    return [...(candidates.data ?? [])]
      .sort((a, b) => a.name.localeCompare(b.name, 'pl'))
      .filter((person) => person.name.toLowerCase().includes(needle))
  }, [candidates.data, query])

  const send = (person: ChatPerson) => {
    if (sendContact.isPending) return
    sendContact.mutate(
      { conversationId: id, contactId: person.id },
      {
        onSuccess: () => router.back(),
        onError: (error) =>
          Alert.alert('Nie udało się wysłać kontaktu', error instanceof ApiError ? error.message : undefined),
      },
    )
  }

  return (
    <View style={{ flex: 1, backgroundColor: t.background }}>
      <View style={styles.head}>
        <Text style={{ color: t.mutedText, fontSize: 13, lineHeight: 18 }}>
          W rozmowie pojawi się karta osoby. Każdy, kto ją dostanie, może napisać do tej osoby, także z innego sklepu.
        </Text>
        <TextInput
          value={query}
          onChangeText={setQuery}
          placeholder="Szukaj osoby"
          placeholderTextColor={t.mutedText}
          style={[styles.input, { color: t.text, backgroundColor: t.card, borderColor: t.border }]}
        />
      </View>
      {candidates.isPending ? (
        <Loading />
      ) : (
        <FlatList
          data={people}
          keyExtractor={(item) => item.id}
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={{ paddingBottom: insets.bottom + 24 }}
          ListEmptyComponent={
            <Text style={{ color: t.mutedText, textAlign: 'center', marginTop: 32 }}>Nikogo nie znaleziono</Text>
          }
          renderItem={({ item }) => (
            <Pressable
              onPress={() => send(item)}
              accessibilityRole="button"
              accessibilityLabel={`Wyślij kontakt: ${item.name}`}
              style={({ pressed }) => [
                styles.person,
                pressed ? { backgroundColor: t.muted } : null,
                sendContact.isPending ? { opacity: 0.6 } : null,
              ]}
            >
              <Avatar name={item.name} size={40} url={item.avatarUrl} />
              <Text numberOfLines={1} style={{ flex: 1, color: t.text, fontSize: 15 }}>
                {item.name}
              </Text>
            </Pressable>
          )}
        />
      )}
    </View>
  )
}

const styles = StyleSheet.create({
  head: { padding: 16, gap: 12 },
  input: { borderWidth: 1, borderRadius: 12, paddingHorizontal: 12, paddingVertical: 10, fontSize: 15 },
  person: { flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 16, paddingVertical: 8 },
})
