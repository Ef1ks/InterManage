import { File } from 'expo-file-system'
import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { router } from 'expo-router'
import { useCallback, useEffect, useRef, useState } from 'react'
import {
  ActivityIndicator,
  Alert,
  Animated,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
  type GestureResponderEvent,
  type TextInputInstance,
} from 'react-native'

import { MentionList, useMentions, type MentionOption } from '@/components/chat-mentions'
import { isMedia, useVideoThumbnail } from '@/components/chat-media'
import { ReplyBar, replyOf } from '@/components/chat-message-actions'
import { RecordingBar } from '@/components/chat-voice'
import { GifPicker } from '@/components/GifPicker'
import {
  ArrowUpIcon,
  CameraIcon,
  CheckIcon,
  CloseIcon,
  ContactIcon,
  FileIcon,
  ImageIcon,
  LockIcon,
  MicIcon,
  PlayIcon,
  PlusIcon,
  PollIcon,
  SendIcon,
  SparklesIcon,
  VideoIcon,
} from '@/components/icons'
import { OptionSheet, type SheetOption } from '@/components/OptionSheet'
import { showError, showSnack } from '@/components/Snackbar'
import { useAuth } from '@/lib/auth'
import { sendTyping, useChatActions } from '@/lib/chat'
import { chatDraft, onDraftRequest, saveChatDraft } from '@/lib/chat-drafts'
import { MAX_CHAT_FILE_BYTES, MAX_CHAT_FILES } from '@/lib/chat-files'
import { fileSize } from '@/lib/chat-format'
import { pickDocuments, pickMedia, type PickedFile, type PickedFiles, type PickedImage } from '@/lib/chat-images'
import { enqueueMessage } from '@/lib/chat-outbox'
import type { ChatColors } from '@/lib/chat-themes'
import { useVoiceRecorder } from '@/lib/chat-voice'
import type { Theme } from '@/lib/theme'
import type { ChatMessage, ChatReply } from '@/lib/types'

const TYPING_EVERY_MS = 3_000
const MAX_TEXT = 4000
/** Tyle punktów w lewo rezygnuje z nagrania, a tyle w górę puszcza palec wolno. */
const CANCEL_AT = 96
const LOCK_AT = 72

const sizeOf = (file: PickedFile) => {
  if (file.sizeBytes) return file.sizeBytes
  try {
    return new File(file.uri).size ?? 0
  } catch {
    return 0
  }
}

/**
 * Pole wiadomości jak w WhatsAppie: „+” dołącza pliki, kontakt i ankietę, aparat jest pod ręką, a okrągły przycisk
 * nagrywa głos (przytrzymanie: puszczenie wysyła, w lewo rezygnuje, w górę nagrywa bez trzymania; dotknięcie od razu
 * nagrywa bez trzymania) albo wysyła, gdy jest co.
 */
