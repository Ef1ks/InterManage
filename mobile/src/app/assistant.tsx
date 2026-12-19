import { useQueryClient } from '@tanstack/react-query'
import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { Stack } from 'expo-router'
import { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  ActivityIndicator,
  Alert,
  FlatList,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { AnswerText, ArticleFacts, CheckedData } from '@/components/assistant-answer'
import { AnswerTable, ReportCard } from '@/components/assistant-data'
import {
  CodeProposals,
  NewArticleProposals,
  PluProposals,
  ProposalProvider,
  type ProposalContext,
} from '@/components/assistant-proposals'
import { FullSheet } from '@/components/FullSheet'
import { MessageIcon, PlusIcon, SendIcon, TrashIcon } from '@/components/icons'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { PhotoViewer } from '@/components/PhotoViewer'
import { Button, ErrorText, Loading, Muted } from '@/components/ui'
import { ApiError, imageSource } from '@/lib/api'
import {
  assistantPhotoPath,
  conversationKey,
  MAX_PHOTOS,
  MAX_QUESTION,
  useAskAssistant,
  useAssistantConversation,
  useAssistantStatus,
  useConversationActions,
  type AssistantConversationSummary,
  type AssistantMessage,
} from '@/lib/assistant'
import { useAuth } from '@/lib/auth'
import { pickImages, type PickedImage } from '@/lib/chat-images'
import { date } from '@/lib/format'
import { useTheme } from '@/lib/theme'

const EXAMPLES = [
  'Ile kupiliśmy mleka Łaciate w tym miesiącu i po jakiej cenie?',
  'Jaka była marża nabiału w poprzednim tygodniu?',
  'Które artykuły z pieczywa sprzedały się najlepiej w ostatnich 7 dniach?',
]
const UNDO_MS = 6000

const errorText = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

type ViewedPhoto = { uri: string; headers?: Record<string, string> }
type Undo = { label: string; action: () => Promise<unknown> }

/**
 * Asystent AI w telefonie: ta sama rozmowa co w przeglądarce (pytania, zdjęcia towaru, karty artykułów i propozycje
 * do zatwierdzenia). Rozmowy są prywatne i widać je w obu miejscach.
 */
export default function AssistantScreen() {
  const { store } = useAuth()
  // Zmiana sklepu zaczyna od nowa: rozmowa należy do sklepu.
  return store ? <AssistantChat key={store.id} storeId={store.id} /> : <Loading />
}

function AssistantChat({ storeId }: { storeId: string }) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const queryClient = useQueryClient()
  const { me, canSeeArticles } = useAuth()
  const [conversationId, setConversationId] = useState<string | null>(null)
  const [listOpen, setListOpen] = useState(false)
  const [text, setText] = useState('')
  const [photos, setPhotos] = useState<PickedImage[]>([])
  const [picking, setPicking] = useState(false)
  // Pytanie widać od razu, zanim przyjdzie odpowiedź.
  const [pending, setPending] = useState<{ text: string; photos: PickedImage[] } | null>(null)
  const [viewed, setViewed] = useState<ViewedPhoto | null>(null)
  const [busy, setBusy] = useState<string | null>(null)
  const [undo, setUndo] = useState<Undo | null>(null)
  const undoTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  useEffect(() => () => clearTimeout(undoTimer.current), [])

  const status = useAssistantStatus(storeId)
  const conversation = useAssistantConversation(storeId, conversationId)
  const { mutate: askMutate, isPending: asking } = useAskAssistant(storeId)
  const configured = status.data?.configured ?? true
  const canEdit = !!me && (me.owner || me.permissions.DATA_ENTRY === 'EDIT')

  const refresh = useCallback(() => {
    if (conversationId) void queryClient.invalidateQueries({ queryKey: conversationKey(storeId, conversationId) })
  }, [queryClient, storeId, conversationId])

  const run = useCallback<ProposalContext['run']>(
    async (key, action, undoAction) => {
      setBusy(key)
      try {
        await action()
        void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined)
        clearTimeout(undoTimer.current)
        setUndo(undoAction ?? null)
        if (undoAction) undoTimer.current = setTimeout(() => setUndo(null), UNDO_MS)
      } catch (error) {
        Alert.alert('Nie udało się', errorText(error, 'Spróbuj ponownie.'))
      } finally {
        setBusy(null)
        refresh()
      }
    },
    [refresh],
  )
  const proposals = useMemo<ProposalContext>(
    () => ({ storeId, canEdit, busy, run, refresh }),
    [storeId, canEdit, busy, run, refresh],
  )

  // Odwrócona lista: od najnowszej wiadomości.
  const messages = conversation.data?.messages
  const rows = useMemo(() => [...(messages ?? [])].reverse(), [messages])

  const send = (question: string) => {
    const trimmed = question.trim()
    if ((!trimmed && photos.length === 0) || asking || picking || !configured) return
    const sent = photos
    setPending({ text: trimmed, photos: sent })
    setText('')
    setPhotos([])
    askMutate(
      { question: trimmed, conversationId, photos: sent },
      {
        onSuccess: (reply) => {
          setPending(null)
          setConversationId(reply.conversation.id)
        },
        onError: (error) => {
          setPending(null)
          // To, co osoba dopisała w trakcie, zostaje; pytanie wraca przed tym.
          setText((current) => [trimmed, current].filter(Boolean).join('\n'))
          setPhotos((current) => [...sent, ...current].slice(0, MAX_PHOTOS))
          Alert.alert('Asystent nie odpowiedział', errorText(error, 'Spróbuj ponownie.'))
        },
      },
    )
  }

  const addPhotos = async (source: 'camera' | 'library') => {
    setPicking(true)
    try {
      const picked = await pickImages(source, MAX_PHOTOS - photos.length)
      if (picked === null) {
        Alert.alert('Brak zgody', 'Zezwól aplikacji na zdjęcia albo aparat w ustawieniach telefonu.')
        return
      }
      setPhotos((current) => [...current, ...picked].slice(0, MAX_PHOTOS))
    } catch {
      Alert.alert('Nie udało się dodać zdjęcia')
    } finally {
      setPicking(false)
    }
  }
  const choosePhotos = () =>
    Alert.alert('Zdjęcie produktu', undefined, [
      { text: 'Zrób zdjęcie', onPress: () => void addPhotos('camera') },
      { text: 'Wybierz z galerii', onPress: () => void addPhotos('library') },
      { text: 'Anuluj', style: 'cancel' },
    ])

  const openConversation = (id: string | null) => {
    setListOpen(false)
    setUndo(null)
    setConversationId(id)
  }

  const canSend = configured && !asking && !picking && (text.trim().length > 0 || photos.length > 0)
  const empty = rows.length === 0 && !pending

  return (
    <KeyboardScreen>
      <Stack.Screen
        options={{
          title: 'Asystent AI',
          headerRight: () => (
            <View style={{ flexDirection: 'row', gap: 18 }}>
              {/* W trakcie odpowiedzi zmiana rozmowy zgubiłaby pytanie. */}
              <HeaderButton label="Rozmowy" disabled={asking} onPress={() => setListOpen(true)}>
                <MessageIcon color={t.text} size={22} />
              </HeaderButton>
              <HeaderButton label="Nowa rozmowa" disabled={asking} onPress={() => openConversation(null)}>
                <PlusIcon color={t.text} size={24} />
              </HeaderButton>
            </View>
          ),
        }}
      />
      <ProposalProvider value={proposals}>
        {conversationId && conversation.isPending ? (
          <View style={{ flex: 1 }}>
            <Loading />
          </View>
        ) : conversationId && conversation.isError && rows.length === 0 ? (
          <View style={{ flex: 1, padding: 20, gap: 12 }}>
            <ErrorText>{errorText(conversation.error, 'Nie udało się wczytać rozmowy.')}</ErrorText>
            <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void conversation.refetch()} />
          </View>
        ) : empty ? (
          <EmptyState configured={configured} lastSaleDate={status.data?.lastSaleDate ?? null} onPick={send} />
        ) : (
          <FlatList
            style={{ flex: 1 }}
            inverted
            data={rows}
            keyExtractor={(item) => item.id}
            renderItem={({ item }) => (
              <MessageRow storeId={storeId} message={item} canOpen={canSeeArticles} onPhoto={setViewed} />
            )}
            // Odwrócona lista: nagłówek stoi na samym dole, pod najnowszą wiadomością.
            ListHeaderComponent={
              pending ? (
                <View style={{ gap: 14, paddingTop: 20 }}>
                  <Question text={pending.text} photos={pending.photos} onPhoto={setViewed} />
                  <View style={styles.thinking} accessibilityLiveRegion="polite">
                    <ActivityIndicator size="small" color={t.mutedText} />
                    <Muted style={{ fontSize: 14 }}>
                      {pending.photos.length > 0
                        ? 'Odczytuję zdjęcie i sprawdzam kartotekę…'
                        : 'Sprawdzam dane sklepu…'}
                    </Muted>
                  </View>
                </View>
              ) : undefined
            }
            contentContainerStyle={{ paddingHorizontal: 16, paddingVertical: 16 }}
            keyboardDismissMode="interactive"
            keyboardShouldPersistTaps="handled"
          />
        )}
      </ProposalProvider>

      {undo ? (
        <View style={[styles.undo, { backgroundColor: t.text }]} accessibilityLiveRegion="polite">
          <Text style={{ color: t.background, flex: 1, fontSize: 14 }}>{undo.label}</Text>
          <Pressable
            onPress={() => {
              setUndo(null)
              void run('przywroc', undo.action)
            }}
            accessibilityRole="button"
            hitSlop={12}
          >
            <Text style={{ color: t.background, fontSize: 14, fontWeight: '700' }}>Przywróć</Text>
          </Pressable>
        </View>
      ) : null}

      {photos.length > 0 ? (
        <ScrollView horizontal style={{ flexGrow: 0 }} contentContainerStyle={styles.photos}>
          {photos.map((photo, index) => (
            <View key={photo.uri}>
              <Image source={{ uri: photo.uri }} style={[styles.photo, { backgroundColor: t.muted }]} />
              <Pressable
                onPress={() => setPhotos((current) => current.filter((item) => item.uri !== photo.uri))}
                accessibilityRole="button"
                accessibilityLabel={`Usuń zdjęcie ${index + 1}`}
                hitSlop={10}
                style={[styles.removePhoto, { backgroundColor: t.text }]}
              >
                <Text style={{ color: t.background, fontWeight: '700', fontSize: 14, lineHeight: 16 }}>×</Text>
              </Pressable>
            </View>
          ))}
        </ScrollView>
      ) : null}
      <View style={[styles.composer, { paddingBottom: Math.max(insets.bottom, 8) }]}>
        <Pressable
          onPress={choosePhotos}
          disabled={!configured || picking || photos.length >= MAX_PHOTOS}
          accessibilityRole="button"
          accessibilityLabel="Dodaj zdjęcie produktu"
          hitSlop={6}
          style={({ pressed }) => [
            styles.round,
            { backgroundColor: t.muted, opacity: photos.length >= MAX_PHOTOS ? 0.4 : pressed ? 0.7 : 1 },
          ]}
        >
          {picking ? <ActivityIndicator color={t.text} /> : <PlusIcon color={t.text} size={22} />}
        </Pressable>
        <TextInput
          value={text}
          onChangeText={setText}
          editable={configured}
          placeholder="Zapytaj o dane albo opisz produkt"
          placeholderTextColor={t.mutedText}
          accessibilityLabel="Pytanie do asystenta"
          multiline
          maxLength={MAX_QUESTION}
          style={[styles.input, { backgroundColor: t.card, borderColor: t.border, color: t.text }]}
        />
        <Pressable
          onPress={() => send(text)}
          disabled={!canSend}
          accessibilityRole="button"
          accessibilityLabel="Wyślij pytanie"
          hitSlop={4}
          style={({ pressed }) => [
            styles.round,
            { backgroundColor: t.primary, opacity: !canSend && !asking ? 0.4 : pressed ? 0.8 : 1 },
          ]}
        >
          {asking ? <ActivityIndicator color={t.primaryText} /> : <SendIcon color={t.primaryText} size={20} />}
        </Pressable>
      </View>

      <PhotoViewer source={viewed} title="Zdjęcie do pytania" onClose={() => setViewed(null)} />
      <FullSheet visible={listOpen} title="Rozmowy" onClose={() => setListOpen(false)}>
        <ConversationList
          storeId={storeId}
          conversations={status.data?.conversations}
          selected={conversationId}
          onSelect={openConversation}
          onRemoved={(id) => {
            if (id === conversationId) setConversationId(null)
          }}
        />
      </FullSheet>
    </KeyboardScreen>
  )
}

