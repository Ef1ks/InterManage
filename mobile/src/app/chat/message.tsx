import { useLocalSearchParams } from 'expo-router'
import type { ReactNode } from 'react'
import { ScrollView, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { Avatar } from '@/components/Avatar'
import { EmptyNote, messageText } from '@/components/chat-list'
import { CheckCheckIcon, CheckIcon } from '@/components/icons'
import { Loading } from '@/components/ui'
import { useThread } from '@/lib/chat'
import { dayLabel, messageTime } from '@/lib/chat-format'
import { receiptsOf } from '@/lib/chat-receipts'
import { mineColors, useChatColors } from '@/lib/chat-themes'
import { useTheme } from '@/lib/theme'
import type { ChatPerson } from '@/lib/types'

/** Informacje o mojej wiadomości: kto wyświetlił, do kogo doszła, a do kogo jeszcze nie. */
export default function ChatMessageInfoScreen() {
  const { id, messageId } = useLocalSearchParams<{ id: string; messageId: string }>()
  const t = useTheme()
  const c = useChatColors()
  const insets = useSafeAreaInsets()
  // Ta sama rozmowa co pod spodem (z pamięci), więc wyświetlenia dochodzą tu na żywo.
  const thread = useThread(id)
  const pages = thread.data?.pages
  const message = pages?.flatMap((page) => page.messages).find((item) => item.id === messageId)
  if (thread.isPending) return <Loading />
  if (!pages || !message) return <EmptyNote>Nie udało się wczytać wiadomości.</EmptyNote>
  const receipts = receiptsOf(pages[0], message)
  return (
    <ScrollView contentContainerStyle={{ padding: 16, gap: 22, paddingBottom: insets.bottom + 24 }}>
      <View style={{ gap: 8 }}>
        <View style={[styles.bubble, { backgroundColor: c.out }]}>
          <Text numberOfLines={6} style={{ color: mineColors(c).text, fontSize: 15, lineHeight: 21 }}>
            {messageText(message)}
          </Text>
        </View>
        <Text style={{ color: t.mutedText, fontSize: 13, lineHeight: 18 }}>
          Wysłana: {dayLabel(message.createdAt)}, {messageTime(message.createdAt)}
          {message.editedAt ? ` · zmieniona o ${messageTime(message.editedAt)}` : ''}
        </Text>
      </View>
      <People
        title="Wyświetlona"
        icon={<CheckCheckIcon color={c.tick} size={18} />}
        people={receipts.read}
        empty="Jeszcze nikt nie wyświetlił."
      />
      {receipts.delivered.length > 0 ? (
        <People
          title="Dostarczona"
          icon={<CheckCheckIcon color={t.mutedText} size={18} />}
          people={receipts.delivered}
        />
      ) : null}
      {receipts.waiting.length > 0 ? (
        <People
          title="Jeszcze nie doszła"
          icon={<CheckIcon color={t.mutedText} size={18} />}
          people={receipts.waiting}
        />
      ) : null}
      <Text style={{ color: t.mutedText, fontSize: 13, lineHeight: 18 }}>
        Kto wyłączył potwierdzenia odczytu, zostaje przy „Dostarczona”, także po przeczytaniu.
      </Text>
    </ScrollView>
  )
}

function People({
  title,
  icon,
  people,
  empty,
}: {
  title: string
  icon: ReactNode
  people: ChatPerson[]
  empty?: string
}) {
  const t = useTheme()
  return (
    <View style={{ gap: 10 }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 7 }}>
        {icon}
        <Text accessibilityRole="header" style={{ color: t.text, fontSize: 15.5, fontWeight: '600' }}>
          {title}
        </Text>
        {people.length > 0 ? (
          <Text style={{ color: t.mutedText, fontSize: 14, fontVariant: ['tabular-nums'] }}>{people.length}</Text>
        ) : null}
      </View>
      {people.length === 0 ? <Text style={{ color: t.mutedText, fontSize: 14 }}>{empty}</Text> : null}
      {people.map((person) => (
        <View key={person.id} style={{ flexDirection: 'row', alignItems: 'center', gap: 12 }}>
          <Avatar name={person.name} size={36} url={person.avatarUrl} />
          <Text numberOfLines={1} style={{ flex: 1, color: t.text, fontSize: 15.5 }}>
            {person.name}
          </Text>
        </View>
      ))}
    </View>
  )
}

const styles = StyleSheet.create({
  bubble: {
    alignSelf: 'flex-end',
    maxWidth: '86%',
    borderRadius: 10,
    borderTopRightRadius: 0,
    paddingHorizontal: 10,
    paddingVertical: 7,
  },
})