export function Composer({
  conversationId,
  theme: t,
  colors: c,
  bottom,
  options,
  reply,
  onReplyDone,
  onSent,
}: {
  conversationId: string
  theme: Theme
  colors: ChatColors
  bottom: number
  options: MentionOption[]
  reply: ChatReply | null
  onReplyDone: () => void
  /** Moja wiadomość weszła do rozmowy: lista zjeżdża na dół. */
  onSent: () => void
}) {
  const { me } = useAuth()
  const mention = useMentions(options, chatDraft(conversationId))
  const [files, setFiles] = useState<PickedFile[]>([])
  const [picking, setPicking] = useState(false)
  const [uploading, setUploading] = useState(false)
  const [attachOpen, setAttachOpen] = useState(false)
  const [gifOpen, setGifOpen] = useState(false)
  const [selection, setSelection] = useState<{ start: number; end: number } | undefined>(undefined)
  const input = useRef<TextInputInstance>(null)
  const lastTyping = useRef(0)
  const text = mention.text
  const hasContent = !!text.trim() || files.length > 0
  const busy = uploading || picking

  useEffect(() => saveChatDraft(conversationId, text), [conversationId, text])

  // Tekst usuniętej, niewysłanej wiadomości wraca do pola, o ile nic w nim nie ma.
  const changeText = mention.change
  useEffect(
    () =>
      onDraftRequest((id, body) => {
        if (id === conversationId && !text.trim()) changeText(body)
      }),
    [conversationId, text, changeText],
  )

  // „Odpowiedz” od razu otwiera klawiaturę (chwilę później, bo menu wiadomości jeszcze się zamyka).
  const replyId = reply?.id
  useEffect(() => {
    if (!replyId) return
    const timer = setTimeout(() => input.current?.focus(), 150)
    return () => clearTimeout(timer)
  }, [replyId])

  const enqueue = (message: Pick<Parameters<typeof enqueueMessage>[0], 'body' | 'mentions' | 'files' | 'voice'>) => {
    if (!me) return Promise.resolve()
    onReplyDone()
    onSent()
    return enqueueMessage({
      ...message,
      conversationId,
      replyTo: reply,
      author: { id: me.id, name: me.displayName, avatarUrl: me.avatar?.url ?? null },
    })
  }

  const submit = () => {
    const body = text.trim()
    if (!hasContent || busy) return
    // Pole czyści się od razu, a wiadomość trafia do kolejki: stoi w rozmowie i wyjdzie, gdy będzie sieć.
    const sent = { body, mentions: mention.tokens(body), files }
    mention.reset()
    setFiles([])
    setSelection(undefined)
    lastTyping.current = 0
    // Kopiowanie plików do kolejki trwa chwilę; w tym czasie przycisk czeka.
    setUploading(files.length > 0)
    enqueue(sent)
      .catch(() => {
        mention.change(body)
        setFiles(sent.files)
        Alert.alert('Nie udało się dodać wiadomości do wysłania')
      })
      .finally(() => setUploading(false))
  }

  const add = (picked: PickedFiles, denied: string) => {
    if (picked === null) {
      Alert.alert('Brak zgody', denied)
      return
    }
    const next: PickedFile[] = [...files]
    let bytes = next.reduce((sum, file) => sum + sizeOf(file), 0)
    let left = 0
    for (const file of picked.files) {
      const size = sizeOf(file)
      if (next.length >= MAX_CHAT_FILES || bytes + size > MAX_CHAT_FILE_BYTES) {
        left += 1
        continue
      }
      bytes += size
      next.push({ ...file, sizeBytes: size })
    }
    setFiles(next)
    if (picked.tooLarge.length > 0) {
      Alert.alert('Plik jest za duży', `Najwyżej 10 MB: ${picked.tooLarge.join(', ')}`)
    } else if (left > 0) {
      Alert.alert(
        next.length >= MAX_CHAT_FILES
          ? `Do jednej wiadomości dołączysz najwyżej ${MAX_CHAT_FILES} plików`
          : 'Pliki jednej wiadomości mogą mieć razem najwyżej 10 MB',
        'Większe wyślij w kilku wiadomościach.',
      )
    }
  }

  const pick = (run: (limit: number) => Promise<PickedFiles>, denied: string) => {
    const free = MAX_CHAT_FILES - files.length
    if (free <= 0) {
      Alert.alert(`Do jednej wiadomości dołączysz najwyżej ${MAX_CHAT_FILES} plików`)
      return
    }
    setPicking(true)
    run(free)
      .then((picked) => add(picked, denied))
      .catch(() => Alert.alert('Nie udało się dołączyć pliku'))
      .finally(() => setPicking(false))
  }

  const PHOTOS = 'Zezwól aplikacji na zdjęcia w ustawieniach telefonu.'
  const CAMERA = 'Zezwól aplikacji na aparat w ustawieniach telefonu.'
  const takePhoto = () => pick((limit) => pickMedia('camera', limit), CAMERA)
  const attachOptions: SheetOption[] = [
    {
      label: 'Zdjęcia i filmy',
      icon: (color) => <ImageIcon color={color} size={20} />,
      opens: true,
      onPress: () => pick((limit) => pickMedia('library', limit), PHOTOS),
    },
    { label: 'Aparat', icon: (color) => <CameraIcon color={color} size={20} />, opens: true, onPress: takePhoto },
    {
      label: 'Nagraj film',
      detail: 'Do minuty',
      icon: (color) => <VideoIcon color={color} size={20} />,
      opens: true,
      onPress: () => pick((limit) => pickMedia('video', limit), CAMERA),
    },
    {
      label: 'Dokument',
      icon: (color) => <FileIcon color={color} size={20} />,
      opens: true,
      onPress: () => pick(pickDocuments, ''),
    },
    {
      label: 'Kontakt',
      icon: (color) => <ContactIcon color={color} size={20} />,
      onPress: () => router.push({ pathname: '/chat/contact', params: { id: conversationId } }),
    },
    {
      label: 'Ankieta',
      icon: (color) => <PollIcon color={color} size={20} />,
      onPress: () => router.push({ pathname: '/chat/poll', params: { id: conversationId } }),
    },
    {
      label: 'GIF',
      icon: (color) => <SparklesIcon color={color} size={20} />,
      opens: true,
      onPress: () => setGifOpen(true),
    },
  ]

  // GIF idzie od razu jako osobna wiadomość (jak w WhatsAppie); wpisany tekst i pliki zostają w polu.
  const sendGif = (gif: PickedImage) =>
    void enqueue({ body: '', mentions: [], files: [gif] }).catch(() =>
      Alert.alert('Nie udało się dodać GIF-a do wysłania'),
    )

  // ---------------------------------------------------------------- nagrywanie głosu

  const onVoiceError = useCallback((title: string, detail?: string) => Alert.alert(title, detail), [])
  const voice = useVoiceRecorder(onVoiceError)
  const recording = voice.phase === 'idle' ? null : voice.phase
  const [holding, setHolding] = useState(false)
  const grabbed = useRef<{ x: number; y: number } | null>(null)
  const [drag] = useState(() => new Animated.ValueXY())

  const letGo = () => {
    grabbed.current = null
    setHolding(false)
    Animated.spring(drag, { toValue: { x: 0, y: 0 }, useNativeDriver: true, bounciness: 0, speed: 24 }).start()
  }
  const sendVoice = async () => {
    const made = await voice.finish()
    if (!made) {
      showSnack('Nagranie było za krótkie', { detail: 'Przytrzymaj mikrofon i mów, a potem puść.' })
      return
    }
    const file = { uri: made.uri, name: 'glosowa.m4a', type: 'audio/mp4' }
    enqueue({
      body: '',
      mentions: [],
      files: [file],
      voice: { durationMs: made.durationMs, waveform: made.waveform },
    }).catch(() => Alert.alert('Nie udało się dodać nagrania do wysłania'))
  }
  const startHolding = (event: GestureResponderEvent) => {
    if (hasContent || recording || busy) return
    grabbed.current = { x: event.nativeEvent.pageX, y: event.nativeEvent.pageY }
    setHolding(true)
    void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => undefined)
    void voice.start()
  }
  const onHoldMove = (event: GestureResponderEvent) => {
    const from = grabbed.current
    if (!from) return
    const x = Math.min(0, event.nativeEvent.pageX - from.x)
    const y = Math.min(0, event.nativeEvent.pageY - from.y)
    if (x < -CANCEL_AT) {
      letGo()
      void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium).catch(() => undefined)
      voice.cancel()
    } else if (y < -LOCK_AT) {
      letGo()
      void Haptics.selectionAsync().catch(() => undefined)
    } else {
      // Jeden kierunek naraz: ten, w który palec poszedł dalej.
      drag.setValue(Math.abs(x) >= Math.abs(y) ? { x, y: 0 } : { x: 0, y })
    }
  }
  const onHoldEnd = () => {
    if (!grabbed.current) return
    letGo()
    // Mikrofon jeszcze się włącza: nagranie idzie dalej bez trzymania i czeka na „Wyślij”.
    if (voice.phase === 'recording') void sendVoice()
  }
  const onRound = () => {
    if (recording) void sendVoice()
    else if (hasContent) submit()
    else if (!busy) void voice.start()
  }

  const sends = hasContent || (!!recording && !holding)
  return (
    <View>
      <MentionList
        options={mention.found}
        theme={t}
        onChoose={(option) => {
          const position = mention.choose(option)
          setSelection({ start: position, end: position })
        }}
      />
      {reply ? (
        <ReplyBar reply={reply} editing={false} meId={me?.id ?? ''} colors={c} theme={t} onCancel={onReplyDone} />
      ) : null}
      {files.length > 0 ? (
        <ScrollView
          horizontal
          showsHorizontalScrollIndicator={false}
          keyboardShouldPersistTaps="always"
          style={{ flexGrow: 0 }}
          contentContainerStyle={styles.pendingList}
        >
          {files.map((file) => (
            <PendingFile
              key={file.uri}
              file={file}
              theme={t}
              onRemove={() => setFiles((current) => current.filter((item) => item !== file))}
            />
          ))}
        </ScrollView>
      ) : null}
      <View style={[styles.composer, { paddingBottom: Math.max(bottom, 8) }]}>
        <View style={{ flex: 1 }}>
          <View
            style={[styles.pill, { backgroundColor: t.card }]}
            accessibilityElementsHidden={!!recording}
            importantForAccessibility={recording ? 'no-hide-descendants' : 'auto'}
          >
            <Pressable
              accessibilityRole="button"
              accessibilityLabel="Dołącz"
              onPress={() => setAttachOpen(true)}
              disabled={busy}
              style={({ pressed }) => [styles.inside, { opacity: pressed ? 0.6 : 1 }]}
            >
              {picking ? (
                <ActivityIndicator color={t.mutedText} size="small" />
              ) : (
                <PlusIcon color={t.mutedText} size={24} />
              )}
            </Pressable>
            <TextInput
              ref={input}
              value={text}
              selection={selection}
              onSelectionChange={(event) => {
                setSelection(undefined)
                mention.setCaret(event.nativeEvent.selection.end)
              }}
              onChangeText={(value) => {
                mention.change(value)
                const now = Date.now()
                if (value.trim() && now - lastTyping.current > TYPING_EVERY_MS) {
                  lastTyping.current = now
                  sendTyping(conversationId)
                }
              }}
              placeholder={files.length > 0 ? 'Dodaj podpis' : 'Napisz wiadomość'}
              placeholderTextColor={t.mutedText}
              multiline
              maxLength={MAX_TEXT}
              style={[styles.input, { color: t.text }]}
            />
            {hasContent ? null : (
              <Pressable
                accessibilityRole="button"
                accessibilityLabel="Zrób zdjęcie"
                onPress={takePhoto}
                disabled={busy}
                style={({ pressed }) => [styles.inside, { opacity: pressed ? 0.6 : 1 }]}
              >
                <CameraIcon color={t.mutedText} size={22} />
              </Pressable>
            )}
          </View>
          {recording ? (
            // Na wierzchu pola, a nie zamiast niego: klawiatura zostaje i mikrofon nie ucieka spod palca.
            <View style={StyleSheet.absoluteFill}>
              <RecordingBar
                phase={recording}
                elapsedMs={voice.elapsedMs}
                levels={voice.levels}
                holding={holding}
                theme={t}
                onCancel={voice.cancel}
                onPause={voice.pause}
                onResume={voice.resume}
              />
            </View>
          ) : null}
        </View>
        <View>
          {holding ? (
            <View pointerEvents="none" style={[styles.lock, { backgroundColor: t.card }]}>
              <LockIcon color={t.mutedText} size={18} />
              <ArrowUpIcon color={t.mutedText} size={16} />
            </View>
          ) : null}
          <Animated.View style={{ transform: [...drag.getTranslateTransform(), { scale: holding ? 1.25 : 1 }] }}>
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={sends ? 'Wyślij' : 'Nagraj wiadomość głosową'}
              accessibilityHint={sends ? undefined : 'Dotknij, żeby nagrywać, albo przytrzymaj i puść, żeby wysłać'}
              onPress={onRound}
              onLongPress={startHolding}
              delayLongPress={180}
              onTouchMove={onHoldMove}
              onTouchEnd={onHoldEnd}
              onTouchCancel={onHoldEnd}
              disabled={uploading}
              style={({ pressed }) => [
                styles.round,
                { backgroundColor: c.accent },
                pressed && !holding ? { transform: [{ scale: 0.95 }] } : null,
              ]}
            >
              {uploading ? (
                <ActivityIndicator color={c.accentText} />
              ) : sends ? (
                <SendIcon color={c.accentText} size={20} />
              ) : (
                <MicIcon color={c.accentText} size={22} />
              )}
            </Pressable>
          </Animated.View>
        </View>
      </View>
      <OptionSheet visible={attachOpen} title="Dołącz" options={attachOptions} onClose={() => setAttachOpen(false)} />
      <GifPicker visible={gifOpen} onClose={() => setGifOpen(false)} onPick={sendGif} />
    </View>
  )
}