function HeaderButton({
  label,
  disabled,
  onPress,
  children,
}: {
  label: string
  disabled: boolean
  onPress: () => void
  children: React.ReactNode
}) {
  return (
    <Pressable
      onPress={onPress}
      disabled={disabled}
      accessibilityRole="button"
      accessibilityLabel={label}
      hitSlop={10}
      style={({ pressed }) => ({ padding: 2, opacity: disabled ? 0.4 : pressed ? 0.6 : 1 })}
    >
      {children}
    </Pressable>
  )
}

const MessageRow = memo(function MessageRow({
  storeId,
  message,
  canOpen,
  onPhoto,
}: {
  storeId: string
  message: AssistantMessage
  canOpen: boolean
  onPhoto: (photo: ViewedPhoto) => void
}) {
  if (message.role === 'USER') {
    return (
      <View style={{ paddingTop: 20 }}>
        <Question
          text={message.content}
          photos={message.photos.map((id) => imageSource(assistantPhotoPath(storeId, id)))}
          onPhoto={onPhoto}
        />
      </View>
    )
  }
  return (
    <View style={{ paddingTop: 14, gap: 12 }}>
      <AnswerText text={message.content} />
      {message.reports?.map((report) => (
        <ReportCard key={report.path} report={report} storeId={storeId} />
      ))}
      {message.tables?.map((table) => (
        <AnswerTable key={table.title} table={table} canOpen={canOpen} />
      ))}
      {message.codeProposals.length > 0 ? <CodeProposals proposals={message.codeProposals} /> : null}
      {message.articleProposals.length > 0 ? <NewArticleProposals proposals={message.articleProposals} /> : null}
      {message.pluProposals.length > 0 ? <PluProposals proposals={message.pluProposals} /> : null}
      {message.articles.map((article) => (
        <ArticleFacts key={`${article.store?.number ?? ''}-${article.itm8}`} article={article} canOpen={canOpen} />
      ))}
      <CheckedData calls={message.toolCalls} />
    </View>
  )
})

