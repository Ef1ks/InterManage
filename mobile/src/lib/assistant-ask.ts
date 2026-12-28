import type { QueryClient } from '@tanstack/react-query'
import { AppState } from 'react-native'

import { api, ApiError, filePart, readStored, writeStored } from './api'
import type { CodeRow } from './assistant-codes'
import {
  assistantPath,
  conversationKey,
  fetchConversation,
  remember,
  statusKey,
  type AssistantFile,
  type AssistantReply,
} from './assistant'
import { newClientId } from './chat-outbox'

/*
 * Pytanie do asystenta, które przeżywa zgaszony ekran. System zrywa wtedy połączenie, ale serwer liczy odpowiedź dalej,
 * więc pytanie ma własny numer: po powrocie telefon pyta serwer, co się z nim stało, zamiast pokazywać błąd. Pytanie
 * trzyma moduł, a nie ekran, więc wyjście z asystenta też go nie gubi. Po zamknięciu całej aplikacji zostaje w telefonie
 * sam numer, a treść oddaje serwer.
 */

/** To, co wraca do pola tekstu, gdy odpowiedzi nie będzie. */
type Draft = { typed: string; codes: CodeRow[]; files: AssistantFile[]; clicked: boolean }

export type Asked = Draft & {
  requestId: string
  text: string
  conversationId: string | null
  /** Rozmowa z odpowiedzią. */
  result: Promise<string>
}

type QuestionState = {
  requestId: string
  status: 'RUNNING' | 'DONE' | 'FAILED'
  question: string
  conversationId: string | null
  error: string | null
}

const STORED_KEY = 'intermanage.assistantQuestion'
/** Odpowiedź to kilka rund modelu i narzędzi, ze zdjęciami jeszcze odczyt etykiety. */
const ASK_TIMEOUT_MS = 180_000
const CHECK_MS = 2_000
/** Tyle sprawdzeń bez połączenia z rzędu, zanim pokażemy błąd. */
const MAX_OFFLINE = 5
/** Serwer nie zna pytania przez tyle sprawdzeń: nie doszło, wysyłamy jeszcze raz (dłużej, gdy wysyłka może trwać). */
const ABSENT_CHECKS = 3
const ABSENT_WHILE_SENDING = 15
/** Później brak pytania na serwerze może znaczyć jego restart, a wtedy ponowienie zapytałoby drugi raz. */
const RESEND_MS = 10 * 60_000

const asked = new Map<string, Asked>()
const owner = (userId: string, storeId: string) => `${userId}|${storeId}`

/** Zerwane połączenie albo pośrednik przed serwerem: samo pytanie mogło dojść. */
const isLost = (error: unknown) =>
  error instanceof ApiError &&
  (error.status === 0 || error.status === 502 || error.status === 504 || (error.status >= 520 && error.status <= 524))

const wait = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms))

function untilActive() {
  if (AppState.currentState === 'active') return Promise.resolve()
  return new Promise<void>((resolve) => {
    const subscription = AppState.addEventListener('change', (state) => {
      if (state !== 'active') return
      subscription.remove()
      resolve()
    })
  })
}

const questionStates = (storeId: string) => api<QuestionState[]>(`${assistantPath(storeId)}/questions`)

type Sent = { requestId: string; question: string; conversationId: string | null; files: AssistantFile[] }

function post(storeId: string, { files, ...body }: Sent) {
  const url = `${assistantPath(storeId)}/ask`
  if (files.length === 0) {
    return api<AssistantReply>(url, { method: 'POST', json: body, timeoutMs: ASK_TIMEOUT_MS })
  }
  const form = new FormData()
  form.append('question', body.question)
  form.append('requestId', body.requestId)
  if (body.conversationId) form.append('conversationId', body.conversationId)
  files.forEach((file) => form.append('files', filePart(file.uri, file.name, file.type)))
  return api<AssistantReply>(url, { method: 'POST', form, timeoutMs: ASK_TIMEOUT_MS })
}