/** Plik czekający na wysłanie: miniatura zdjęcia i filmu albo nazwa dokumentu, „×” go zdejmuje. */
function PendingFile({ file, theme: t, onRemove }: { file: PickedFile; theme: Theme; onRemove: () => void }) {
  const video = file.type.startsWith('video/')
  const thumbnail = useVideoThumbnail(video ? file.uri : null)
  return (
    <View>
      {isMedia(file.type) ? (
        <View style={[styles.pending, { backgroundColor: t.muted }]}>
          <Image source={video ? thumbnail : { uri: file.uri }} contentFit="cover" style={styles.pendingImage} />
          {video ? (
            <View style={styles.pendingPlay}>
              <PlayIcon color="#fff" fill="#fff" size={14} />
            </View>
          ) : null}
        </View>
      ) : (
        <View style={[styles.pendingDocument, { backgroundColor: t.card }]}>
          <FileIcon color={t.mutedText} size={22} />
          <View style={{ flexShrink: 1 }}>
            <Text numberOfLines={1} style={{ color: t.text, fontSize: 13.5, fontWeight: '500' }}>
              {file.name}
            </Text>
            <Text style={{ color: t.mutedText, fontSize: 12 }}>{fileSize(file.sizeBytes ?? 0)}</Text>
          </View>
        </View>
      )}
      <Pressable
        onPress={onRemove}
        accessibilityRole="button"
        accessibilityLabel={`Usuń z wiadomości: ${file.name}`}
        hitSlop={10}
        style={[styles.pendingRemove, { backgroundColor: t.text }]}
      >
        <CloseIcon color={t.background} size={14} strokeWidth={2.5} />
      </Pressable>
    </View>
  )
}

