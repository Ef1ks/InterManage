import { useQueryClient } from '@tanstack/react-query'
import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { Stack } from 'expo-router'
import { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  ActivityIndicator,
  Alert,
  FlatList,
  Platform,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
  type TextInputInstance,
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
import { FileIcon, MessageIcon, PlusIcon, SendIcon, TrashIcon } from '@/components/icons'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { PhotoViewer } from '@/components/PhotoViewer'
import { TransferNoteCards, TransferProvider, type TransferContext } from '@/components/transfer-notes'
import { TransferNoteSheet } from '@/components/TransferNoteSheet'
import { Button, Card, ErrorText, Loading, Muted } from '@/components/ui'
import { ApiError, imageSource } from '@/lib/api'
import {
  assistantPhotoPath,
  choiceSettledByNote,
  conversationKey,
  MAX_FILES,
  MAX_QUESTION,
  useAskAssistant,
  useAssistantConversation,
  useAssistantStatus,
  useConversationActions,
  type AssistantConversationSummary,
  type AssistantFile,
  type AssistantMessage,
} from '@/lib/assistant'
import { useAuth } from '@/lib/auth'
import { PDF_TYPE, pickImages, pickPdfs } from '@/lib/chat-images'
import { date } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import { readCopies, writeCopies } from '@/lib/transfer-notes'

const EXAMPLES = [
  'Ile kupiliśmy mleka Łaciate w tym miesiącu i po jakiej cenie?',
  'Jaka była marża nabiału w poprzednim tygodniu?',
  'Które artykuły z pieczywa sprzedały się najlepiej w ostatnich 7 dniach?',
]
const UNDO_MS = 6000

const errorText = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

type ViewedPhoto = { uri: string; headers?: Record<string, string> }
const isPdf = (file: AssistantFile) => file.type === PDF_TYPE

type Undo = { label: string; action: () => Promise<unknown> }

/**
 * Asystent AI w telefonie: ta sama rozmowa co w przeglądarce (pytania, zdjęcia towaru, skany, karty artykułów,
 * propozycje do zatwierdzenia i MM do innego sklepu). Rozmowy są prywatne i widać je w obu miejscach.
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
  const [files, setFiles] = useState<AssistantFile[]>([])
  const [picking, setPicking] = useState(false)
  // Pytanie widać od razu, zanim przyjdzie odpowiedź.
  const [pending, setPending] = useState<{ text: string; files: AssistantFile[] } | null>(null)
  const [viewed, setViewed] = useState<ViewedPhoto | null>(null)
  const [busy, setBusy] = useState<string | null>(null)
  const [undo, setUndo] = useState<Undo | null>(null)
  // MM otwarta na całym ekranie: jej id albo lista do wycofania.
  const [openNote, setOpenNote] = useState<string | null>(null)
  // „Dopisz artykuły” przy MM: pole podpowiada, co wpisać.
  const [addingToNote, setAddingToNote] = useState(false)
  const [copies, setCopies] = useState(1)
  const input = useRef<TextInputInstance>(null)
  useEffect(() => {
    void readCopies().then(setCopies)
  }, [])
  const undoTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  useEffect(() => () => clearTimeout(undoTimer.current), [])

  const status = useAssistantStatus(storeId)
  const conversation = useAssistantConversation(storeId, conversationId)
  const { mutate: askMutate, isPending: asking } = useAskAssistant(storeId)
  const configured = status.data?.configured ?? true
  const canEdit = !!me && (me.owner || me.permissions.DATA_ENTRY === 'EDIT')
  // Jak w API MM: Wprowadzanie danych albo Zamówienie garmażu.
  const canEditNotes = canEdit || me?.permissions.DELI_ORDERS === 'EDIT'
  const canSeeNotes = !!me && (me.owner || !!me.permissions.DATA_ENTRY || !!me.permissions.DELI_ORDERS)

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

  const choiceSettled = useMemo(() => choiceSettledByNote(messages ?? []), [messages])

  const transfers = useMemo<TransferContext>(
    () => ({
      storeId,
      canEdit: canEditNotes,
      copies,
      setCopies: (value) => {
        setCopies(value)
        writeCopies(value)
      },
      // Późniejsza odpowiedź nadpisuje wcześniejszą.
      latest: new Map(
        (messages ?? []).flatMap((message) =>
          (message.transferNotes?.notes ?? []).map((note) => [note.id, message.id] as const),
        ),
      ),
      open: setOpenNote,
      addMore: () => {
        setAddingToNote(true)
        input.current?.focus()
      },
    }),
    [storeId, canEditNotes, copies, messages],
  )

  const send = (question: string) => {
    const trimmed = question.trim()
    if ((!trimmed && files.length === 0) || asking || picking || !configured) return
    const sent = files
    setPending({ text: trimmed, files: sent })
    setText('')
    setFiles([])
    setAddingToNote(false)
    askMutate(
      { question: trimmed, conversationId, files: sent },
      {
        onSuccess: (reply) => {
          setPending(null)
          setConversationId(reply.conversation.id)
        },
        onError: (error) => {
          setPending(null)
          // To, co osoba dopisała w trakcie, zostaje; pytanie wraca przed tym.
          setText((current) => [trimmed, current].filter(Boolean).join('\n'))
          setFiles((current) => [...sent, ...current].slice(0, MAX_FILES))
          Alert.alert('Asystent nie odpowiedział', errorText(error, 'Spróbuj ponownie.'))
        },
      },
    )
  }

  const addFiles = async (source: 'camera' | 'library' | 'pdf') => {
    setPicking(true)
    try {
      const limit = MAX_FILES - files.length
      const picked = source === 'pdf' ? await pickPdfs(limit) : await pickImages(source, limit)
      if (picked === null) {
        Alert.alert('Brak zgody', 'Zezwól aplikacji na zdjęcia albo aparat w ustawieniach telefonu.')
        return
      }
      setFiles((current) => [...current, ...picked].slice(0, MAX_FILES))
    } catch {
      Alert.alert('Nie udało się dodać pliku')
    } finally {
      setPicking(false)
    }
  }
  // Android mieści trzy przyciski, więc rezygnuje się tam dotknięciem obok albo „wstecz”.
  const chooseFiles = () =>
    Alert.alert(
      'Zdjęcie albo skan',
      undefined,
      [
        { text: 'Zrób zdjęcie', onPress: () => void addFiles('camera') },
        { text: 'Galeria', onPress: () => void addFiles('library') },
        { text: 'Skan PDF', onPress: () => void addFiles('pdf') },
        ...(Platform.OS === 'ios' ? [{ text: 'Anuluj', style: 'cancel' as const }] : []),
      ],
      { cancelable: true },
    )

  const openConversation = (id: string | null) => {
    setListOpen(false)
    setUndo(null)
    setAddingToNote(false)
    setConversationId(id)
  }

  const canSend = configured && !asking && !picking && (text.trim().length > 0 || files.length > 0)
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
        <TransferProvider value={transfers}>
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
                <MessageRow
                  storeId={storeId}
                  message={item}
                  canOpen={canSeeArticles}
                  canSeeNotes={canSeeNotes}
                  // Pytanie z odpowiedziami żyje do następnej wiadomości albo do utworzenia MM, której dotyczyło.
                  onAnswer={!pending && !choiceSettled && item.id === rows[0].id ? send : undefined}
                  onPhoto={setViewed}
                />
              )}
              // Odwrócona lista: nagłówek stoi na samym dole, pod najnowszą wiadomością.
              ListHeaderComponent={
                pending ? (
                  <View style={{ gap: 14, paddingTop: 20 }}>
                    <Question
                      text={pending.text}
                      photos={pending.files.filter((file) => !isPdf(file))}
                      documents={pending.files.filter(isPdf).length}
                      onPhoto={setViewed}
                    />
                    <View style={styles.thinking} accessibilityLiveRegion="polite">
                      <ActivityIndicator size="small" color={t.mutedText} />
                      <Muted style={{ fontSize: 14 }}>
                        {pending.files.length > 0 ? 'Odczytuję pliki i sprawdzam kartotekę…' : 'Sprawdzam dane sklepu…'}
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
          <TransferNoteSheet value={openNote} onClose={() => setOpenNote(null)} />
        </TransferProvider>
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

      {files.length > 0 ? (
        <ScrollView horizontal style={{ flexGrow: 0 }} contentContainerStyle={styles.photos}>
          {files.map((file, index) => (
            <View key={file.uri}>
              {isPdf(file) ? (
                <View style={[styles.photo, styles.pdf, { backgroundColor: t.muted }]}>
                  <FileIcon color={t.text} size={22} />
                  <Text numberOfLines={1} style={{ color: t.text, fontSize: 11 }}>
                    {file.name}
                  </Text>
                </View>
              ) : (
                <Image source={{ uri: file.uri }} style={[styles.photo, { backgroundColor: t.muted }]} />
              )}
              <Pressable
                onPress={() => setFiles((current) => current.filter((item) => item.uri !== file.uri))}
                accessibilityRole="button"
                accessibilityLabel={`Usuń plik ${index + 1}`}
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
          onPress={chooseFiles}
          disabled={!configured || picking || files.length >= MAX_FILES}
          accessibilityRole="button"
          accessibilityLabel="Dodaj zdjęcie albo skan"
          hitSlop={6}
          style={({ pressed }) => [
            styles.round,
            { backgroundColor: t.muted, opacity: files.length >= MAX_FILES ? 0.4 : pressed ? 0.7 : 1 },
          ]}
        >
          {picking ? <ActivityIndicator color={t.text} /> : <PlusIcon color={t.text} size={22} />}
        </Pressable>
        <TextInput
          ref={input}
          value={text}
          onChangeText={setText}
          editable={configured}
          placeholder={
            addingToNote ? 'EAN albo nazwa i ilość, każdy artykuł w nowym wierszu' : 'Zapytaj o dane albo opisz produkt'
          }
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
  canSeeNotes,
  onAnswer,
  onPhoto,
}: {
  storeId: string
  message: AssistantMessage
  canOpen: boolean
  canSeeNotes: boolean
  /** Odpowiedź na pytanie asystenta; brak = pytanie jest już za nami. */
  onAnswer?: (answer: string) => void
  onPhoto: (photo: ViewedPhoto) => void
}) {
  if (message.role === 'USER') {
    return (
      <View style={{ paddingTop: 20 }}>
        <Question
          text={message.content}
          photos={message.photos.map((id) => imageSource(assistantPhotoPath(storeId, id)))}
          documents={message.documents?.length ?? 0}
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
      {canSeeNotes && message.transferNotes ? (
        <TransferNoteCards messageId={message.id} transferNotes={message.transferNotes} />
      ) : null}
      {message.choice ? <Choice choice={message.choice} onAnswer={onAnswer} /> : null}
      <CheckedData calls={message.toolCalls} />
    </View>
  )
})

