import { useCallback, useEffect, useLayoutEffect, useRef, useState, type RefObject } from 'react'
import {
  ChartBarBigIcon,
  CheckIcon,
  ContactRoundIcon,
  FileTextIcon,
  ImagesIcon,
  MicIcon,
  PencilIcon,
  PlusIcon,
  ReplyIcon,
  SendHorizonalIcon,
  XIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu'
import { useCurrentUser } from '@/features/auth/api'
import type { ChatMessage } from '@/lib/types'
import { cn } from '@/lib/utils'

import { MAX_CHAT_FILE_BYTES, MAX_CHAT_FILES, sendTyping, useChatActions } from './api'
import { composerDraft, publishDrafts, saveComposerDraft } from './composer-drafts'
import { ContactPickerDialog } from './contacts'
import { EmojiGifPicker } from './EmojiGifPicker'
import { showError } from './errors'
import { fileSize, replyText } from './format'
import { clipboardFiles, isChatMedia, prepareChatFiles } from './image-files'
import { PendingImage } from './images'
import { plainText } from './markup'
import { useMentionPicker, type MentionOption } from './mentions'
import { enqueueMessage, onDraftRequest } from './outbox'
import { PollDialog } from './poll'
import { ChatSendButton, VoiceRecorderBar } from './voice'
import { pauseVoice } from './voice-player'
import { canRecordVoice, useVoiceRecorder } from './voice-recorder'

const TYPING_EVERY_MS = 3_000
const COMPOSER_MAX_HEIGHT = 160
const FIELD_SIZING = typeof CSS !== 'undefined' && CSS.supports('field-sizing', 'content')

/**
 * Pole wiadomości jak w WhatsAppie: „+” (dokument, zdjęcia i filmy, kontakt, ankieta), emotki, tekst, a po prawej
 * mikrofon, który po wpisaniu treści zmienia się w „Wyślij”. Przy zmianie wysłanej wiadomości (`editing`) to samo pole
 * ma jej treść; szkic nowej wiadomości czeka i wraca po zapisaniu albo anulowaniu.
 */
export function Composer({
  conversationId,
  mentionable,
  replyTo,
  editing,
  meId,
  onCancel,
  onEditLast,
  pasteScope,
}: {
  conversationId: string
  mentionable: MentionOption[]
  replyTo: ChatMessage | null
  editing: ChatMessage | null
  meId: string
  /** Koniec odpowiadania albo zmieniania wiadomości. */
  onCancel: () => void
  /** Strzałka w górę w pustym polu: zmiana mojej ostatniej wiadomości. */
  onEditLast: () => void
  /** Skąd Ctrl+V ze zdjęciem trafia do wiadomości: cała strona (strona czatu) albo tylko okienko czatu w rogu. */
  pasteScope: 'page' | 'thread'
}) {
  // Pole startuje ze szkicu tej rozmowy: zwinięcie okienka albo przejście do innej rozmowy nic nie gubi.
  const [text, setText] = useState(() => (editing ? (editing.body ?? '') : composerDraft(conversationId).text))
  const [files, setFiles] = useState<File[]>(() => (editing ? [] : composerDraft(conversationId).files))
  const [preparing, setPreparing] = useState(false)
  const [dragging, setDragging] = useState(false)
  // Pliki z chwili kliknięcia: zdjęcia przygotowują się asynchronicznie, a w tym czasie lista może się zmienić.
  const filesRef = useRef(files)
  const input = useRef<HTMLTextAreaElement>(null)
  const row = useRef<HTMLDivElement>(null)
  const filePicker = useRef<HTMLInputElement>(null)
  const mediaPicker = useRef<HTMLInputElement>(null)
  const lastTyping = useRef(0)
  const me = useCurrentUser()
  const mentions = useMentionPicker(input, text, setText, mentionable)
  const { edit } = useChatActions()
  const [dialog, setDialog] = useState<'contact' | 'poll' | null>(null)
  const voice = useVoiceRecorder(voiceError)
  const recording = voice.phase !== 'idle'

  // „Usuń” przy niewysłanej wiadomości oddaje jej tekst do pola (gdy pole jest puste).
  useEffect(
    () =>
      onDraftRequest((target, body) => {
        if (target !== conversationId || editing) return
        setText((current) => (current.trim() ? current : body))
        input.current?.focus()
      }),
    [conversationId, editing],
  )

  // Zmiana wiadomości zaczyna z kursorem na końcu jej treści.
  useEffect(() => {
    const element = input.current
    if (!editing || !element) return
    element.focus()
    element.setSelectionRange(element.value.length, element.value.length)
  }, [editing])

  // „Odpowiedz” przenosi kursor do pola, żeby od razu pisać.
  useEffect(() => {
    if (replyTo) input.current?.focus()
  }, [replyTo])

  // Pole rośnie z treścią do kilku linii; pasek przewijania dopiero ponad nimi (inaczej stoją strzałki przy jednej linii).
  // Przeglądarka z `field-sizing: content` robi to sama w CSS. Liczenie w JS (wysokość `auto` i odczyt scrollHeight)
  // wymusza przy każdym znaku dwa pełne przeliczenia układu strony z całą rozmową, a to przy szybkim pisaniu
  // i trzymanym Backspace dawało lagi, więc zostaje tylko dla przeglądarek bez tej właściwości.
  useLayoutEffect(() => {
    const element = input.current
    if (!element || FIELD_SIZING) return
    element.style.height = 'auto'
    element.style.height = `${Math.min(element.scrollHeight, COMPOSER_MAX_HEIGHT)}px`
    element.style.overflowY = element.scrollHeight > COMPOSER_MAX_HEIGHT ? 'auto' : 'hidden'
  }, [text])

  useLayoutEffect(() => {
    filesRef.current = files
  }, [files])

  useEffect(() => {
    if (!editing) saveComposerDraft(conversationId, { text, files })
  }, [conversationId, text, files, editing])

  // Po wyjściu z rozmowy lista pokazuje przy niej „Szkic: …”.
  useEffect(() => publishDrafts, [])

  // Zdjęcia zmniejszają się przed dołączeniem, więc limit 10 MB liczy się już z mniejszych plików.
  const addFiles = useCallback(
    async (list: FileList | File[]) => {
      const incoming = Array.from(list)
      if (incoming.length === 0) return
      if (editing) {
        toast.error('Do wysłanej wiadomości nie dołączysz pliku', { description: 'Wyślij go w nowej wiadomości.' })
        return
      }
      if (filesRef.current.length + incoming.length > MAX_CHAT_FILES) {
        toast.error(`Do jednej wiadomości dołączysz najwyżej ${MAX_CHAT_FILES} plików`)
        return
      }
      setPreparing(true)
      let prepared: File[]
      try {
        prepared = await prepareChatFiles(incoming)
      } finally {
        setPreparing(false)
      }
      const next = [...filesRef.current, ...prepared]
      if (next.reduce((sum, file) => sum + file.size, 0) > MAX_CHAT_FILE_BYTES) {
        toast.error('Pliki jednej wiadomości mogą mieć razem najwyżej 10 MB', {
          description: 'Większe wyślij w kilku wiadomościach.',
        })
        return
      }
      filesRef.current = next
      setFiles(next)
    },
    [editing],
  )

  // Ctrl+V ze zrzutem albo skopiowanym zdjęciem działa też poza polem wiadomości (np. po kliknięciu w rozmowę).
  useEffect(() => {
    const onPaste = (event: ClipboardEvent) => {
      const target = event.target instanceof Element ? event.target : null
      if (target?.closest('input, textarea, select, [contenteditable="true"], [role="dialog"]')) return
      // W okienku w rogu zdjęcie wklejone gdzie indziej na stronie należy do tamtej strony, nie do czatu.
      if (pasteScope === 'thread' && !target?.closest('[data-chat-dock]')) return
      const pasted = event.clipboardData ? clipboardFiles(event.clipboardData) : []
      if (pasted.length === 0) return
      event.preventDefault()
      void addFiles(pasted)
      input.current?.focus()
    }
    document.addEventListener('paste', onPaste)
    return () => document.removeEventListener('paste', onPaste)
  }, [addFiles, pasteScope])

  // Emotka staje w miejscu kursora (albo zamiast zaznaczenia), a kursor za nią.
  const insertEmoji = (emoji: string) => {
    const element = input.current
    const start = element?.selectionStart ?? text.length
    const end = element?.selectionEnd ?? text.length
    const next = text.slice(0, start) + emoji + text.slice(end)
    setText(next)
    requestAnimationFrame(() => {
      if (!element) return
      const caret = start + emoji.length
      element.setSelectionRange(caret, caret)
    })
  }

  const author = { id: me.id, name: me.displayName, avatarUrl: me.avatar?.url ?? null }

  // GIF idzie od razu jako osobna wiadomość (jak w WhatsAppie); wpisany tekst i dołączone pliki zostają w polu.
  const sendGif = (file: File) => {
    enqueueMessage({
      conversationId,
      body: '',
      files: [file],
      mentions: [],
      replyTo,
      author,
    })
    onCancel()
  }

  const sendVoice = async () => {
    const recorded = await voice.finish()
    input.current?.focus()
    if (!recorded) {
      toast.message('Nagranie było za krótkie', { description: 'Mów po kliknięciu mikrofonu, a na koniec wyślij.' })
      return
    }
    enqueueMessage({
      conversationId,
      body: '',
      files: [recorded.file],
      voice: { durationMs: recorded.durationMs, waveform: recorded.waveform },
      mentions: [],
      replyTo,
      author,
    })
    onCancel()
  }

  const saveEdit = (message: ChatMessage) => {
    const body = text.trim()
    if (!body || edit.isPending) return
    if (body === message.body) {
      onCancel()
      return
    }
    edit.mutate(
      { messageId: message.id, body, mentions: mentions.tokens(body) },
      { onSuccess: onCancel, onError: showError('Nie udało się zmienić wiadomości') },
    )
  }

  // Wiadomość trafia do kolejki: od razu stoi w rozmowie, a wyjdzie, gdy będzie sieć (features/chat/outbox).
  const submit = () => {
    if (editing) {
      saveEdit(editing)
      return
    }
    const body = text.trim()
    if ((!body && files.length === 0) || preparing) return
    enqueueMessage({
      conversationId,
      body,
      files,
      mentions: mentions.tokens(body),
      replyTo,
      author,
    })
    setText('')
    setFiles([])
    onCancel()
    mentions.reset()
    lastTyping.current = 0
  }

  const quoted = editing ?? replyTo
  const empty = !text.trim() && files.length === 0

  return (
    <div
      className={cn('relative bg-muted px-2 py-1.5 sm:px-3', dragging && 'bg-chat-out')}
      onDragOver={(event) => {
        if (!event.dataTransfer.types.includes('Files')) return
        event.preventDefault()
        setDragging(true)
      }}
      onDragLeave={() => setDragging(false)}
      onDrop={(event) => {
        if (event.dataTransfer.files.length === 0) return
        event.preventDefault()
        setDragging(false)
        void addFiles(event.dataTransfer.files)
      }}
    >
      {quoted && (
        <div className="mb-1.5 flex items-center gap-2 rounded-lg border-l-4 border-chat-accent bg-card py-1.5 pr-1 pl-3 text-xs">
          {editing ? (
            <PencilIcon className="size-4 shrink-0 text-muted-foreground" />
          ) : (
            <ReplyIcon className="size-4 shrink-0 text-muted-foreground" />
          )}
          <span className="min-w-0 flex-1">
            <span className="block font-semibold text-chat-accent">
              {editing ? 'Zmiana wiadomości' : quoted.authorId === meId ? 'Ty' : (quoted.authorName ?? 'Ktoś')}
            </span>
            <span className="block truncate text-muted-foreground">{quotedText(quoted)}</span>
          </span>
          <Button
            variant="ghost"
            size="icon-sm"
            aria-label={editing ? 'Nie zmieniaj' : 'Nie odpowiadaj'}
            title={`${editing ? 'Nie zmieniaj' : 'Nie odpowiadaj'} (Esc)`}
            onClick={onCancel}
          >
            <XIcon />
          </Button>
        </div>
      )}
      {(files.length > 0 || preparing) && (
        <ul className="mb-1.5 flex flex-wrap items-center gap-1.5">
          {files.map((file, index) =>
            isChatMedia(file) ? (
              <PendingImage
                key={`${file.name}-${index}`}
                file={file}
                onRemove={() => setFiles(files.filter((_, i) => i !== index))}
              />
            ) : (
              <li
                key={`${file.name}-${index}`}
                className="flex max-w-60 items-center gap-1.5 rounded-lg bg-card py-1 pr-1 pl-2 text-xs"
              >
                <FileTextIcon className="size-3.5 shrink-0" />
                <span className="min-w-0 truncate">{file.name}</span>
                <span className="shrink-0 text-muted-foreground tabular-nums">{fileSize(file.size)}</span>
                <button
                  type="button"
                  aria-label={`Usuń ${file.name}`}
                  className="rounded p-0.5 hover:bg-muted"
                  onClick={() => setFiles(files.filter((_, i) => i !== index))}
                >
                  <XIcon className="size-3.5" />
                </button>
              </li>
            ),
          )}
          {preparing && <li className="loading-shimmer size-16 rounded-lg bg-card" aria-label="Przygotowuję zdjęcie" />}
        </ul>
      )}
      {recording && (
        <VoiceRecorderBar
          phase={voice.phase === 'idle' ? 'asking' : voice.phase}
          elapsedMs={voice.elapsedMs}
          levels={voice.levels}
          onCancel={() => {
            voice.cancel()
            input.current?.focus()
          }}
          onPause={voice.pause}
          onResume={voice.resume}
          onSend={() => void sendVoice()}
        />
      )}
      {/* Przy nagrywaniu pole zostaje na stronie (ukryte), żeby nie zgubić wpisanego tekstu ani kursora. */}
      <div ref={row} className={cn('relative flex items-end gap-1', recording && 'hidden')}>
        {mentions.list}
        <FilePicker picker={filePicker} onFiles={addFiles} />
        <FilePicker picker={mediaPicker} accept="image/*,video/mp4,video/quicktime,video/webm" onFiles={addFiles} />
        {!editing && (
          <DropdownMenu>
            <DropdownMenuTrigger
              render={
                <Button
                  variant="ghost"
                  size="icon-lg"
                  className="group/attach size-10 rounded-full text-muted-foreground [&_svg:not([class*='size-'])]:size-5"
                  aria-label="Dołącz"
                  title="Dołącz (zrzut ekranu wkleisz też przez Ctrl+V)"
                />
              }
            >
              <PlusIcon className="transition-transform duration-150 ease-snappy group-data-popup-open/attach:rotate-45 motion-reduce:transition-none" />
            </DropdownMenuTrigger>
            <DropdownMenuContent side="top" sideOffset={8} className="w-52">
              <DropdownMenuItem className="gap-2.5 py-1.5" onClick={() => filePicker.current?.click()}>
                <FileTextIcon className="text-violet-600 dark:text-violet-400" />
                Dokument
              </DropdownMenuItem>
              <DropdownMenuItem className="gap-2.5 py-1.5" onClick={() => mediaPicker.current?.click()}>
                <ImagesIcon className="text-sky-600 dark:text-sky-400" />
                Zdjęcia i filmy
              </DropdownMenuItem>
              <DropdownMenuItem className="gap-2.5 py-1.5" onClick={() => setDialog('contact')}>
                <ContactRoundIcon className="text-teal-600 dark:text-teal-400" />
                Kontakt
              </DropdownMenuItem>
              <DropdownMenuItem className="gap-2.5 py-1.5" onClick={() => setDialog('poll')}>
                <ChartBarBigIcon className="text-amber-600 dark:text-amber-400" />
                Ankieta
              </DropdownMenuItem>
            </DropdownMenuContent>
          </DropdownMenu>
        )}
        <EmojiGifPicker anchor={row} returnFocus={input} onEmoji={insertEmoji} onGif={editing ? undefined : sendGif} />
        <textarea
          ref={input}
          rows={1}
          autoFocus
          value={text}
          placeholder="Wpisz wiadomość"
          aria-label="Wiadomość"
          onChange={(event) => {
            setText(event.target.value)
            mentions.update(event.target.value, event.target.selectionStart)
            const now = Date.now()
            if (!editing && event.target.value.trim() && now - lastTyping.current > TYPING_EVERY_MS) {
              lastTyping.current = now
              sendTyping(conversationId)
            }
          }}
          onSelect={(event) => mentions.update(event.currentTarget.value, event.currentTarget.selectionStart)}
          onBlur={() => mentions.update('', 0)}
          aria-expanded={mentions.open}
          onKeyDown={(event) => {
            if (event.nativeEvent.isComposing || mentions.onKeyDown(event)) return
            if (event.key === 'Escape' && quoted) {
              event.preventDefault()
              onCancel()
              return
            }
            if (event.key === 'ArrowUp' && empty && !quoted) {
              event.preventDefault()
              onEditLast()
              return
            }
            if (event.key === 'Enter' && !event.shiftKey) {
              event.preventDefault()
              submit()
            }
          }}
          onPaste={(event) => {
            const pasted = clipboardFiles(event.clipboardData)
            if (pasted.length > 0) {
              event.preventDefault()
              void addFiles(pasted)
            }
          }}
          className="max-h-40 min-h-10 flex-1 resize-none field-sizing-content overflow-y-auto rounded-lg bg-card px-3.5 py-2.5 text-[0.9rem] leading-snug outline-none placeholder:text-muted-foreground focus-visible:ring-1 focus-visible:ring-ring/40"
        />
        {empty && !editing && canRecordVoice() ? (
          <Button
            variant="ghost"
            size="icon-lg"
            className="size-10 rounded-full text-muted-foreground [&_svg:not([class*='size-'])]:size-5"
            aria-label="Nagraj wiadomość głosową"
            title="Nagraj wiadomość głosową"
            onClick={() => {
              pauseVoice()
              void voice.start()
            }}
          >
            <MicIcon />
          </Button>
        ) : (
          <ChatSendButton
            label={editing ? 'Zapisz zmianę' : 'Wyślij'}
            disabled={preparing || empty}
            loading={edit.isPending}
            onClick={submit}
          >
            {editing ? <CheckIcon /> : <SendHorizonalIcon />}
          </ChatSendButton>
        )}
      </div>
      <ContactPickerDialog
        conversationId={conversationId}
        open={dialog === 'contact'}
        onOpenChange={(open) => setDialog(open ? 'contact' : null)}
      />
      <PollDialog
        conversationId={conversationId}
        open={dialog === 'poll'}
        onOpenChange={(open) => setDialog(open ? 'poll' : null)}
      />
    </div>
  )
}

const voiceError = (message: string) => void toast.error('Nie udało się nagrać wiadomości', { description: message })

function quotedText(message: ChatMessage): string {
  const first = message.attachments[0]
  return plainText(
    replyText({
      preview: message.body,
      attachmentCount: message.attachments.length,
      retracted: message.retracted,
      attachmentKind: first?.kind ?? null,
      durationMs: first?.durationMs ?? null,
    }),
  )
}

function FilePicker({
  picker,
  accept,
  onFiles,
}: {
  picker: RefObject<HTMLInputElement | null>
  accept?: string
  onFiles: (files: File[]) => Promise<void>
}) {
  return (
    <input
      ref={picker}
      type="file"
      multiple
      accept={accept}
      className="hidden"
      onChange={(event) => {
        if (event.target.files) void onFiles(Array.from(event.target.files))
        event.target.value = ''
      }}
    />
  )
}