/** Zmiana wysłanej wiadomości: osobne pole, więc szkic nowej czeka w tym czasie i wraca. */
export function EditComposer({
  message,
  theme: t,
  colors: c,
  bottom,
  options,
  onDone,
}: {
  message: ChatMessage
  theme: Theme
  colors: ChatColors
  bottom: number
  options: MentionOption[]
  onDone: () => void
}) {
  const { me } = useAuth()
  const { edit } = useChatActions()
  const mention = useMentions(options, message.body ?? '')
  const [selection, setSelection] = useState<{ start: number; end: number } | undefined>(undefined)
  const input = useRef<TextInputInstance>(null)
  useEffect(() => {
    const timer = setTimeout(() => input.current?.focus(), 150)
    return () => clearTimeout(timer)
  }, [])
  const body = mention.text.trim()
  // Podpis pod zdjęciem można skasować, a sama wiadomość musi zostać z treścią.
  const canSave = (!!body || message.attachments.length > 0) && !edit.isPending
  const save = () => {
    if (body === (message.body ?? '')) {
      onDone()
      return
    }
    edit.mutate(
      { messageId: message.id, body, mentions: mention.tokens(body) },
      { onSuccess: onDone, onError: showError('Nie udało się zmienić wiadomości') },
    )
  }
  return (
    <View>
      <MentionList
        options={mention.found}
        theme={t}
        onChoose={(option) => {
          const position = mention.choose(option)
          setSelection({ start: position, end: position })
        }}
      />
      <ReplyBar reply={replyOf(message)} editing meId={me?.id ?? ''} colors={c} theme={t} onCancel={onDone} />
      <View style={[styles.composer, { paddingBottom: Math.max(bottom, 8) }]}>
        <View style={[styles.pill, { flex: 1, backgroundColor: t.card, paddingLeft: 14 }]}>
          <TextInput
            ref={input}
            value={mention.text}
            selection={selection}
            onSelectionChange={(event) => {
              setSelection(undefined)
              mention.setCaret(event.nativeEvent.selection.end)
            }}
            onChangeText={mention.change}
            placeholder="Treść wiadomości"
            placeholderTextColor={t.mutedText}
            multiline
            maxLength={MAX_TEXT}
            style={[styles.input, { color: t.text }]}
          />
        </View>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel="Zapisz zmianę"
          onPress={save}
          disabled={!canSave}
          style={({ pressed }) => [
            styles.round,
            { backgroundColor: c.accent, opacity: canSave || edit.isPending ? 1 : 0.4 },
            pressed ? { transform: [{ scale: 0.95 }] } : null,
          ]}
        >
          {edit.isPending ? (
            <ActivityIndicator color={c.accentText} />
          ) : (
            <CheckIcon color={c.accentText} size={22} strokeWidth={2.5} />
          )}
        </Pressable>
      </View>
    </View>
  )
}

