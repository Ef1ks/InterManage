import { router, Stack, useLocalSearchParams } from 'expo-router'
import { useMemo, useState } from 'react'
import { ActivityIndicator, Alert, FlatList, Pressable, StyleSheet, Text, TextInput, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { Avatar } from '@/components/Avatar'
import { CheckIcon } from '@/components/icons'
import { Loading } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { useCandidates, useChatActions, useChatInfo } from '@/lib/chat'
import { useTheme, type Theme } from '@/lib/theme'
import type { ChatInfo, ChatPerson } from '@/lib/types'

type Scope = 'store' | 'company'

/**
 * Nowa grupa (bez `id`) albo zmiana istniejącej: nazwa (zarządzający czatem, także czat sklepu) i członkowie (tylko
 * grupa). Jak w przeglądarce: grupa sklepu bierze osoby ze sklepu, niezależna ze wszystkich moich sklepów.
 */
export default function ChatGroupScreen() {
  const { id } = useLocalSearchParams<{ id?: string }>()
  const { store } = useAuth()
  const info = useChatInfo(id ?? '', store?.id, !!id)
  if (id && info.isPending) return <Loading />
  return <GroupForm key={id ?? 'new'} info={id ? (info.data ?? null) : null} />
}

function GroupForm({ info }: { info: ChatInfo | null }) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { me, store } = useAuth()
  const conversation = info?.conversation ?? null
  const editing = conversation !== null
  const permissions = me?.permissions ?? {}
  const canStoreGroup = !!me && (me.owner || permissions.CHAT === 'EDIT')
  const canCompanyGroup =
    !!me && (me.owner || Object.values(me.storePermissions ?? {}).some((value) => value?.CHAT === 'EDIT'))
  const [scope, setScope] = useState<Scope>(
    editing ? (conversation.storeId ? 'store' : 'company') : canStoreGroup ? 'store' : 'company',
  )
  const [name, setName] = useState(conversation?.name ?? '')
  const [selected, setSelected] = useState<Set<string>>(
    () => new Set((info?.members ?? []).filter((member) => !member.me).map((member) => member.id)),
  )
  const [query, setQuery] = useState('')
  const showsMembers = !editing || conversation.canManage
  const showsName = !editing || conversation.canEdit
  const candidates = useCandidates(showsMembers ? (conversation?.storeId ?? store?.id) : undefined, scope === 'company')
  const { createGroup, rename, setMembers } = useChatActions()
  const saving = createGroup.isPending || rename.isPending || setMembers.isPending

  // Obecni członkowie (np. spoza listy po zmianie dostępu) też są do odznaczenia.
  const people = useMemo(() => {
    const byId = new Map<string, ChatPerson>()
    ;(info?.members ?? [])
      .filter((member) => !member.me)
      .forEach((member) => byId.set(member.id, { id: member.id, name: member.name, avatarUrl: member.avatarUrl }))
    ;(candidates.data ?? []).forEach((person) => byId.set(person.id, person))
    const text = query.trim().toLowerCase()
    return [...byId.values()]
      .filter((person) => person.name.toLowerCase().includes(text))
      .sort((a, b) => Number(selected.has(b.id)) - Number(selected.has(a.id)) || a.name.localeCompare(b.name, 'pl'))
    // Kolejność z chwili otwarcia, żeby zaznaczana osoba nie uciekała spod palca.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [info, candidates.data, query])

  const toggle = (personId: string) =>
    setSelected((current) => {
      const next = new Set(current)
      if (next.has(personId)) next.delete(personId)
      else next.add(personId)
      return next
    })

  const fail = (error: unknown) =>
    Alert.alert('Nie udało się zapisać', error instanceof ApiError ? error.message : undefined)

  const save = async () => {
    const trimmed = name.trim()
    if (showsName && !trimmed) {
      Alert.alert('Podaj nazwę grupy')
      return
    }
    try {
      if (!editing) {
        const created = await createGroup.mutateAsync({
          name: trimmed,
          storeId: scope === 'store' ? (store?.id ?? null) : null,
          memberIds: [...selected],
        })
        router.replace({ pathname: '/chat/[id]', params: { id: created.id } })
        return
      }
      if (showsName && trimmed !== (conversation.name ?? '')) {
        await rename.mutateAsync({ conversationId: conversation.id, name: trimmed })
      }
      if (showsMembers) {
        const mine = info?.members.find((member) => member.me)?.id
        await setMembers.mutateAsync({
          conversationId: conversation.id,
          userIds: [...(mine ? [mine] : []), ...selected],
        })
      }
      router.back()
    } catch (error) {
      fail(error)
    }
  }

  const title = editing ? (showsMembers ? 'Edytuj grupę' : 'Nazwa czatu') : 'Nowa grupa'

  return (
    <View style={{ flex: 1, backgroundColor: t.background }}>
      <Stack.Screen
        options={{
          title,
          headerRight: () => (
            <Pressable onPress={() => void save()} disabled={saving} hitSlop={8} accessibilityRole="button">
              {saving ? (
                <ActivityIndicator color={t.text} />
              ) : (
                <Text style={{ color: t.text, fontWeight: '700', fontSize: 16 }}>{editing ? 'Zapisz' : 'Utwórz'}</Text>
              )}
            </Pressable>
          ),
        }}
      />
      <View style={{ padding: 16, gap: 12 }}>
        {showsName ? (
          <TextInput
            value={name}
            onChangeText={setName}
            placeholder={
              conversation?.kind === 'STORE' ? `Cały sklep ${conversation.storeNumber ?? ''}` : 'Nazwa grupy'
            }
            placeholderTextColor={t.mutedText}
            maxLength={80}
            autoFocus={!editing}
            style={[styles.input, { color: t.text, backgroundColor: t.card, borderColor: t.border }]}
          />
        ) : null}
        {!editing && canStoreGroup && canCompanyGroup ? (
          <View style={[styles.segment, { backgroundColor: t.muted }]}>
            {(
              [
                ['store', `Sklep ${store?.number ?? ''}`],
                ['company', 'Niezależna od sklepu'],
              ] as const
            ).map(([value, label]) => (
              <Pressable
                key={value}
                onPress={() => setScope(value)}
                accessibilityRole="tab"
                accessibilityState={{ selected: scope === value }}
                style={[styles.segmentItem, scope === value ? { backgroundColor: t.card } : null]}
              >
                <Text style={{ color: scope === value ? t.text : t.mutedText, fontWeight: '600' }}>{label}</Text>
              </Pressable>
            ))}
          </View>
        ) : null}
        {showsMembers ? (
          <>
            <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '600' }}>
              Członkowie · zaznaczono {selected.size} (Ty jesteś zawsze)
            </Text>
            <TextInput
              value={query}
              onChangeText={setQuery}
              placeholder="Szukaj osoby"
              placeholderTextColor={t.mutedText}
              style={[styles.input, { color: t.text, backgroundColor: t.card, borderColor: t.border }]}
            />
          </>
        ) : null}
      </View>
      {showsMembers ? (
        candidates.isPending ? (
          <Loading />
        ) : (
          <FlatList
            data={people}
            keyExtractor={(item) => item.id}
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{ paddingBottom: insets.bottom + 24 }}
            renderItem={({ item }) => (
              <PersonRow person={item} theme={t} checked={selected.has(item.id)} onToggle={() => toggle(item.id)} />
            )}
          />
        )
      ) : null}
    </View>
  )
}

