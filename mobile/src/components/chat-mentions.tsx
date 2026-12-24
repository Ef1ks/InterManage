import { useMemo, useState, type ReactNode } from 'react'
import { Pressable, ScrollView, Text, View } from 'react-native'

import { Avatar } from '@/components/Avatar'
import { UsersIcon } from '@/components/icons'
import type { Theme } from '@/lib/theme'
import type { ChatMention, ChatMentionDepartment, ChatPerson } from '@/lib/types'

/*
 * Oznaczenia w czacie jak w przeglądarce (features/chat/mentions.tsx): po „@” lista pasujących osób, działów
 * i „wszyscy”, dotknięcie wstawia `@nazwa `, a przy wysyłce idą tokeny tych, które dalej stoją w treści.
 */

export type MentionOption = {
  token: string
  label: string
  kind: ChatMention['kind']
  hint: string
  avatarUrl?: string | null
}

const MAX_OPTIONS = 8
/** „@” i to, co po nim wpisano do kursora (bez spacji). */
const QUERY = /(^|\s)@([^\s@]{0,40})$/

const normalize = (text: string) =>
  text.normalize('NFD').replace(/\p{M}/gu, '').replace(/ł/g, 'l').replace(/Ł/g, 'L').toLowerCase()

function matches(label: string, query: string) {
  if (!query) return true
  const wanted = normalize(query)
  return normalize(label)
    .split(/\s+/)
    .some((word) => word.startsWith(wanted))
}

export function mentionOptions(
  members: ChatPerson[],
  departments: ChatMentionDepartment[],
  canMentionAll: boolean,
  meId: string,
): MentionOption[] {
  return [
    ...(canMentionAll ? [{ token: 'all', label: 'wszyscy', kind: 'ALL' as const, hint: 'cała rozmowa' }] : []),
    ...departments.map((department) => ({
      token: `department:${department.id}`,
      label: department.name,
      kind: 'DEPARTMENT' as const,
      hint: `dział · ${department.memberCount} ${department.memberCount === 1 ? 'osoba' : 'osób'}`,
    })),
    ...members
      .filter((member) => member.id !== meId)
      .map((member) => ({
        token: `user:${member.id}`,
        label: member.name,
        kind: 'USER' as const,
        hint: '',
        avatarUrl: member.avatarUrl,
      })),
  ]
}

/** Stan wyboru oznaczenia dla pola wiadomości: tekst (na start szkic albo zmieniana treść), kursor i wybrane tokeny. */
export function useMentions(options: MentionOption[], initial = '') {
  const [text, setText] = useState(initial)
  const [caret, setCaret] = useState(initial.length)
  const [picked, setPicked] = useState<Map<string, string>>(new Map())
  const [closedAt, setClosedAt] = useState<number | null>(null)

  const query = useMemo(() => {
    const match = QUERY.exec(text.slice(0, caret))
    if (!match) return null
    return { text: match[2], start: caret - match[2].length - 1 }
  }, [text, caret])

  const found =
    query && closedAt !== query.start
      ? options.filter((option) => matches(option.label, query.text)).slice(0, MAX_OPTIONS)
      : []

  const change = (value: string) => {
    setText(value)
    // Zanim przyjdzie zmiana zaznaczenia, kursor jest na końcu wpisanego fragmentu.
    if (value.length >= text.length) setCaret((current) => current + (value.length - text.length))
    setClosedAt(null)
  }

  /** Wstawia `@nazwa ` w miejsce wpisanego „@…” i zwraca nową pozycję kursora. */
  const choose = (option: MentionOption) => {
    if (!query) return caret
    const inserted = `@${option.label} `
    const next = text.slice(0, query.start) + inserted + text.slice(caret)
    setText(next)
    setPicked((current) => new Map(current).set(option.token, option.label))
    const position = query.start + inserted.length
    setCaret(position)
    return position
  }

  const tokens = (body: string) => [...picked].filter(([, label]) => body.includes(`@${label}`)).map(([token]) => token)

  const reset = () => {
    setText('')
    setCaret(0)
    setPicked(new Map())
  }

  return {
    text,
    change,
    setCaret,
    found,
    choose,
    close: () => setClosedAt(query?.start ?? null),
    tokens,
    reset,
  }
}

/** Lista nad polem wiadomości. */
export function MentionList({
  options,
  theme: t,
  onChoose,
}: {
  options: MentionOption[]
  theme: Theme
  onChoose: (option: MentionOption) => void
}) {
  if (options.length === 0) return null
  return (
    <View
      style={{
        marginHorizontal: 10,
        marginBottom: 6,
        maxHeight: 260,
        borderRadius: 14,
        backgroundColor: t.card,
        borderWidth: 1,
        borderColor: t.border,
        overflow: 'hidden',
        shadowColor: '#000',
        shadowOpacity: 0.12,
        shadowRadius: 12,
        shadowOffset: { width: 0, height: 4 },
        elevation: 6,
      }}
    >
      <ScrollView keyboardShouldPersistTaps="always">
        {options.map((option) => (
          <Pressable
            key={option.token}
            onPress={() => onChoose(option)}
            accessibilityRole="button"
            accessibilityLabel={`Oznacz ${option.label}`}
            style={({ pressed }) => ({
              flexDirection: 'row',
              alignItems: 'center',
              gap: 10,
              paddingHorizontal: 12,
              paddingVertical: 9,
              backgroundColor: pressed ? t.muted : 'transparent',
            })}
          >
            {option.kind === 'USER' ? (
              <Avatar name={option.label} size={30} url={option.avatarUrl} />
            ) : (
              <View
                style={{
                  width: 30,
                  height: 30,
                  borderRadius: 15,
                  alignItems: 'center',
                  justifyContent: 'center',
                  backgroundColor: option.kind === 'ALL' ? t.warnBg : t.infoBg,
                }}
              >
                {option.kind === 'ALL' ? (
                  <Text style={{ color: t.warnText, fontWeight: '700', fontSize: 15 }}>@</Text>
                ) : (
                  <UsersIcon size={16} color={t.infoText} />
                )}
              </View>
            )}
            <Text numberOfLines={1} style={{ flex: 1, color: t.text, fontSize: 15, fontWeight: '500' }}>
              {option.label}
            </Text>
            {option.hint ? <Text style={{ color: t.mutedText, fontSize: 12 }}>{option.hint}</Text> : null}
          </Pressable>
        ))}
      </ScrollView>
    </View>
  )
}

/** Treść z wyróżnionymi `@oznaczeniami` zapisanymi przy wiadomości. */
export function mentionParts(body: string, mentions: ChatMention[], render: (text: string, key: number) => ReactNode) {
  if (mentions.length === 0) return [body]
  const labels = [...new Set(mentions.map((mention) => mention.label))]
    .sort((a, b) => b.length - a.length)
    .map((label) => label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
  const pattern = new RegExp(`@(?:${labels.join('|')})`, 'g')
  const parts: ReactNode[] = []
  let last = 0
  for (const match of body.matchAll(pattern)) {
    const index = match.index ?? 0
    if (index > last) parts.push(body.slice(last, index))
    parts.push(render(match[0], index))
    last = index + match[0].length
  }
  if (last < body.length) parts.push(body.slice(last))
  return parts
}
