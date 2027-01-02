import { router, useLocalSearchParams } from 'expo-router'
import { useState } from 'react'
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, Switch, Text, TextInput, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { KeyboardScreen } from '@/components/KeyboardScreen'
import { ApiError } from '@/lib/api'
import { useChatActions } from '@/lib/chat'
import { newClientId } from '@/lib/chat-outbox'
import { useChatColors } from '@/lib/chat-themes'
import { useTheme } from '@/lib/theme'

const MAX_OPTIONS = 12

/** Nowa ankieta w rozmowie `id`; pole na kolejną odpowiedź dochodzi samo, gdy wszystkie są wypełnione. */
export default function ChatPollScreen() {
  const { id } = useLocalSearchParams<{ id: string }>()
  const t = useTheme()
  const c = useChatColors()
  const insets = useSafeAreaInsets()
  const { createPoll } = useChatActions()
  const [question, setQuestion] = useState('')
  const [options, setOptions] = useState(['', ''])
  const [multiple, setMultiple] = useState(true)
  const [error, setError] = useState<string | null>(null)
  // Ten sam identyfikator przy ponowieniu: serwer nie doda ankiety drugi raz.
  const [clientId] = useState(newClientId)

  const change = (index: number, value: string) => {
    setError(null)
    setOptions((current) => {
      const next = current.map((option, position) => (position === index ? value : option))
      return next.every((option) => option.trim()) && next.length < MAX_OPTIONS ? [...next, ''] : next
    })
  }

  const send = () => {
    const filled = options.map((option) => option.trim()).filter(Boolean)
    if (!question.trim()) return setError('Wpisz pytanie')
    if (filled.length < 2) return setError('Wpisz co najmniej dwie odpowiedzi')
    setError(null)
    createPoll.mutate(
      { conversationId: id, question: question.trim(), options: filled, multiple, clientId },
      {
        onSuccess: () => router.back(),
        onError: (caught) => setError(caught instanceof ApiError ? caught.message : 'Nie udało się wysłać ankiety'),
      },
    )
  }

  const field = [styles.input, { color: t.text, backgroundColor: t.card, borderColor: t.border }]
  return (
    <KeyboardScreen>
      <ScrollView
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={{ padding: 16, gap: 10, paddingBottom: insets.bottom + 24 }}
      >
        <Text style={[styles.label, { color: t.text }]}>Pytanie</Text>
        <TextInput
          autoFocus
          value={question}
          onChangeText={(value) => {
            setError(null)
            setQuestion(value)
          }}
          placeholder="Zadaj pytanie"
          placeholderTextColor={t.mutedText}
          accessibilityLabel="Pytanie"
          maxLength={300}
          multiline
          style={field}
        />
        <Text style={[styles.label, { color: t.text, marginTop: 10 }]}>Odpowiedzi</Text>
        {options.map((option, index) => (
          <TextInput
            key={index}
            value={option}
            onChangeText={(value) => change(index, value)}
            placeholder="Dodaj odpowiedź"
            placeholderTextColor={t.mutedText}
            accessibilityLabel={`Odpowiedź ${index + 1}`}
            maxLength={100}
            style={field}
          />
        ))}
        <View style={styles.switch}>
          <Text style={{ flex: 1, color: t.text, fontSize: 15.5 }}>Można wybrać kilka odpowiedzi</Text>
          <Switch
            value={multiple}
            onValueChange={setMultiple}
            accessibilityLabel="Można wybrać kilka odpowiedzi"
            trackColor={{ true: c.accent, false: t.barMuted }}
            thumbColor={multiple ? c.accentText : '#ffffff'}
          />
        </View>
        {error ? (
          <Text accessibilityLiveRegion="polite" style={{ color: t.danger, fontSize: 14 }}>
            {error}
          </Text>
        ) : null}
        <Pressable
          onPress={send}
          disabled={createPoll.isPending}
          accessibilityRole="button"
          style={({ pressed }) => [
            styles.send,
            { backgroundColor: c.accent },
            pressed ? { transform: [{ scale: 0.98 }] } : null,
          ]}
        >
          {createPoll.isPending ? (
            <ActivityIndicator color={c.accentText} />
          ) : (
            <Text style={{ color: c.accentText, fontSize: 16, fontWeight: '700' }}>Wyślij ankietę</Text>
          )}
        </Pressable>
      </ScrollView>
    </KeyboardScreen>
  )
}

const styles = StyleSheet.create({
  label: { fontSize: 14, fontWeight: '600' },
  input: {
    borderWidth: 1,
    borderRadius: 12,
    paddingHorizontal: 14,
    paddingVertical: 12,
    fontSize: 16,
    minHeight: 48,
  },
  switch: { flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 48, marginTop: 6 },
  send: { minHeight: 50, borderRadius: 14, alignItems: 'center', justifyContent: 'center', marginTop: 6 },
})