function PersonRow({
  person,
  theme: t,
  checked,
  onToggle,
}: {
  person: ChatPerson
  theme: Theme
  checked: boolean
  onToggle: () => void
}) {
  return (
    <Pressable
      onPress={onToggle}
      accessibilityRole="checkbox"
      accessibilityState={{ checked }}
      style={({ pressed }) => [styles.person, pressed ? { backgroundColor: t.muted } : null]}
    >
      <Avatar name={person.name} size={40} url={person.avatarUrl} />
      <Text numberOfLines={1} style={{ flex: 1, color: t.text, fontSize: 15 }}>
        {person.name}
      </Text>
      <View
        style={[
          styles.check,
          checked ? { backgroundColor: t.primary, borderColor: t.primary } : { borderColor: t.border },
        ]}
      >
        {checked ? <CheckIcon size={15} color={t.primaryText} strokeWidth={3} /> : null}
      </View>
    </Pressable>
  )
}

const styles = StyleSheet.create({
  input: { borderWidth: 1, borderRadius: 12, paddingHorizontal: 12, paddingVertical: 10, fontSize: 15 },
  segment: { flexDirection: 'row', borderRadius: 10, padding: 3 },
  segmentItem: { flex: 1, alignItems: 'center', paddingVertical: 8, borderRadius: 8 },
  person: { flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 16, paddingVertical: 8 },
  check: {
    width: 24,
    height: 24,
    borderRadius: 12,
    borderWidth: 2,
    alignItems: 'center',
    justifyContent: 'center',
  },
})