const styles = StyleSheet.create({
  composer: { flexDirection: 'row', alignItems: 'flex-end', gap: 6, paddingHorizontal: 8, paddingTop: 4 },
  pill: { flexDirection: 'row', alignItems: 'flex-end', minHeight: 46, borderRadius: 23, paddingHorizontal: 2 },
  inside: { width: 42, height: 46, alignItems: 'center', justifyContent: 'center' },
  input: {
    flex: 1,
    minHeight: 46,
    maxHeight: 150,
    paddingHorizontal: 2,
    paddingVertical: 12,
    fontSize: 16,
    lineHeight: 21,
  },
  round: { width: 46, height: 46, borderRadius: 23, alignItems: 'center', justifyContent: 'center' },
  lock: {
    position: 'absolute',
    bottom: 64,
    left: 3,
    width: 40,
    paddingVertical: 10,
    gap: 6,
    borderRadius: 20,
    alignItems: 'center',
    boxShadow: '0 2px 8px rgba(0, 0, 0, 0.18)',
  },
  pendingList: { gap: 12, paddingHorizontal: 14, paddingTop: 10, paddingBottom: 6 },
  pending: { width: 68, height: 68, borderRadius: 12, overflow: 'hidden' },
  pendingImage: { width: 68, height: 68 },
  pendingPlay: {
    ...StyleSheet.absoluteFill,
    alignItems: 'center',
    justifyContent: 'center',
    backgroundColor: 'rgba(0,0,0,0.25)',
  },
  pendingDocument: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    height: 68,
    maxWidth: 200,
    borderRadius: 12,
    paddingHorizontal: 12,
  },
  pendingRemove: {
    position: 'absolute',
    top: -6,
    right: -6,
    width: 22,
    height: 22,
    borderRadius: 11,
    alignItems: 'center',
    justifyContent: 'center',
  },
})
