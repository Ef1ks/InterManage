import { Pressable, StyleSheet, Text, View } from 'react-native'

import { Avatar } from '@/components/Avatar'
import { CheckIcon } from '@/components/icons'
import { SheetFrame } from '@/components/OptionSheet'
import { showError } from '@/components/Snackbar'
import { useChatActions } from '@/lib/chat'
import { counted } from '@/lib/chat-format'
import type { ChatColors } from '@/lib/chat-themes'
import { useTheme } from '@/lib/theme'
import type { ChatMessage, ChatPoll } from '@/lib/types'

/** Ankieta w dymku: dotknięcie odpowiedzi głosuje od razu, drugie zdejmuje głos. */
export function PollCard({
  message,
  poll,
  colors: c,
  onShowVotes,
  onLongPress,
}: {
  message: ChatMessage
  poll: ChatPoll
  colors: ChatColors
  onShowVotes: () => void
  onLongPress?: () => void
}) {
  const { vote } = useChatActions()
  // Zaznaczenie widać od razu po dotknięciu, liczby po odpowiedzi serwera.
  const pending = vote.isPending ? vote.variables.optionIds : null
  const chosen = pending ?? poll.options.filter((option) => option.mine).map((option) => option.id)
  const most = Math.max(1, ...poll.options.map((option) => option.votes.length))

  const toggle = (id: string) => {
    const next = chosen.includes(id) ? chosen.filter((item) => item !== id) : poll.multiple ? [...chosen, id] : [id]
    vote.mutate({ messageId: message.id, optionIds: next }, { onError: showError('Nie udało się zagłosować') })
  }

  return (
    <View style={{ width: 264, maxWidth: '100%' }}>
      <Text style={[styles.question, { color: c.text }]}>{message.body}</Text>
      <Text style={{ color: c.meta, fontSize: 12.5 }}>
        {poll.multiple ? 'Możesz wybrać kilka odpowiedzi' : 'Wybierz jedną odpowiedź'}
      </Text>
      <View style={{ marginTop: 6 }}>
        {poll.options.map((option) => {
          const mine = chosen.includes(option.id)
          return (
            <Pressable
              key={option.id}
              onPress={() => toggle(option.id)}
              onLongPress={onLongPress}
              delayLongPress={350}
              accessibilityRole={poll.multiple ? 'checkbox' : 'radio'}
              accessibilityState={{ checked: mine }}
              accessibilityLabel={`${option.label}, głosów: ${option.votes.length}`}
              style={({ pressed }) => [styles.option, { opacity: pressed ? 0.7 : 1 }]}
            >
              <View
                style={[
                  styles.box,
                  { borderRadius: poll.multiple ? 5 : 11, borderColor: mine ? c.accent : c.meta },
                  mine ? { backgroundColor: c.accent } : null,
                ]}
              >
                {mine ? <CheckIcon color={c.accentText} size={14} strokeWidth={3} /> : null}
              </View>
              <View style={{ flex: 1 }}>
                <View style={styles.optionTop}>
                  <Text style={{ flex: 1, color: c.text, fontSize: 15, lineHeight: 20 }}>{option.label}</Text>
                  <View style={{ flexDirection: 'row' }}>
                    {option.votes.slice(0, 3).map((person, index) => (
                      <View key={person.id} style={index > 0 ? { marginLeft: -6 } : null}>
                        <Avatar name={person.name} size={18} url={person.avatarUrl} />
                      </View>
                    ))}
                  </View>
                  <Text style={[styles.count, { color: c.text }]}>{option.votes.length}</Text>
                </View>
                <View style={[styles.track, { backgroundColor: c.insetOut }]}>
                  <View
                    style={{
                      height: '100%',
                      borderRadius: 3,
                      backgroundColor: c.accent,
                      width: `${(option.votes.length / most) * 100}%`,
                    }}
                  />
                </View>
              </View>
            </Pressable>
          )
        })}
      </View>
      <Pressable
        disabled={poll.voters === 0}
        onPress={onShowVotes}
        accessibilityRole="button"
        style={({ pressed }) => [styles.votes, { borderTopColor: c.insetOut, opacity: pressed ? 0.6 : 1 }]}
      >
        <Text style={{ color: poll.voters === 0 ? c.meta : c.accent, fontWeight: '600', fontSize: 14 }}>
          {poll.voters === 0
            ? 'Nikt jeszcze nie głosował'
            : `Pokaż głosy (${counted(poll.voters, 'osoba', 'osoby', 'osób')})`}
        </Text>
      </Pressable>
    </View>
  )
}

/** Kto na co zagłosował. */
export function PollVotesSheet({ message, onClose }: { message: ChatMessage | null; onClose: () => void }) {
  const t = useTheme()
  const poll = message?.poll
  return (
    <SheetFrame visible={!!poll} onClose={onClose}>
      {message && poll ? (
        <View style={{ padding: 18, gap: 16 }}>
          <View>
            <Text style={{ color: t.text, fontSize: 17, fontWeight: '700' }}>{message.body}</Text>
            <Text style={{ color: t.mutedText, fontSize: 13, marginTop: 2 }}>
              Głosowało: {counted(poll.voters, 'osoba', 'osoby', 'osób')}
            </Text>
          </View>
          {poll.options.map((option) => (
            <View key={option.id} style={{ gap: 8 }}>
              <View style={[styles.votesHead, { borderBottomColor: t.border }]}>
                <Text style={{ flex: 1, color: t.text, fontSize: 15, fontWeight: '600' }}>{option.label}</Text>
                <Text style={{ color: t.mutedText, fontVariant: ['tabular-nums'] }}>{option.votes.length}</Text>
              </View>
              {option.votes.map((person) => (
                <View key={person.id} style={{ flexDirection: 'row', alignItems: 'center', gap: 10 }}>
                  <Avatar name={person.name} size={30} url={person.avatarUrl} />
                  <Text numberOfLines={1} style={{ flex: 1, color: t.text, fontSize: 15 }}>
                    {person.name}
                  </Text>
                </View>
              ))}
              {option.votes.length === 0 ? <Text style={{ color: t.mutedText, fontSize: 14 }}>Brak głosów</Text> : null}
            </View>
          ))}
        </View>
      ) : null}
    </SheetFrame>
  )
}

const styles = StyleSheet.create({
  question: { fontSize: 15.5, lineHeight: 21, fontWeight: '700' },
  option: { flexDirection: 'row', alignItems: 'flex-start', gap: 10, paddingVertical: 7 },
  box: { width: 22, height: 22, borderWidth: 2, alignItems: 'center', justifyContent: 'center' },
  optionTop: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  count: { minWidth: 16, textAlign: 'right', fontSize: 13, fontVariant: ['tabular-nums'] },
  track: { height: 6, borderRadius: 3, overflow: 'hidden', marginTop: 5 },
  votes: { borderTopWidth: 1, alignItems: 'center', paddingVertical: 10, marginTop: 6 },
  votesHead: {
    flexDirection: 'row',
    alignItems: 'baseline',
    gap: 12,
    borderBottomWidth: StyleSheet.hairlineWidth,
    paddingBottom: 6,
  },
})