function Question({
  text,
  photos,
  onPhoto,
}: {
  text: string
  photos: ViewedPhoto[]
  onPhoto: (photo: ViewedPhoto) => void
}) {
  const t = useTheme()
  return (
    <View style={styles.question}>
      {photos.length > 0 ? (
        <View style={styles.questionPhotos}>
          {photos.map((photo, index) => (
            <Pressable
              key={photo.uri}
              onPress={() => onPhoto({ uri: photo.uri, headers: photo.headers })}
              accessibilityRole="imagebutton"
              accessibilityLabel={`Powiększ zdjęcie ${index + 1}`}
            >
              <Image source={photo} style={[styles.questionPhoto, { backgroundColor: t.muted }]} contentFit="cover" />
            </Pressable>
          ))}
        </View>
      ) : null}
      {text ? (
        <View style={[styles.bubble, { backgroundColor: t.primary }]}>
          <Text selectable style={{ color: t.primaryText, fontSize: 15, lineHeight: 21 }}>
            {text}
          </Text>
        </View>
      ) : null}
    </View>
  )
}

function EmptyState({
  configured,
  lastSaleDate,
  onPick,
}: {
  configured: boolean
  lastSaleDate: string | null
  onPick: (question: string) => void
}) {
  const t = useTheme()
  return (
    <ScrollView
      style={{ flex: 1 }}
      contentContainerStyle={{ flexGrow: 1, justifyContent: 'center', padding: 20, gap: 18 }}
      keyboardShouldPersistTaps="handled"
    >
      <View style={{ gap: 8 }}>
        <Text style={{ color: t.text, fontSize: 22, fontWeight: '700' }}>O co chcesz zapytać?</Text>
        <Muted style={{ fontSize: 15, lineHeight: 21 }}>
          Asystent sprawdza sprzedaż, zakupy i marżę w danych sklepu. Towar znajdzie też po zdjęciu, nazwie albo kodzie,
          a kod, który się nie czyta, pomoże dopiąć do artykułu.
          {lastSaleDate ? ` Sprzedaż jest wgrana do ${date(lastSaleDate)}.` : ''}
        </Muted>
      </View>
      {configured ? (
        EXAMPLES.map((example) => (
          <Pressable
            key={example}
            onPress={() => onPick(example)}
            accessibilityRole="button"
            style={({ pressed }) => [
              styles.example,
              { backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
            ]}
          >
            <Text style={{ color: t.text, fontSize: 15, lineHeight: 21 }}>{example}</Text>
          </Pressable>
        ))
      ) : (
        <ErrorText>Asystent nie jest jeszcze skonfigurowany na serwerze.</ErrorText>
      )}
    </ScrollView>
  )
}

/** Godzina dziś, wcześniej dzień; czas z serwera jest w UTC, więc liczy go telefon. */
function when(iso: string) {
  const value = new Date(iso)
  const two = (part: number) => String(part).padStart(2, '0')
  return value.toDateString() === new Date().toDateString()
    ? `${two(value.getHours())}:${two(value.getMinutes())}`
    : `${two(value.getDate())}.${two(value.getMonth() + 1)}.${value.getFullYear()}`
}

function ConversationList({
  storeId,
  conversations,
  selected,
  onSelect,
  onRemoved,
}: {
  storeId: string
  conversations: AssistantConversationSummary[] | undefined
  selected: string | null
  onSelect: (id: string) => void
  onRemoved: (id: string) => void
}) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { remove, restore } = useConversationActions(storeId)
  const [removed, setRemoved] = useState<string | null>(null)
  const fail = (error: Error) => Alert.alert('Nie udało się', errorText(error, 'Spróbuj ponownie.'))

  return (
    <View style={{ flex: 1 }}>
      <FlatList
        data={conversations}
        keyExtractor={(item) => item.id}
        renderItem={({ item }) => (
          <View style={[styles.conversation, { borderColor: t.border }]}>
            <Pressable
              onPress={() => onSelect(item.id)}
              accessibilityRole="button"
              accessibilityState={{ selected: item.id === selected }}
              style={({ pressed }) => ({ flex: 1, gap: 2, paddingVertical: 12, opacity: pressed ? 0.6 : 1 })}
            >
              <Text
                numberOfLines={2}
                style={{ color: t.text, fontSize: 15, fontWeight: item.id === selected ? '700' : '500' }}
              >
                {item.title}
              </Text>
              <Muted>{when(item.updatedAt)}</Muted>
            </Pressable>
            <Pressable
              onPress={() =>
                remove.mutate(item.id, {
                  onSuccess: () => {
                    setRemoved(item.id)
                    onRemoved(item.id)
                  },
                  onError: fail,
                })
              }
              disabled={remove.isPending}
              accessibilityRole="button"
              accessibilityLabel={`Usuń rozmowę: ${item.title}`}
              style={({ pressed }) => [styles.removeConversation, { opacity: pressed ? 0.5 : 1 }]}
            >
              <TrashIcon color={t.mutedText} size={20} />
            </Pressable>
          </View>
        )}
        ListEmptyComponent={
          conversations ? (
            <Muted style={{ fontSize: 15, paddingTop: 16 }}>Tu pojawią się Twoje rozmowy.</Muted>
          ) : (
            <Loading />
          )
        }
        contentContainerStyle={{ paddingHorizontal: 20, paddingBottom: insets.bottom + 80 }}
      />
      {removed ? (
        <View style={[styles.undo, { backgroundColor: t.text, marginBottom: insets.bottom + 12 }]}>
          <Text style={{ color: t.background, flex: 1, fontSize: 14 }}>Usunięto rozmowę</Text>
          <Pressable
            onPress={() => restore.mutate(removed, { onSuccess: () => setRemoved(null), onError: fail })}
            disabled={restore.isPending}
            accessibilityRole="button"
            hitSlop={12}
          >
            <Text style={{ color: t.background, fontSize: 14, fontWeight: '700' }}>Przywróć</Text>
          </Pressable>
        </View>
      ) : null}
    </View>
  )
}

