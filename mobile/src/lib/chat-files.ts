import { Directory, File, Paths } from 'expo-file-system'
import * as Sharing from 'expo-sharing'

import { currentServer, currentToken } from './api'
import type { ChatAttachment } from './types'

/*
 * Pliki z czatu w telefonie: głosówki, filmy i dokumenty. Pobierają się raz do pamięci podręcznej (system sam ją czyści),
 * więc drugie odsłuchanie działa bez sieci, a odtwarzacz dostaje zwykły plik, bez nagłówka logowania i przekierowań.
 */

/** Najwięcej plików w jednej wiadomości i ich łączny rozmiar (tak samo na serwerze i w przeglądarce). */
export const MAX_CHAT_FILES = 10
export const MAX_CHAT_FILE_BYTES = 10 * 1024 * 1024

const CACHE = new Directory(Paths.cache, 'chat-files')
/** Właśnie wysłane pliki: dymek pokazuje je dalej z telefonu, bez pobierania z serwera. */
const sent = new Map<string, string>()
const running = new Map<string, Promise<string>>()

export function rememberSentFile(attachmentId: string, uri: string) {
  sent.set(attachmentId, uri)
}

export function sentFileUri(attachmentId: string): string | null {
  return sent.get(attachmentId) ?? null
}

function cachedFile(attachment: ChatAttachment) {
  // Każdy plik we własnym folderze: podgląd i udostępnianie pokazują jego prawdziwą nazwę.
  const name = attachment.fileName.replace(/[\\/:*?"<>|]/g, '_') || 'plik'
  return new File(CACHE, attachment.id, name)
}

/** Plik już w telefonie; `null` = trzeba go pobrać. */
export function localFileUri(attachment: ChatAttachment): string | null {
  const own = sent.get(attachment.id)
  if (own) return own
  const file = cachedFile(attachment)
  return file.exists ? file.uri : null
}

/** Pobiera plik do telefonu (albo oddaje już pobrany). Dwa dotknięcia naraz czekają na to samo pobieranie. */
export function downloadAttachment(attachment: ChatAttachment): Promise<string> {
  const ready = localFileUri(attachment)
  if (ready) return Promise.resolve(ready)
  const current = running.get(attachment.id)
  if (current) return current
  const task = download(attachment).finally(() => running.delete(attachment.id))
  running.set(attachment.id, task)
  return task
}

async function download(attachment: ChatAttachment): Promise<string> {
  const target = cachedFile(attachment)
  new Directory(CACHE, attachment.id).create({ intermediates: true, idempotent: true })
  // Przerwane pobieranie zostawia na Androidzie kawałek pliku, więc pełna nazwa pojawia się dopiero na końcu.
  const partial = new File(CACHE, attachment.id, 'pobieranie.part')
  // Głosówka i film leżą w magazynie plików i mają swój adres podglądu, dokument oddaje sam serwer.
  const view = attachment.kind === 'FILE' ? '' : '/view'
  try {
    await File.downloadFileAsync(`${currentServer()}/api/chat/attachments/${attachment.id}${view}`, partial, {
      headers: { Authorization: `Bearer ${currentToken()}` },
      idempotent: true,
    })
    partial.moveSync(target)
    return target.uri
  } catch (error) {
    try {
      if (partial.exists) partial.delete()
    } catch {
      // Resztka pliku zniknie z pamięcią podręczną.
    }
    throw error
  }
}

/** Otwiera dokument w programie z telefonu, a gdy żaden go nie obsłuży, daje go udostępnić (np. do Plików). */
export async function openAttachment(attachment: ChatAttachment) {
  const file = new File(await downloadAttachment(attachment))
  const options = { mimeType: attachment.contentType, title: attachment.fileName }
  if (await file.canPreview(options).catch(() => false)) {
    await file.preview(options)
    return
  }
  await Sharing.shareAsync(file.uri, { mimeType: attachment.contentType, dialogTitle: attachment.fileName })
}

/** Systemowe „Udostępnij”: zapis w Plikach albo Zdjęciach i wysłanie do innego programu. */
export async function shareAttachment(attachment: ChatAttachment) {
  const uri = await downloadAttachment(attachment)
  await Sharing.shareAsync(uri, { mimeType: attachment.contentType, dialogTitle: attachment.fileName })
}
