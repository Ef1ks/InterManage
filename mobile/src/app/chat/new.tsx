import { router } from 'expo-router'
import { useMemo, useState } from 'react'
import { ActivityIndicator, FlatList, Pressable, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { Avatar } from '@/components/Avatar'
import { EmptyNote, SearchField } from '@/components/chat-list'
import { UsersRoundIcon } from '@/components/icons'
import { showError } from '@/components/Snackbar'
import { Loading } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { useCandidates, useChatActions } from '@/lib/chat'
import { useChatColors } from '@/lib/chat-themes'
import { useTheme } from '@/lib/theme'

/** Nowa rozmowa: grupa, notatki do siebie i osoby ze wszystkich moich sklepów. */
export default function ChatNewScreen() {
  const t = useTheme()
  const c = useChatColors()
  const insets = useSafeAreaInsets()
  const { me, store } = useAuth()
  const [query, setQuery] = useState('')
  const candidates = useCandidates(store?.id, true)
  const { direct } = useChatActions()
  const canCreateGroup =
    !!me && (me.owner || Object.values(me.storePermissions ?? {}).some((value) => value?.CHAT === 'EDIT'))
  const needle = query.trim().toLowerCase()
  const people = useMemo(
    () =>
      (candidates.data ?? [])
        .filter((person) => person.name.toLowerCase().includes(needle))
        .sort((a, b) => a.name.localeCompare(b.name, 'pl')),
    [candidates.data, needle],
  )
  const openWith = (userId: string) =>
    direct.mutate(
      { userId, storeId: store?.id },
      {
        // Zamiast tego ekranu: „Wstecz” z rozmowy wraca na listę.
        onSuccess: (conversation) => router.replace({ pathname: '/chat/[id]', params: { id: conversation.id } }),
        onError: showError('Nie udało się otworzyć rozmowy'),
      },
    )
  const opening = direct.isPending ? direct.variables.userId : null

  const person = (id: string, name: string, avatarUrl: string | null, detail?: string) => (
    <Pressable
      onPress={() => openWith(id)}
      disabled={opening !== null}
      accessibilityRole="button"
      style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
    >
      <Avatar name={name} size={44} url={avatarUrl} />
      <View style={{ flex: 1, minWidth: 0 }}>
        <Text numberOfLines={1} style={{ color: t.text, fontSize: 16 }}>
          {detail ? `${name} (Ty)` : name}
        </Text>
        {detail ? <Text style={{ color: t.mutedText, fontSize: 13.5 }}>{detail}</Text> : null}
      </View>
      {opening === id ? <ActivityIndicator color={t.mutedText} /> : null}
    </Pressable>
  )

  return (
    <View style={{ flex: 1 }}>
      <View style={{ paddingHorizontal: 16, paddingVertical: 10 }}>
        <SearchField value={query} onChange={setQuery} placeholder="Szukaj osoby" />
      </View>
      {candidates.isPending ? (
        <Loading />
      ) : (
        <FlatList
          data={people}
          keyExtractor={(item) => item.id}
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={{ paddingBottom: insets.bottom + 24 }}
          ListHeaderComponent={
            needle ? undefined : (
              <>
                {canCreateGroup ? (
                  <Pressable
                    onPress={() => router.replace('/chat/group')}
                    accessibilityRole="button"
                    style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
                  >
                    <View style={[styles.circle, { backgroundColor: c.accent }]}>
                      <UsersRoundIcon color={c.accentText} size={22} />
                    </View>
                    <Text style={{ color: t.text, fontSize: 16, fontWeight: '600' }}>Nowa grupa</Text>
                  </Pressable>
                ) : null}
                {me ? person(me.id, me.displayName, me.avatar?.url ?? null, 'Notatki do siebie') : null}
              </>
            )
          }
          ListEmptyComponent={
            <EmptyNote>
              {candidates.isError ? 'Nie udało się wczytać osób.' : needle ? 'Nikogo nie znaleziono.' : ''}
            </EmptyNote>
          }
          renderItem={({ item }) => person(item.id, item.name, item.avatarUrl)}
        />
      )}
    </View>
  )
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row', alignItems: 'center', gap: 13, paddingHorizontal: 16, paddingVertical: 8 },
  circle: { width: 44, height: 44, borderRadius: 22, alignItems: 'center', justifyContent: 'center' },
})