const styles = StyleSheet.create({
  thinking: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  question: { alignSelf: 'flex-end', alignItems: 'flex-end', maxWidth: '85%', gap: 8 },
  questionPhotos: { flexDirection: 'row', flexWrap: 'wrap', justifyContent: 'flex-end', gap: 8 },
  questionPhoto: { width: 110, height: 140, borderRadius: 14 },
  bubble: { borderRadius: 18, borderBottomRightRadius: 6, paddingHorizontal: 14, paddingVertical: 10 },
  example: { borderRadius: 14, borderWidth: StyleSheet.hairlineWidth, paddingHorizontal: 16, paddingVertical: 14 },
  undo: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    marginHorizontal: 12,
    marginTop: 8,
    paddingHorizontal: 16,
    paddingVertical: 14,
    borderRadius: 14,
  },
  photos: { gap: 10, paddingHorizontal: 14, paddingTop: 10 },
  photo: { width: 68, height: 68, borderRadius: 12 },
  removePhoto: {
    position: 'absolute',
    top: -6,
    right: -6,
    width: 22,
    height: 22,
    borderRadius: 11,
    alignItems: 'center',
    justifyContent: 'center',
  },
  composer: { flexDirection: 'row', alignItems: 'flex-end', gap: 8, paddingHorizontal: 10, paddingTop: 8 },
  input: {
    flex: 1,
    minHeight: 44,
    maxHeight: 140,
    borderRadius: 22,
    borderWidth: 1,
    paddingHorizontal: 16,
    paddingTop: 11,
    paddingBottom: 11,
    fontSize: 15,
  },
  round: { width: 44, height: 44, borderRadius: 22, alignItems: 'center', justifyContent: 'center' },
  conversation: { flexDirection: 'row', alignItems: 'center', gap: 8, borderBottomWidth: StyleSheet.hairlineWidth },
  removeConversation: { width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },
})
