import { useQueryClient } from '@tanstack/react-query'
import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { router, Stack, useFocusEffect, useLocalSearchParams } from 'expo-router'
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
  useColorScheme,
  useWindowDimensions,
  type FlatListProps,
  type TextInputInstance,
} from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { AnswerText, ArticleFacts, CheckedData } from '@/components/assistant-answer'
import { AnswerTable, ReportCard } from '@/components/assistant-data'
import {
  Action,
  ProposalProvider,
  QuestionCard,
  useProposals,
  type ProposalContext,
  type Undo,
} from '@/components/assistant-parts'
import {
  CodeQuestion,
  CodeRemovalQuestion,
  CodeTiles,
  LabelsQuestion,
  NewArticleQuestion,
  NewArticleTiles,
  PluQuestion,
  PluTiles,
} from '@/components/assistant-proposals'
import {
  ProtocolQuestion,
  ProtocolTiles,
  StockEditsProvider,
  TransferQuestion,
  TransferTiles,
} from '@/components/assistant-stock'
import {
  DeletionQuestion,
  DeletionTiles,
  PromoQuestion,
  PromoTiles,
  SaleFixQuestion,
  SaleFixTiles,
} from '@/components/assistant-tasks'
import { QUICK_ICONS, QuickForm, QuickPanel } from '@/components/assistant-quick'
import { ChatBackdrop } from '@/components/ChatBackdrop'
import { TypingDots } from '@/components/chat-thread-parts'
import { CodeScanner } from '@/components/CodeScanner'
import { CodeTableSheet } from '@/components/CodeTableSheet'
import { FullSheet } from '@/components/FullSheet'
import {
  CameraIcon,
  ChevronDownIcon,
  FileIcon,
  ImageIcon,
  InboxIcon,
  MessageIcon,
  PlusIcon,
  ScanIcon,
  SendIcon,
  TrashIcon,
  ZapIcon,
} from '@/components/icons'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { OptionSheet, type SheetOption } from '@/components/OptionSheet'
import { PhotoViewer } from '@/components/PhotoViewer'
import { StoreOrdersSheet } from '@/components/StoreOrdersSheet'
import { TransferNoteCards, TransferProvider, type TransferContext } from '@/components/transfer-notes'
import { TransferNoteSheet } from '@/components/TransferNoteSheet'
import { Button, ErrorState, ErrorText, Loading, Muted } from '@/components/ui'
import { ApiError, imageSource } from '@/lib/api'
import {
  answerQuestion,
  ASSISTANT_TOPICS,
  assistantPhotoPath,
  conversationKey,
  MAX_FILES,
  MAX_QUESTION,
  storeListKeys,
  useAssistantConversation,
  useAssistantStatus,
  useConversationActions,
  useQuickCommand,
  type AssistantConversationSummary,
  type AssistantFile,
  type AssistantMessage,
  type QuickCommand,
  type QuickQuestion,
  type QuickRequest,
} from '@/lib/assistant'
import {
  missingField,
  QUICK_COMMANDS,
  QUICK_GROUPS,
  quickDraft,
  quickRequest,
  type QuickDraft,
} from '@/lib/assistant-quick'
import { askAssistant, askedQuestion, forgetQuestion, restoreQuestion, type Asked } from '@/lib/assistant-ask'
import {
  addCodes,
  badPrice,
  badQuantity,
  type CodeRow,
  codesFrom,
  isCodeColumn,
  MAX_CODES,
  restoreCodes,
  splitCodes,
  withCodes,
  withoutMarkers,
} from '@/lib/assistant-codes'
import { declinedQuestions, pendingQuestions, type PendingQuestion } from '@/lib/assistant-questions'
import { suggestions, type Suggestion } from '@/lib/assistant-suggestions'
import { useAuth } from '@/lib/auth'
import { PDF_TYPE, pickDocuments, pickImages } from '@/lib/chat-images'
import { chatThemeColors, useChatColors } from '@/lib/chat-themes'
import { addDays, date, dayOf, shortDate, timeOf } from '@/lib/format'
import { onLiveMessage } from '@/lib/live'
import { setAssistantStore, setAssistantVisible } from '@/lib/push'
import { useTheme } from '@/lib/theme'
import { readCopies, writeCopies } from '@/lib/transfer-notes'
import { useBottomInset } from '@/lib/use-bottom-inset'

const UNDO_MS = 6000

const errorText = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

type ViewedPhoto = { uri: string; headers?: Record<string, string> }
const isPdf = (file: AssistantFile) => file.type === PDF_TYPE
/** Zdjęcie, które telefon pokaże; reszta stoi jako plik z nazwą. */
const isImage = (file: AssistantFile) => file.type.startsWith('image/')

/** Wiadomość z pytaniem bywa wyższa niż ekran, więc liczy się zajęty kawałek ekranu, a nie część wiadomości. */
const VISIBLE = { viewAreaCoveragePercentThreshold: 10 }

const NO_FILES: AssistantFile[] = []
const NO_CODES: CodeRow[] = []
const NO_QUESTIONS: PendingQuestion[] = []
const NO_COMMANDS: QuickCommand[] = []

/** To, co przybyło w polu tekstu (wklejone albo dopisane), i miejsce, w którym stoi. */
function inserted(before: string, after: string) {
  let start = 0
  while (start < before.length && before[start] === after[start]) start++
  let end = 0
  while (end < before.length - start && before[before.length - 1 - end] === after[after.length - 1 - end]) end++
  return { text: after.slice(start, after.length - end), rest: after.slice(0, start) + after.slice(after.length - end) }
}

/**
 * Asystent AI w telefonie: ta sama rozmowa i te same możliwości co w przeglądarce. Pytania do zatwierdzenia stoją
 * w rozmowie przy odpowiedzi, a nie nad polem tekstu. Rozmowy są prywatne i widać je w obu miejscach.
 */
export default function AssistantScreen() {
  const { store } = useAuth()
  // Z powiadomienia o odpowiedzi; po ręcznej zmianie sklepu adres dalej wskazuje rozmowę poprzedniego.
  const params = useLocalSearchParams<{ store?: string; conversation?: string }>()
  const opened = params.store === store?.id ? (params.conversation ?? null) : null
  // Zmiana sklepu zaczyna od nowa: rozmowa należy do sklepu.
  return store ? <AssistantChat key={store.id} storeId={store.id} opened={opened} /> : <Loading />
}