/** Pytanie asystenta: odpowiedzi do kliknięcia, a po następnej wiadomości sama treść. */
function Choice({
  choice,
  onAnswer,
}: {
  choice: { question: string; options: string[] }
  onAnswer?: (answer: string) => void
}) {
  const t = useTheme()
  if (!onAnswer) return <Text style={{ color: t.text, fontSize: 15, lineHeight: 21 }}>{choice.question}</Text>
  return (
    <Card>
      <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>{choice.question}</Text>
      {choice.options.map((option) => (
        <Button key={option} title={option} variant="secondary" onPress={() => onAnswer(option)} />
      ))}
    </Card>
  )
}

function Question({
  text,
  photos,
  documents,
  onPhoto,
}: {
  text: string
  photos: ViewedPhoto[]
  /** Liczba skanów PDF. */
  documents: number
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
      {documents > 0 ? (
        <View style={[styles.document, { backgroundColor: t.card, borderColor: t.border }]}>
          <FileIcon color={t.mutedText} size={18} />
          <Text style={{ color: t.text, fontSize: 14 }}>
            {documents === 1 ? 'Skan PDF' : `Skany PDF: ${documents}`}
          </Text>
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
          a kod, który się nie czyta, pomoże dopiąć do artykułu. Ze zdjęcia formularza zamówienia garmażu uzupełnionego
          długopisem przygotuje MM. Możesz też napisać: „wystaw MM na sklep…” i podać towary z ilościami.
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
  pdf: { alignItems: 'center', justifyContent: 'center', gap: 4, paddingHorizontal: 6 },
  document: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 12,
    paddingVertical: 9,
  },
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
