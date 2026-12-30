import { router } from 'expo-router'
import type { ReactNode } from 'react'
import { ActivityIndicator, Alert, Linking, Pressable, StyleSheet, Text, View } from 'react-native'

import { Avatar } from '@/components/Avatar'
import { MessageIcon, PhoneIcon } from '@/components/icons'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { useChatActions } from '@/lib/chat'
import { useTheme, type Theme } from '@/lib/theme'
import type { TeamPerson, TeamState } from '@/lib/types'

const LABELS: Record<TeamState, string> = {
  PRESENT: 'W pracy',
  EXPECTED: 'Zmiana bez odbicia',
  ABSENT: 'Nie ma teraz',
}

const colors = (t: Theme, state: TeamState) =>
  state === 'PRESENT'
    ? { background: t.okBg, text: t.okText, dot: '#10b981' }
    : state === 'EXPECTED'
      ? { background: t.warnBg, text: t.warnText, dot: '#f59e0b' }
      : { background: t.muted, text: t.mutedText, dot: t.barMuted }

/** Zdjęcie z kropką stanu, imię, stan i drugi wiersz (dział, stanowisko, godziny). */
export function PersonLine({ person, detail }: { person: TeamPerson; detail: string }) {
  const t = useTheme()
  const tone = colors(t, person.state)
  return (
    <View style={styles.person}>
      <View>
        <Avatar name={person.name} size={42} url={person.avatarUrl} />
        <View style={[styles.dot, { backgroundColor: tone.dot, borderColor: t.card }]} />
      </View>
      <View style={styles.texts}>
        <View style={styles.nameRow}>
          <Text style={[styles.name, { color: t.text }]} numberOfLines={2}>
            {person.name}
          </Text>
          <View style={[styles.state, { backgroundColor: tone.background }]}>
            <Text style={[styles.stateText, { color: tone.text }]}>{LABELS[person.state]}</Text>
          </View>
        </View>
        <Text style={[styles.detail, { color: t.mutedText }]}>{detail}</Text>
      </View>
    </View>
  )
}

/** Wiadomość w naszym czacie (bez konta i przy sobie samym jej nie ma) i telefon (bez numeru go nie ma). */
export function ContactButtons({ person, storeId }: { person: TeamPerson; storeId: string }) {
  const t = useTheme()
  const { me } = useAuth()
  const { direct } = useChatActions()
  const { userId, phone } = person
  if (userId !== null && userId === me?.id) return null

  const write = () => {
    if (!userId) return
    direct.mutate(
      { userId, storeId },
      {
        onSuccess: (conversation) => router.push({ pathname: '/chat/[id]', params: { id: conversation.id } }),
        onError: (error) =>
          Alert.alert('Nie udało się otworzyć rozmowy', error instanceof ApiError ? error.message : undefined),
      },
    )
  }
  const call = () => {
    if (!phone) return
    Linking.openURL(`tel:${phone.replace(/[^\d+]/g, '')}`).catch(() => Alert.alert('Nie udało się zadzwonić', phone))
  }

  return (
    <View style={styles.buttons}>
      {userId ? (
        <RoundButton label={`Napisz: ${person.name}`} onPress={write} disabled={direct.isPending}>
          {direct.isPending ? (
            <ActivityIndicator size="small" color={t.mutedText} />
          ) : (
            <MessageIcon color={t.text} size={20} />
          )}
        </RoundButton>
      ) : null}
      {phone ? (
        <RoundButton label={`Zadzwoń: ${person.name}`} onPress={call}>
          <PhoneIcon color={t.text} size={20} />
        </RoundButton>
      ) : null}
    </View>
  )
}

function RoundButton({
  label,
  onPress,
  disabled,
  children,
}: {
  label: string
  onPress: () => void
  disabled?: boolean
  children: ReactNode
}) {
  const t = useTheme()
  return (
    <Pressable
      onPress={onPress}
      disabled={disabled}
      accessibilityRole="button"
      accessibilityLabel={label}
      style={({ pressed }) => [styles.round, { backgroundColor: t.muted, opacity: pressed ? 0.6 : 1 }]}
    >
      {children}
    </Pressable>
  )
}

const styles = StyleSheet.create({
  person: { flex: 1, flexDirection: 'row', alignItems: 'center', gap: 12 },
  texts: { flex: 1, gap: 2 },
  nameRow: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', columnGap: 8, rowGap: 3 },
  name: { fontSize: 16, fontWeight: '600', flexShrink: 1 },
  detail: { fontSize: 14, fontVariant: ['tabular-nums'] },
  state: { borderRadius: 6, paddingHorizontal: 7, paddingVertical: 2 },
  stateText: { fontSize: 12, fontWeight: '600' },
  dot: { position: 'absolute', right: -2, bottom: -2, width: 15, height: 15, borderRadius: 8, borderWidth: 2 },
  buttons: { flexDirection: 'row', gap: 8 },
  round: { width: 44, height: 44, borderRadius: 22, alignItems: 'center', justifyContent: 'center' },
})