/** Wysyła pytanie i czeka na odpowiedź, także przez zerwane połączenie. */
function deliver(queryClient: QueryClient, storeId: string, sent: Sent) {
  const sentAt = Date.now()
  return new Promise<string>((resolve, reject) => {
    let settled = false
    let following = false
    let sending = true
    let lost: unknown = new ApiError(
      'Połączenie zostało przerwane, a serwer nie zna tego pytania. Wyślij je ponownie.',
      0,
    )

    const finish = (settle: () => void) => {
      if (settled) return
      settled = true
      subscription.remove()
      settle()
    }
    const answered = (reply: AssistantReply) =>
      finish(() => {
        remember(queryClient, storeId, reply)
        resolve(reply.conversation.id)
      })

    const follow = async () => {
      if (following) return
      following = true
      let offline = 0
      let absent = 0
      let resent = false
      while (!settled) {
        await untilActive()
        try {
          const state = (await questionStates(storeId)).find(({ requestId }) => requestId === sent.requestId)
          offline = 0
          if (state?.status === 'DONE' && state.conversationId) {
            const id = state.conversationId
            await loadConversation(queryClient, storeId, id)
            finish(() => resolve(id))
            return
          }
          if (state?.status === 'FAILED') throw new ApiError(state.error ?? 'Spróbuj ponownie.', 503)
          absent = state ? 0 : absent + 1
          if (absent >= (sending ? ABSENT_WHILE_SENDING : ABSENT_CHECKS)) {
            if (resent || Date.now() - sentAt > RESEND_MS) throw lost
            resent = true
            absent = 0
            answered(await post(storeId, sent))
            return
          }
        } catch (error) {
          if (!isLost(error) || error === lost || ++offline >= MAX_OFFLINE) {
            // Starszy serwer nie zna numerów pytań: zostaje pierwotny błąd połączenia.
            finish(() => reject(error instanceof ApiError && error.status === 404 ? lost : error))
            return
          }
        }
        await wait(CHECK_MS)
      }
    }

    // Po powrocie na ekran stare połączenie bywa martwe i milczy aż do limitu czasu, więc pytamy obok niego.
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') void follow()
    })
    post(storeId, sent).then(answered, (error: unknown) => {
      sending = false
      if (isLost(error)) {
        lost = error
        void follow()
      } else {
        finish(() => reject(error))
      }
    })
  })
}

/** Rozmowa z gotową odpowiedzią trafia do pamięci przed pokazaniem, żeby pytanie nie mignęło. */
async function loadConversation(queryClient: QueryClient, storeId: string, id: string) {
  try {
    queryClient.setQueryData(conversationKey(storeId, id), await fetchConversation(storeId, id))
  } catch {
    // Ekran wczyta ją sam i pokaże swój błąd.
    void queryClient.invalidateQueries({ queryKey: conversationKey(storeId, id) })
  }
}

function keep(queryClient: QueryClient, userId: string, storeId: string, question: Asked) {
  asked.set(owner(userId, storeId), question)
  // Wynik może przyjść, gdy ekranu nie ma; odbierze go po powrocie.
  question.result
    .catch(() => undefined)
    .finally(() => void queryClient.invalidateQueries({ queryKey: statusKey(storeId) }))
  return question
}

export function askAssistant(
  queryClient: QueryClient,
  userId: string,
  storeId: string,
  text: string,
  conversationId: string | null,
  draft: Draft,
): Asked {
  const requestId = newClientId()
  writeStored(STORED_KEY, `${owner(userId, storeId)}|${requestId}`)
  const result = deliver(queryClient, storeId, { requestId, question: text, conversationId, files: draft.files })
  return keep(queryClient, userId, storeId, { ...draft, requestId, text, conversationId, result })
}

/** Pytanie bez odebranej odpowiedzi, zadane przed wyjściem z ekranu. */
export const askedQuestion = (userId: string, storeId: string) => asked.get(owner(userId, storeId)) ?? null

/** Ekran pokazał odpowiedź albo błąd. */
export function forgetQuestion(userId: string, storeId: string, question: Asked) {
  if (askedQuestion(userId, storeId) !== question) return
  asked.delete(owner(userId, storeId))
  writeStored(STORED_KEY, null)
}

/** Pytanie sprzed zamknięcia całej aplikacji; `null`, gdy go nie było albo serwer już go nie pamięta. */
export async function restoreQuestion(queryClient: QueryClient, userId: string, storeId: string) {
  const stored = await readStored(STORED_KEY)
  const prefix = `${owner(userId, storeId)}|`
  if (!stored?.startsWith(prefix)) return null
  const requestId = stored.slice(prefix.length)
  let state: QuestionState | undefined
  try {
    state = (await questionStates(storeId)).find((one) => one.requestId === requestId)
  } catch {
    return null
  }
  // W trakcie sprawdzania osoba mogła już wysłać nowe pytanie.
  if (askedQuestion(userId, storeId)) return null
  if (!state) {
    writeStored(STORED_KEY, null)
    return null
  }
  return keep(queryClient, userId, storeId, {
    requestId,
    text: state.question,
    typed: state.question,
    codes: [],
    files: [],
    clicked: false,
    conversationId: state.conversationId,
    result: watch(queryClient, storeId, requestId),
  })
}

/** Czeka na wynik pytania, którego treści telefon już nie ma, więc nie wyśle go ponownie. */
async function watch(queryClient: QueryClient, storeId: string, requestId: string) {
  let offline = 0
  for (;;) {
    await untilActive()
    try {
      const state = (await questionStates(storeId)).find((one) => one.requestId === requestId)
      offline = 0
      if (state?.status === 'DONE' && state.conversationId) {
        await loadConversation(queryClient, storeId, state.conversationId)
        return state.conversationId
      }
      if (state?.status !== 'RUNNING') throw new ApiError(state?.error ?? 'Wyślij pytanie jeszcze raz.', 503)
    } catch (error) {
      if (!isLost(error) || ++offline >= MAX_OFFLINE) throw error
    }
    await wait(CHECK_MS)
  }
}