function AssistantChat({ storeId, opened }: { storeId: string; opened: string | null }) {
  const t = useTheme()
  const c = useChatColors()
  const backdrop = chatThemeColors(undefined, useColorScheme() === 'dark')
  const insets = useSafeAreaInsets()
  const bottom = useBottomInset()
  const queryClient = useQueryClient()
  const { me, canSeeArticles } = useAuth()
  const userId = me?.id ?? ''
  // Pytanie widać od razu, zanim przyjdzie odpowiedź; zadane przed wyjściem z ekranu wraca razem z rozmową.
  const [pending, setPending] = useState<Asked | null>(() => askedQuestion(userId, storeId))
  const asking = pending !== null
  const [conversationId, setConversationId] = useState<string | null>(pending?.conversationId ?? opened)
  // Dotknięcie powiadomienia przy otwartym ekranie; trwające pytanie samo otworzy swoją rozmowę.
  const [lastOpened, setLastOpened] = useState(opened)
  if (opened !== lastOpened) {
    setLastOpened(opened)
    if (opened && !pending) setConversationId(opened)
  }
  useEffect(() => {
    setAssistantStore(storeId)
    return () => setAssistantStore(null)
  }, [storeId])
  useFocusEffect(
    useCallback(() => {
      setAssistantVisible(true)
      return () => setAssistantVisible(false)
    }, []),
  )
  const [listOpen, setListOpen] = useState(false)
  const [text, setText] = useState('')
  const [typing, setTyping] = useState(false)
  const [files, setFiles] = useState<AssistantFile[]>([])
  const [picking, setPicking] = useState(false)
  const [attachOpen, setAttachOpen] = useState(false)
  // Kody, których dotyczy pytanie; idą razem z nim.
  const [codes, setCodes] = useState<CodeRow[]>(NO_CODES)
  const [codesOpen, setCodesOpen] = useState(false)
  // Błąd przychodzi po czasie: wtedy liczy się to, co jest w polach teraz, a nie przy wysyłaniu.
  const latest = useRef({ codes, text })
  useEffect(() => {
    latest.current = { codes, text }
  }, [codes, text])
  const [ordersOpen, setOrdersOpen] = useState(false)
  const [viewed, setViewed] = useState<ViewedPhoto | null>(null)
  const [busy, setBusy] = useState<string | null>(null)
  const [undo, setUndo] = useState<Undo | null>(null)
  // MM otwarta na całym ekranie: jej id albo lista do wycofania.
  const [openNote, setOpenNote] = useState<string | null>(null)
  // „Dopisz artykuły” przy MM: pole podpowiada, co wpisać.
  const [addingToNote, setAddingToNote] = useState(false)
  const [copies, setCopies] = useState(1)
  const input = useRef<TextInputInstance>(null)
  const list = useRef<FlatList<AssistantMessage>>(null)
  useEffect(() => {
    void readCopies().then(setCopies)
  }, [])
  const undoTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  useEffect(() => () => clearTimeout(undoTimer.current), [])

  // Najstarsza wiadomość na ekranie (0 = najnowsza): pasek liczy tylko pytania wyżej, których nie widać.
  const [topVisible, setTopVisible] = useState(0)
  const onVisible = useCallback<NonNullable<FlatListProps<AssistantMessage>['onViewableItemsChanged']>>(
    ({ viewableItems }) => setTopVisible(Math.max(0, ...viewableItems.map(({ index }) => index ?? 0))),
    [],
  )

  const status = useAssistantStatus(storeId)
  const conversation = useAssistantConversation(storeId, conversationId)
  const configured = status.data?.configured ?? true
  const commands = status.data?.quickCommands ?? NO_COMMANDS
  const { mutate: quickMutate, isPending: running } = useQuickCommand(storeId)
  // Szybkie polecenie stoi w miejscu pola tekstu, a aparat otwiera się od razu.
  const [quick, setQuick] = useState<QuickDraft | null>(null)
  const [lastQuick, setLastQuick] = useState<QuickCommand | null>(null)
  const [quickQuestion, setQuickQuestion] = useState<QuickQuestion | null>(null)
  const [quickError, setQuickError] = useState<string | null>(null)
  const [scanning, setScanning] = useState<'code' | 'target' | null>(null)
  const [menuOpen, setMenuOpen] = useState(false)
  const canEdit = !!me && (me.owner || me.permissions.DATA_ENTRY === 'EDIT')
  const canUse = !!me && (me.owner || !!me.permissions.DATA_ENTRY)
  // Jak w API MM: Wprowadzanie danych albo Zamówienie garmażu.
  const canEditNotes = canEdit || me?.permissions.DELI_ORDERS === 'EDIT'
  // Przyjąć MM z innego sklepu może też osoba od Dokumentów.
  const canReceiveNotes = canEditNotes || me?.permissions.DOCUMENTS === 'EDIT'
  const canSeeNotes =
    !!me && (me.owner || !!me.permissions.DATA_ENTRY || !!me.permissions.DELI_ORDERS || !!me.permissions.DOCUMENTS)

  // Aplikacja była zamknięta w trakcie odpowiedzi: numer pytania został w telefonie, reszta jest na serwerze.
  useEffect(() => {
    if (askedQuestion(userId, storeId)) return
    let active = true
    void restoreQuestion(queryClient, userId, storeId).then((question) => {
      if (!active || !question) return
      setPending(question)
      setConversationId(question.conversationId)
    })
    return () => {
      active = false
    }
  }, [queryClient, userId, storeId])

  // Wynik odbiera ekran, który jest otwarty; po wyjściu zostaje do następnego otwarcia.
  useEffect(() => {
    if (!pending) return
    let active = true
    pending.result.then(
      (id) => {
        if (!active) return
        forgetQuestion(userId, storeId, pending)
        setPending(null)
        setConversationId(id)
      },
      (error: unknown) => {
        if (!active) return
        forgetQuestion(userId, storeId, pending)
        setPending(null)
        if (!pending.clicked) {
          // To, co osoba dopisała w trakcie, zostaje; pytanie wraca przed tym.
          const restored = restoreCodes(pending.codes, latest.current.codes, latest.current.text)
          setText([pending.typed, restored.text].filter(Boolean).join('\n'))
          setFiles((current) => [...pending.files, ...current].slice(0, MAX_FILES))
          setCodes(restored.rows)
        }
        Alert.alert('Asystent nie odpowiedział', errorText(error, 'Spróbuj ponownie.'))
      },
    )
    return () => {
      active = false
    }
  }, [pending, userId, storeId])

  const refresh = useCallback(() => {
    if (conversationId) void queryClient.invalidateQueries({ queryKey: conversationKey(storeId, conversationId) })
    for (const queryKey of storeListKeys(storeId)) void queryClient.invalidateQueries({ queryKey })
  }, [queryClient, storeId, conversationId])
  // Komputer sklepu coś skończył albo ktoś inny zatwierdził: stan zleceń od razu, bez czekania na odpytywanie.
  useEffect(
    () =>
      onLiveMessage(({ topic }) => {
        if (topic && ASSISTANT_TOPICS.has(topic)) refresh()
      }),
    [refresh],
  )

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
  const answer = useCallback<ProposalContext['answer']>(
    async (messageId, kind, answered) => {
      if (conversationId) await answerQuestion(storeId, conversationId, messageId, kind, answered)
    },
    [storeId, conversationId],
  )
  const openArticle = useMemo(
    () =>
      canSeeArticles
        ? (itm8: string) => {
            // Karta artykułu to ekran pod oknem ze zleceniami.
            setOrdersOpen(false)
            router.push({ pathname: '/article/[itm8]', params: { itm8 } })
          }
        : undefined,
    [canSeeArticles],
  )
  const proposals = useMemo<ProposalContext>(
    () => ({ storeId, canEdit, canUse, busy, run, refresh, answer, openArticle }),
    [storeId, canEdit, canUse, busy, run, refresh, answer, openArticle],
  )

  // Odwrócona lista: od najnowszej wiadomości.
  const messages = conversation.data?.messages
  const rows = useMemo(() => [...(messages ?? [])].reverse(), [messages])

  // W trakcie pytania poprzedni wybór jest nieaktualny: odpowiedź już poszła.
  const questions = useMemo(() => pendingQuestions(messages ?? []), [messages])
  const older = useMemo(
    () => rows.flatMap(({ id }, index) => (index > topVisible && questions.has(id) ? [index] : [])),
    [rows, questions, topVisible],
  )
  const olderCount = older.reduce((sum, index) => sum + (questions.get(rows[index].id)?.length ?? 0), 0)

  const transfers = useMemo<TransferContext>(
    () => ({
      storeId,
      canEdit: canEditNotes,
      canReceive: canReceiveNotes,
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
    [storeId, canEditNotes, canReceiveNotes, copies, messages],
  )

  const nextSteps = useMemo(
    () =>
      pending || quick || questions.size > 0 ? [] : suggestions(messages ?? [], { commands, lastQuick, configured }),
    [pending, quick, questions, messages, commands, lastQuick, configured],
  )

  const closeQuick = () => {
    setQuick(null)
    setQuickQuestion(null)
    setQuickError(null)
    setScanning(null)
  }
  const openQuick = (command: QuickCommand) => {
    setQuickQuestion(null)
    setQuickError(null)
    setQuick(quickDraft(command))
    setScanning('code')
  }
  /** Wykonanie polecenia; `answer`: dotknięta odpowiedź na pytanie serwera. */
  const execute = (draft: QuickDraft, answered?: Partial<QuickRequest>) => {
    if (running) return
    const lacking = missingField(draft)
    setQuickError(lacking?.message ?? null)
    if (lacking) return
    quickMutate(
      { ...quickRequest(draft), ...answered, conversationId },
      {
        onSuccess: ({ reply, question }) => {
          setQuickQuestion(question)
          if (!reply) return
          void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined)
          // Wynik i „Tak” są w rozmowie, a następny artykuł jest w podpowiedziach.
          setQuick(null)
          setLastQuick(draft.command)
          setConversationId(reply.conversation.id)
          list.current?.scrollToOffset({ offset: 0, animated: true })
        },
        onError: (error) => setQuickError(errorText(error, 'Nie udało się wykonać polecenia. Spróbuj ponownie.')),
      },
    )
  }
  const onQuickCode = (code: string) => {
    if (!quick || !scanning) return ''
    const digits = code.replace(/\D/g, '')
    if (digits.length < 4) return 'To nie jest kod artykułu'
    const next = scanning === 'code' ? { ...quick, code: digits, target: '' } : { ...quick, target: digits }
    setQuick(next)
    setQuickError(null)
    if (scanning === 'code') setQuickQuestion(null)
    setScanning(null)
    // Bez ceny i daty do wpisania skan od razu wykonuje polecenie.
    if (!missingField(next) && QUICK_COMMANDS[next.command].fields.length === 0) execute(next)
    return 'Odczytano'
  }
  const pickSuggestion = (suggestion: Suggestion) => {
    if (suggestion.kind === 'message') {
      send(suggestion.text, true)
      return
    }
    if (!suggestion.code) {
      openQuick(suggestion.command)
      return
    }
    const draft = quickDraft(suggestion.command, suggestion.code)
    setQuickQuestion(null)
    setQuickError(null)
    setQuick(draft)
    if (!missingField(draft)) execute(draft)
  }

  /** Pytanie z pola tekstu; `clicked`: odpowiedź z przycisku, która nie rusza niewysłanego tekstu, plików i kodów. */
  const send = (typed: string, clicked = false) => {
    const question = typed.trim()
    const sent = clicked ? NO_FILES : files
    const sentCodes = clicked ? NO_CODES : codes
    if ((!question && sent.length === 0 && sentCodes.length === 0) || asking || picking || !configured) return
    const wrong = sentCodes.find((row) => badQuantity(row) || badPrice(row))
    if (wrong) {
      Alert.alert(`Popraw ${badQuantity(wrong) ? 'ilość' : 'cenę'}`, `Kod #${wrong.id}: ${wrong.code}`, [
        { text: 'OK', onPress: () => setCodesOpen(true) },
      ])
      return
    }
    const full = withCodes(question, sentCodes)
    if (full.length > MAX_QUESTION) {
      Alert.alert('Pytanie jest za długie', `Ma ${full.length} z ${MAX_QUESTION} znaków. Skróć je albo podziel na dwa.`)
      return
    }
    setPending(
      askAssistant(queryClient, userId, storeId, full, conversationId, {
        typed: question,
        codes: sentCodes,
        files: sent,
        clicked,
      }),
    )
    setAddingToNote(false)
    if (!clicked) {
      setText('')
      setFiles([])
      setCodes(NO_CODES)
    }
    list.current?.scrollToOffset({ offset: 0, animated: true })
  }

  /** Zmiana na liście; numery usuniętych kodów znikają też z pytania. */
  const changeCodes = (next: CodeRow[]) => {
    const removed = codes.filter((row) => !next.some((other) => other.id === row.id)).map((row) => row.id)
    setText((current) => withoutMarkers(current, removed))
    setCodes(next)
  }

  /** Kolumna kodów wklejona do pytania idzie na listę kodów, a w polu zostaje miejsce na to, co z nimi zrobić. */
  const changeText = (next: string) => {
    const added = next.length > text.length + 1 ? inserted(text, next) : null
    if (!added || !isCodeColumn(added.text)) {
      setText(next)
      return
    }
    const { rows, skipped } = addCodes(codes, codesFrom(added.text))
    if (skipped > 0) Alert.alert(`Na liście mieści się ${MAX_CODES} kodów`, 'Reszta została pominięta.')
    setCodes(rows)
    setText(added.rest)
  }

  const addFiles = async (source: 'camera' | 'library' | 'files') => {
    setPicking(true)
    try {
      const limit = MAX_FILES - files.length
      if (source === 'files') {
        const documents = await pickDocuments(limit)
        if (documents?.tooLarge.length) Alert.alert('Plik jest za duży', documents.tooLarge.join('\n'))
        setFiles((current) => [...current, ...(documents?.files ?? [])].slice(0, MAX_FILES))
        return
      }
      const picked = await pickImages(source, limit)
      if (picked === null) {
        Alert.alert('Brak zgody', 'Zezwól aplikacji na aparat w ustawieniach telefonu.')
        return
      }
      setFiles((current) => [...current, ...picked].slice(0, MAX_FILES))
    } catch {
      Alert.alert('Nie udało się dodać pliku')
    } finally {
      setPicking(false)
    }
  }
  const fileOptions: SheetOption[] = [
    {
      label: 'Zrób zdjęcie',
      icon: (color) => <CameraIcon color={color} size={20} />,
      opens: true,
      onPress: () => void addFiles('camera'),
    },
    {
      label: 'Zdjęcia z galerii',
      icon: (color) => <ImageIcon color={color} size={20} />,
      opens: true,
      onPress: () => void addFiles('library'),
    },
    {
      label: 'Dokument',
      detail: 'PDF, Excel, Word i inne',
      icon: (color) => <FileIcon color={color} size={20} />,
      opens: true,
      onPress: () => void addFiles('files'),
    },
  ]

  const openConversation = (id: string | null) => {
    setListOpen(false)
    setUndo(null)
    setAddingToNote(false)
    closeQuick()
    setLastQuick(null)
    setConversationId(id)
  }

  const canSend = configured && !asking && !picking && (text.trim().length > 0 || files.length > 0 || codes.length > 0)
  const missing = conversation.error instanceof ApiError && conversation.error.status === 404
  const undoBar = undo ? (
    <UndoBar
      label={undo.label}
      onUndo={
        undo.action
          ? () => {
              const action = undo.action!
              setUndo(null)
              void run('przywroc', action)
            }
          : undefined
      }
    />
  ) : null
  const empty = rows.length === 0 && !pending

  return (
    <KeyboardScreen enabled={typing || quick !== null}>
      <Stack.Screen
        options={{
          headerTitle: () => (
            <View style={{ flexShrink: 1 }}>
              <Text
                numberOfLines={1}
                maxFontSizeMultiplier={1.3}
                style={{ color: t.text, fontSize: 17, fontWeight: '700' }}
              >
                Asystent AI
              </Text>
              {asking || running ? (
                <Text numberOfLines={1} maxFontSizeMultiplier={1.2} style={{ color: c.accent, fontSize: 12.5 }}>
                  sprawdza dane…
                </Text>
              ) : status.data?.lastSaleDate ? (
                <Text numberOfLines={1} maxFontSizeMultiplier={1.2} style={{ color: t.mutedText, fontSize: 12.5 }}>
                  Sprzedaż do {shortDate(status.data.lastSaleDate)}
                </Text>
              ) : null}
            </View>
          ),
          headerRight: () => (
            <View style={{ flexDirection: 'row', gap: 18 }}>
              {canUse ? (
                <HeaderButton label="Zlecenia sklepu" disabled={false} onPress={() => setOrdersOpen(true)}>
                  <InboxIcon color={t.text} size={22} />
                </HeaderButton>
              ) : null}
              {/* W trakcie odpowiedzi zmiana rozmowy zgubiłaby pytanie. */}
              <HeaderButton label="Rozmowy" disabled={asking || running} onPress={() => setListOpen(true)}>
                <MessageIcon color={t.text} size={22} />
              </HeaderButton>
              <HeaderButton label="Nowa rozmowa" disabled={asking || running} onPress={() => openConversation(null)}>
                <PlusIcon color={t.text} size={24} />
              </HeaderButton>
            </View>
          ),
        }}
      />
      <View style={{ flex: 1 }}>
        <ChatBackdrop background={backdrop.background} doodle={backdrop.doodle} />
        <ProposalProvider value={proposals}>
          <TransferProvider value={transfers}>
            <StockEditsProvider>
              {conversationId && conversation.isPending ? (
                <View style={{ flex: 1 }}>
                  <Loading />
                </View>
              ) : conversationId && conversation.isError && rows.length === 0 ? (
                <View style={{ flex: 1, padding: 20, gap: 12 }}>
                  <ErrorText>
                    {missing
                      ? 'Tej rozmowy nie ma w tym sklepie.'
                      : errorText(conversation.error, 'Nie udało się wczytać rozmowy.')}
                  </ErrorText>
                  {missing ? (
                    <Button title="Nowa rozmowa" onPress={() => openConversation(null)} />
                  ) : (
                    <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void conversation.refetch()} />
                  )}
                </View>
              ) : empty ? (
                status.data ? (
                  <QuickPanel
                    commands={commands}
                    configured={configured}
                    onCommand={openQuick}
                    onExample={(example) => {
                      setText(example)
                      input.current?.focus()
                    }}
                  />
                ) : status.isError ? (
                  <View style={{ flex: 1, justifyContent: 'center', padding: 20 }}>
                    <ErrorState onRetry={() => void status.refetch()} busy={status.isFetching}>
                      Nie udało się połączyć z asystentem.
                    </ErrorState>
                  </View>
                ) : (
                  <View style={{ flex: 1 }}>
                    <Loading />
                  </View>
                )
              ) : (
                <FlatList
                  ref={list}
                  style={{ flex: 1 }}
                  inverted
                  data={rows}
                  keyExtractor={(item) => item.id}
                  renderItem={({ item, index }) => (
                    <MessageRow
                      day={
                        !rows[index + 1] || dayOf(rows[index + 1].createdAt) !== dayOf(item.createdAt)
                          ? dayName(item.createdAt)
                          : null
                      }
                      storeId={storeId}
                      conversationId={conversationId}
                      message={item}
                      questions={(pending ? undefined : questions.get(item.id)) ?? NO_QUESTIONS}
                      canOpen={canSeeArticles}
                      canSeeNotes={canSeeNotes}
                      onAnswer={send}
                      onPhoto={setViewed}
                    />
                  )}
                  onViewableItemsChanged={onVisible}
                  viewabilityConfig={VISIBLE}
                  // Wiadomości mają różną wysokość: najpierw mniej więcej w to miejsce, potem dokładnie.
                  onScrollToIndexFailed={({ index, averageItemLength }) => {
                    list.current?.scrollToOffset({ offset: index * averageItemLength, animated: false })
                    setTimeout(() => list.current?.scrollToIndex({ index, animated: true, viewPosition: 0.5 }), 120)
                  }}
                  // Odwrócona lista: nagłówek stoi na samym dole, pod najnowszą wiadomością.
                  ListHeaderComponent={
                    pending ? (
                      <View style={{ gap: 8, paddingTop: 12 }}>
                        <Question
                          text={pending.text}
                          photos={pending.files.filter(isImage)}
                          documents={pending.files.filter(isPdf).length}
                          files={pending.files.filter((file) => !isImage(file) && !isPdf(file)).map(({ name }) => name)}
                          onPhoto={setViewed}
                        />
                        <TypingDots
                          colors={c}
                          indent={false}
                          label={pending.files.length > 0 ? 'Odczytuję pliki' : 'Sprawdzam dane sklepu'}
                        />
                      </View>
                    ) : undefined
                  }
                  contentContainerStyle={{ paddingHorizontal: 10, paddingVertical: 12 }}
                  keyboardDismissMode="interactive"
                  keyboardShouldPersistTaps="handled"
                />
              )}
              <OptionSheet
                visible={attachOpen}
                title="Dodaj do pytania"
                options={fileOptions}
                onClose={() => setAttachOpen(false)}
              />
              <TransferNoteSheet value={openNote} onClose={() => setOpenNote(null)} />
              <StoreOrdersSheet
                storeId={storeId}
                visible={ordersOpen}
                onClose={() => setOrdersOpen(false)}
                footer={undoBar ? <View style={{ paddingBottom: insets.bottom + 12 }}>{undoBar}</View> : null}
              />
            </StockEditsProvider>
          </TransferProvider>
        </ProposalProvider>
      </View>

      {olderCount > 0 && !pending && !undo ? (
        <Pressable
          onPress={() => list.current?.scrollToIndex({ index: older[0], animated: true, viewPosition: 0.5 })}
          accessibilityRole="button"
          accessibilityHint="Przewija do pytania asystenta wyżej w rozmowie"
          style={({ pressed }) => [styles.chip, { backgroundColor: t.warnBg, opacity: pressed ? 0.8 : 1 }]}
        >
          <Text style={{ color: t.warnText, fontSize: 14, fontWeight: '600' }}>
            Wyżej czeka na odpowiedź: {olderCount}
          </Text>
          <View style={styles.up}>
            <ChevronDownIcon color={t.warnText} size={16} />
          </View>
        </Pressable>
      ) : null}
      {undoBar}

      {nextSteps.length > 0 && !undo ? (
        <ScrollView
          horizontal
          showsHorizontalScrollIndicator={false}
          keyboardShouldPersistTaps="handled"
          style={{ flexGrow: 0 }}
          contentContainerStyle={styles.steps}
        >
          {nextSteps.map((suggestion) => (
            <Pressable
              key={suggestion.label}
              onPress={() => pickSuggestion(suggestion)}
              disabled={asking || running}
              accessibilityRole="button"
              style={({ pressed }) => [styles.step, { backgroundColor: t.card, opacity: pressed ? 0.7 : 1 }]}
            >
              {suggestion.kind === 'quick' ? <ZapIcon color={c.accent} size={16} /> : null}
              <Text style={{ color: t.text, fontSize: 14, fontWeight: '600' }}>{suggestion.label}</Text>
            </Pressable>
          ))}
        </ScrollView>
      ) : null}
      {quick ? (
        <QuickForm
          storeId={storeId}
          draft={quick}
          question={quickQuestion}
          error={quickError}
          running={running}
          canLookUp={canUse}
          bottom={bottom}
          onChange={(changes) => {
            setQuickError(null)
            // Inny kod to inne pytanie; samo wskazanie artykułu odpowiada na obecne.
            if ('code' in changes) setQuickQuestion(null)
            setQuick({ ...quick, ...changes })
          }}
          onScan={setScanning}
          onRun={(answered, typed) => execute({ ...quick, ...typed }, answered)}
          onClose={closeQuick}
        />
      ) : null}
      {files.length > 0 && !quick ? (
        <ScrollView horizontal style={{ flexGrow: 0 }} contentContainerStyle={styles.photos}>
          {files.map((file, index) => (
            <View key={file.uri}>
              {!isImage(file) ? (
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
      {codes.length > 0 && !quick ? (
        <View style={styles.codes}>
          <Pressable
            onPress={() => setCodesOpen(true)}
            accessibilityRole="button"
            accessibilityHint="Otwiera listę kodów do pytania"
            style={({ pressed }) => [styles.codesOpen, { backgroundColor: t.muted, opacity: pressed ? 0.8 : 1 }]}
          >
            <ScanIcon color={t.text} size={18} />
            <Text style={{ color: t.text, fontSize: 14, fontWeight: '600' }}>Kody w pytaniu: {codes.length}</Text>
          </Pressable>
        </View>
      ) : null}
      {quick ? null : (
        <View style={[styles.composer, { paddingBottom: Math.max(bottom, 8) }]}>
          <View style={[styles.pill, { backgroundColor: t.card }]}>
            {commands.length > 0 ? (
              <InsideButton label="Szybkie polecenia" onPress={() => setMenuOpen(true)}>
                <ZapIcon color={c.accent} size={22} />
              </InsideButton>
            ) : null}
            <TextInput
              ref={input}
              value={text}
              onChangeText={changeText}
              onFocus={() => setTyping(true)}
              onBlur={() => setTyping(false)}
              editable={configured}
              placeholder={
                addingToNote
                  ? 'EAN albo nazwa i ilość, każdy artykuł w nowym wierszu'
                  : codes.length > 0
                    ? 'Co zrobić z kodami?'
                    : 'Zapytaj'
              }
              placeholderTextColor={t.mutedText}
              accessibilityLabel="Pytanie do asystenta"
              multiline
              style={[styles.input, { color: t.text }]}
            />
            <InsideButton
              label="Kody do pytania: skanuj albo wklej"
              disabled={!configured}
              onPress={() => setCodesOpen(true)}
            >
              <ScanIcon color={t.mutedText} size={21} />
            </InsideButton>
            <InsideButton
              label="Dodaj zdjęcie albo skan"
              disabled={!configured || picking || files.length >= MAX_FILES}
              onPress={() => setAttachOpen(true)}
            >
              {picking ? <ActivityIndicator color={t.mutedText} /> : <CameraIcon color={t.mutedText} size={22} />}
            </InsideButton>
          </View>
          <Pressable
            onPress={() => send(text)}
            disabled={!canSend}
            accessibilityRole="button"
            accessibilityLabel="Wyślij pytanie"
            style={({ pressed }) => [
              styles.round,
              { backgroundColor: c.accent, opacity: !canSend && !asking ? 0.4 : pressed ? 0.8 : 1 },
            ]}
          >
            {asking ? <ActivityIndicator color={c.accentText} /> : <SendIcon color={c.accentText} size={21} />}
          </Pressable>
        </View>
      )}

      <OptionSheet
        visible={menuOpen}
        title="Szybkie polecenia"
        options={QUICK_GROUPS.flatMap((group) => group.commands)
          .filter((command) => commands.includes(command))
          .map((command) => {
            const Icon = QUICK_ICONS[command]
            return {
              label: QUICK_COMMANDS[command].label,
              icon: () => <Icon color={c.accent} size={22} />,
              opens: true,
              onPress: () => openQuick(command),
            }
          })}
        onClose={() => setMenuOpen(false)}
      />
      <CodeScanner
        visible={scanning !== null}
        hint={
          scanning === 'target'
            ? 'Zeskanuj artykuł, do którego dopiąć kod'
            : quick
              ? `${QUICK_COMMANDS[quick.command].label}: zeskanuj kod`
              : 'Zeskanuj kod'
        }
        doneTitle="Wpisz kod"
        onCode={onQuickCode}
        onClose={() => setScanning(null)}
      />
      <PhotoViewer source={viewed} title="Zdjęcie do pytania" onClose={() => setViewed(null)} />
      <CodeTableSheet
        storeId={storeId}
        visible={codesOpen}
        codes={codes}
        canLookUp={canUse}
        onChange={changeCodes}
        onClose={() => setCodesOpen(false)}
      />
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

/** Przycisk w środku pola tekstu, jak w czacie. */
function InsideButton({
  label,
  disabled,
  onPress,
  children,
}: {
  label: string
  disabled?: boolean
  onPress: () => void
  children: React.ReactNode
}) {
  return (
    <Pressable
      onPress={onPress}
      disabled={disabled}
      accessibilityRole="button"
      accessibilityLabel={label}
      style={({ pressed }) => [styles.inside, { opacity: disabled ? 0.4 : pressed ? 0.5 : 1 }]}
    >
      {children}
    </Pressable>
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

/** Pasek po zmianie, której da się cofnąć; bez `onUndo` samo potwierdzenie. */
function UndoBar({ label, onUndo }: { label: string; onUndo?: () => void }) {
  const t = useTheme()
  return (
    <View style={[styles.undo, { backgroundColor: t.text }]} accessibilityLiveRegion="polite">
      <Text style={{ color: t.background, flex: 1, fontSize: 14 }}>{label}</Text>
      {onUndo ? (
        <Pressable onPress={onUndo} accessibilityRole="button" hitSlop={12}>
          <Text style={{ color: t.background, fontSize: 14, fontWeight: '700' }}>Przywróć</Text>
        </Pressable>
      ) : null}
    </View>
  )
}

const MessageRow = memo(function MessageRow({
  day,
  storeId,
  conversationId,
  message,
  questions,
  canOpen,
  canSeeNotes,
  onAnswer,
  onPhoto,
}: {
  /** Dzień nad pierwszą wiadomością z tego dnia. */
  day: string | null
  storeId: string
  conversationId: string | null
  message: AssistantMessage
  /** Pytania tej odpowiedzi, które czekają na osobę. */
  questions: PendingQuestion[]
  canOpen: boolean
  canSeeNotes: boolean
  onAnswer: (answer: string, clicked: boolean) => void
  onPhoto: (photo: ViewedPhoto) => void
}) {
  const c = useChatColors()
  const { width } = useWindowDimensions()
  const pill = day ? (
    <View style={{ alignItems: 'center', paddingBottom: 10 }}>
      <Text style={[styles.day, { backgroundColor: c.in, color: c.meta }]}>{day}</Text>
    </View>
  ) : null
  if (message.role === 'USER') {
    return (
      <View style={{ paddingTop: 12 }}>
        {pill}
        <Question
          time={timeOf(message.createdAt)}
          text={message.content}
          photos={message.photos.map((id) => imageSource(assistantPhotoPath(storeId, id)))}
          documents={message.documents?.length ?? 0}
          files={message.files?.map(({ name }) => name) ?? []}
          onPhoto={onPhoto}
        />
      </View>
    )
  }
  const asking = questions.some(({ kind }) => kind === 'CHOICE')
  return (
    <View style={{ paddingTop: 8, gap: 6 }}>
      {pill}
      {message.content || (message.choice && !asking) ? (
        <View style={[styles.bubble, styles.answer, { backgroundColor: c.in, maxWidth: width * 0.9 }]}>
          <View style={[styles.tail, styles.tailIn, { borderTopColor: c.in }]} />
          {message.content ? <AnswerText text={message.content} /> : null}
          {message.choice && !asking ? <ChoiceText>{message.choice.question}</ChoiceText> : null}
          <Text style={[styles.time, { color: c.meta }]}>{timeOf(message.createdAt)}</Text>
        </View>
      ) : null}
      {message.reports?.map((report, index) => (
        <ReportCard
          key={report.path}
          report={report}
          storeId={storeId}
          onOpen={
            report.request && conversationId
              ? () =>
                  router.push({
                    pathname: '/assistant-report',
                    params: {
                      conversation: conversationId,
                      message: message.id,
                      index: String(index),
                      title: report.title,
                    },
                  })
              : undefined
          }
        />
      ))}
      {message.tables?.map((table) => (
        <AnswerTable key={table.title} table={table} canOpen={canOpen} />
      ))}
      <CodeTiles proposals={message.codeProposals} />
      <NewArticleTiles proposals={message.articleProposals} />
      <PluTiles proposals={message.pluProposals} />
      <PromoTiles proposals={message.promoProposals} />
      <SaleFixTiles proposals={message.saleFixProposals} />
      <TransferTiles proposals={message.transferProposals} />
      <ProtocolTiles proposals={message.protocolProposals} />
      <DeletionTiles proposals={message.deleteProposals} />
      {message.articles.map((article) => (
        <ArticleFacts key={`${article.store?.number ?? ''}-${article.itm8}`} article={article} canOpen={canOpen} />
      ))}
      {canSeeNotes && message.transferNotes ? (
        <TransferNoteCards messageId={message.id} transferNotes={message.transferNotes} />
      ) : null}
      {questions.map((question) => (
        <Pending
          key={`${question.kind}-${question.kind === 'CODES' && !!question.proposals[0].removal}`}
          question={question}
          onAnswer={onAnswer}
        />
      ))}
      <Declined message={message} />
      <CheckedData calls={message.toolCalls} />
    </View>
  )
})

/** Pytanie z odpowiedziami, na które osoba już odpowiedziała: w treści odpowiedzi go nie ma. */
function ChoiceText({ children }: { children: string }) {
  const t = useTheme()
  return <Text style={{ color: t.text, fontSize: 15, lineHeight: 21 }}>{children}</Text>
}

function Pending({
  question,
  onAnswer,
}: {
  question: PendingQuestion
  onAnswer: (answer: string, clicked: boolean) => void
}) {
  const { messageId } = question
  switch (question.kind) {
    case 'CODES':
      return question.proposals[0].removal ? (
        <CodeRemovalQuestion messageId={messageId} proposals={question.proposals} />
      ) : (
        <CodeQuestion messageId={messageId} proposals={question.proposals} />
      )
    case 'ARTICLES':
      return <NewArticleQuestion messageId={messageId} proposals={question.proposals} />
    case 'PLU':
      return <PluQuestion messageId={messageId} proposals={question.proposals} />
    case 'PROMOTIONS':
      return <PromoQuestion messageId={messageId} proposals={question.proposals} />
    case 'SALE_FIX':
      return <SaleFixQuestion messageId={messageId} proposals={question.proposals} />
    case 'TRANSFER':
      return <TransferQuestion messageId={messageId} proposals={question.proposals} />
    case 'PROTOCOL':
      return <ProtocolQuestion messageId={messageId} proposals={question.proposals} />
    case 'ARTICLE_DELETE':
      return <DeletionQuestion messageId={messageId} proposals={question.proposals} />
    case 'LABELS':
      return <LabelsQuestion messageId={messageId} requests={question.requests} />
    case 'CHOICE':
      return (
        <QuestionCard messageId={messageId} kind="CHOICE" title={question.choice.question} declineLabel="Pomiń">
          {question.choice.options.map((option) => (
            <Button key={option} title={option} variant="secondary" onPress={() => onAnswer(option, true)} />
          ))}
        </QuestionCard>
      )
  }
}

/** Ślad odłożonego pytania, z powrotem do niego. */
function Declined({ message }: { message: AssistantMessage }) {
  const c = useChatColors()
  const { run, answer } = useProposals()
  return declinedQuestions(message).map(({ kind, label }) => {
    const key = `wroc:${message.id}:${kind}`
    return (
      <View key={kind} style={[styles.declined, { backgroundColor: c.in }]}>
        <Muted style={{ fontSize: 14, flexShrink: 1 }}>Odłożone: {label}</Muted>
        <Action id={key} title="Zapytaj ponownie" onPress={() => run(key, () => answer(message.id, kind, false))} />
      </View>
    )
  })
}

function Question({
  text: content,
  photos,
  documents,
  files,
  time,
  onPhoto,
}: {
  /** Brak = pytanie jeszcze się wysyła. */
  time?: string
  text: string
  photos: ViewedPhoto[]
  /** Liczba skanów PDF. */
  documents: number
  /** Nazwy pozostałych plików. */
  files: string[]
  onPhoto: (photo: ViewedPhoto) => void
}) {
  const c = useChatColors()
  const { text, codes } = splitCodes(content)
  return (
    <View style={[styles.bubble, styles.question, { backgroundColor: c.out, opacity: time ? 1 : 0.8 }]}>
      <View style={[styles.tail, styles.tailOut, { borderTopColor: c.out }]} />
      {photos.length > 0 ? (
        <View style={styles.questionPhotos}>
          {photos.map((photo, index) => (
            <Pressable
              key={photo.uri}
              onPress={() => onPhoto({ uri: photo.uri, headers: photo.headers })}
              accessibilityRole="imagebutton"
              accessibilityLabel={`Powiększ zdjęcie ${index + 1}`}
            >
              <Image
                source={photo}
                style={[styles.questionPhoto, { backgroundColor: c.insetOut }]}
                contentFit="cover"
              />
            </Pressable>
          ))}
        </View>
      ) : null}
      {documents > 0 ? (
        <View style={[styles.document, { backgroundColor: c.insetOut }]}>
          <FileIcon color={c.accent} size={20} />
          <Text style={{ color: c.text, fontSize: 14, fontWeight: '600' }}>
            {documents === 1 ? 'Skan PDF' : `Skany PDF: ${documents}`}
          </Text>
        </View>
      ) : null}
      {files.map((name, index) => (
        <View key={index} style={[styles.document, { backgroundColor: c.insetOut }]}>
          <FileIcon color={c.accent} size={20} />
          <Text style={{ color: c.text, fontSize: 14, fontWeight: '600', flexShrink: 1 }}>{name}</Text>
        </View>
      ))}
      {text ? (
        <Text selectable style={{ color: c.text, fontSize: 16, lineHeight: 21 }}>
          {text}
        </Text>
      ) : null}
      {codes.length > 0 ? <QuestionCodes codes={codes} /> : null}
      <Text style={[styles.time, { color: c.meta }]}>{time ?? 'wysyłam'}</Text>
    </View>
  )
}

/** Kody wysłane z pytaniem: sama liczba, lista po dotknięciu. */
function QuestionCodes({ codes }: { codes: string[] }) {
  const c = useChatColors()
  const [open, setOpen] = useState(false)
  return (
    <Pressable
      onPress={() => setOpen((current) => !current)}
      accessibilityRole="button"
      accessibilityState={{ expanded: open }}
      style={[styles.document, { backgroundColor: c.insetOut, alignItems: 'flex-start' }]}
    >
      <ScanIcon color={c.accent} size={18} />
      <View style={{ gap: 4 }}>
        <Text style={{ color: c.text, fontSize: 14 }}>Kody ({codes.length})</Text>
        {open
          ? codes.map((code) => (
              <Text key={code} selectable style={{ color: c.text, fontSize: 14, fontVariant: ['tabular-nums'] }}>
                {code}
              </Text>
            ))
          : null}
      </View>
    </Pressable>
  )
}

/** „Dziś”, „Wczoraj” albo data nad wiadomościami z tego dnia. */
function dayName(iso: string) {
  const day = dayOf(iso)
  const today = dayOf(new Date().toISOString())
  if (day === today) return 'Dziś'
  return day === addDays(today, -1) ? 'Wczoraj' : date(day)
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
  question: { alignSelf: 'flex-end', maxWidth: '85%', gap: 6, borderTopRightRadius: 0, marginRight: 6 },
  answer: { alignSelf: 'flex-start', borderTopLeftRadius: 0, marginLeft: 6 },
  questionPhotos: { flexDirection: 'row', flexWrap: 'wrap', gap: 6 },
  questionPhoto: { width: 110, height: 140, borderRadius: 8 },
  bubble: {
    borderRadius: 10,
    paddingHorizontal: 10,
    paddingVertical: 7,
    boxShadow: '0 1px 0.5px rgba(11, 20, 26, 0.13)',
  },
  tail: { position: 'absolute', top: 0, width: 0, height: 0, borderTopWidth: 9, borderColor: 'transparent' },
  tailIn: { left: -7, borderLeftWidth: 8 },
  tailOut: { right: -7, borderRightWidth: 8 },
  time: { alignSelf: 'flex-end', fontSize: 11.5, lineHeight: 15, marginTop: 2, fontVariant: ['tabular-nums'] },
  day: {
    fontSize: 12.5,
    fontWeight: '600',
    paddingHorizontal: 12,
    paddingVertical: 5,
    borderRadius: 8,
    overflow: 'hidden',
  },
  steps: { gap: 8, paddingHorizontal: 10, paddingTop: 8 },
  step: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    minHeight: 40,
    borderRadius: 20,
    paddingHorizontal: 14,
  },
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
  chip: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 6,
    minHeight: 44,
    marginHorizontal: 12,
    marginTop: 8,
    borderRadius: 14,
  },
  up: { transform: [{ rotate: '180deg' }] },
  codes: { flexDirection: 'row', paddingHorizontal: 12, paddingTop: 8 },
  codesOpen: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    minHeight: 44,
    borderRadius: 14,
    paddingHorizontal: 14,
  },
  declined: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    alignItems: 'center',
    alignSelf: 'flex-start',
    gap: 10,
    borderRadius: 10,
    paddingHorizontal: 10,
    paddingVertical: 6,
  },
  photos: { gap: 10, paddingHorizontal: 14, paddingTop: 10 },
  photo: { width: 68, height: 68, borderRadius: 12 },
  pdf: { alignItems: 'center', justifyContent: 'center', gap: 4, paddingHorizontal: 6 },
  document: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    borderRadius: 8,
    paddingHorizontal: 10,
    paddingVertical: 8,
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
  composer: { flexDirection: 'row', alignItems: 'flex-end', gap: 6, paddingHorizontal: 8, paddingTop: 8 },
  pill: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'flex-end',
    minHeight: 46,
    borderRadius: 23,
    paddingHorizontal: 4,
  },
  inside: { width: 40, height: 46, alignItems: 'center', justifyContent: 'center' },
  input: {
    flex: 1,
    minHeight: 46,
    maxHeight: 150,
    paddingHorizontal: 4,
    paddingVertical: 12,
    fontSize: 16,
    lineHeight: 21,
  },
  round: { width: 46, height: 46, borderRadius: 23, alignItems: 'center', justifyContent: 'center' },
  conversation: { flexDirection: 'row', alignItems: 'center', gap: 8, borderBottomWidth: StyleSheet.hairlineWidth },
  removeConversation: { width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },
})
