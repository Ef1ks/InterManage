/** Przygotowanie zdjęć do czatu w przeglądarce: zmniejszenie, WEBP, nazwa wklejonego zrzutu. */

import { useEffect, useState } from 'react'

import type { ChatAttachment } from '@/lib/types'

/** Dłuższy bok zdjęcia po zmniejszeniu: ostre na ekranie, a mało danych na łączu sklepu (ok. 200 kB/s). */
const MAX_SIDE = 2048
const QUALITY = 0.85
/** Mniejszych zdjęć w dobrym formacie nie ruszamy. */
const KEEP_BELOW_BYTES = 600 * 1024
const RESIZABLE = new Set(['image/jpeg', 'image/png', 'image/webp'])

/** Zdjęcie w czacie (podgląd w polu i w dymku); GIF też, ale bez zmniejszania, żeby został animowany. */
/** Wymiary zdjęć przygotowanych w tej karcie: dymek w kolejce ma od razu kształt zdjęcia, a nie kwadrat. */
const sizes = new WeakMap<File, { width: number; height: number }>()

export function rememberImageSize(file: File, width: number, height: number): File {
  if (width > 0 && height > 0) sizes.set(file, { width, height })
  return file
}

export function imageSizeOf(file: File): { width: number; height: number } | null {
  return sizes.get(file) ?? null
}

/*
 * Wysłane zdjęcia pokazujemy dalej z pliku w przeglądarce (bez ponownego wczytania z serwera, które dawało pusty
 * prostokąt i skok rozmowy). Adresy najnowszych wysłanych; starsze zwalniamy i wtedy zdjęcie idzie już z serwera.
 */
const SENT_PREVIEWS = 40
const sentPreviews = new Map<string, string>()

export function rememberSentImages(attachments: ChatAttachment[], files: File[]) {
  const left = files.filter(isChatImage)
  for (const attachment of attachments) {
    if (attachment.kind !== 'IMAGE') continue
    const index = left.findIndex((file) => file.name === attachment.fileName)
    const file = index >= 0 ? left.splice(index, 1)[0] : left.shift()
    if (!file) break
    sentPreviews.set(attachment.id, URL.createObjectURL(file))
  }
  for (const [id, url] of sentPreviews) {
    if (sentPreviews.size <= SENT_PREVIEWS) break
    URL.revokeObjectURL(url)
    sentPreviews.delete(id)
  }
}

export function sentImageUrl(attachmentId: string): string | null {
  return sentPreviews.get(attachmentId) ?? null
}

export function isChatImage(file: File): boolean {
  return RESIZABLE.has(file.type) || file.type === 'image/gif'
}

/** Zdjęcie albo film: w dymku i w polu stoi jako podgląd, a nie jako plik. Te same rodzaje filmów zna serwer. */
export function isChatMedia(file: File): boolean {
  return isChatImage(file) || ['video/mp4', 'video/webm', 'video/quicktime'].includes(file.type)
}

/** Pliki z wklejenia (Ctrl+V): `files`, a gdy przeglądarka daje tylko elementy, obrazy z `items`. */
export function clipboardFiles(data: DataTransfer): File[] {
  if (data.files.length > 0) return Array.from(data.files)
  return Array.from(data.items)
    .filter((item) => item.kind === 'file')
    .map((item) => item.getAsFile())
    .filter((file): file is File => file !== null)
}

/**
 * Zdjęcia przed wysłaniem: zmniejszone do {@link MAX_SIDE} i zapisane jako WEBP (zrzut ekranu PNG 1-3 MB to zwykle
 * 100-300 kB), z obrotem z EXIF. Wklejony zrzut („image.png”) dostaje nazwę z datą. GIF i inne pliki bez zmian.
 */
export async function prepareChatFiles(files: File[]): Promise<File[]> {
  return Promise.all(files.map((file) => (RESIZABLE.has(file.type) ? prepareImage(file) : file)))
}

async function prepareImage(file: File): Promise<File> {
  const name = imageName(file)
  let bitmap: ImageBitmap
  try {
    bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' })
  } catch {
    return file
  }
  try {
    const scale = Math.min(1, MAX_SIDE / Math.max(bitmap.width, bitmap.height))
    if (scale === 1 && file.size <= KEEP_BELOW_BYTES && file.type !== 'image/png') {
      return rememberImageSize(renamed(file, name), bitmap.width, bitmap.height)
    }
    const canvas = document.createElement('canvas')
    canvas.width = Math.round(bitmap.width * scale)
    canvas.height = Math.round(bitmap.height * scale)
    const context = canvas.getContext('2d')
    if (!context) return rememberImageSize(renamed(file, name), bitmap.width, bitmap.height)
    context.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/webp', QUALITY))
    // Przeglądarka bez zapisu WEBP oddaje PNG: wtedy zostaje oryginał, o ile nie był większy.
    if (!blob || blob.type !== 'image/webp' || (blob.size >= file.size && scale === 1)) {
      return rememberImageSize(renamed(file, name), bitmap.width, bitmap.height)
    }
    const result = new File([blob], name.replace(/\.[^.]+$/, '') + '.webp', { type: 'image/webp' })
    return rememberImageSize(result, canvas.width, canvas.height)
  } finally {
    bitmap.close()
  }
}

function imageName(file: File): string {
  const generic = !file.name || /^(image|obraz|screenshot|zrzut)[^/]*\.(png|jpe?g|webp)$/i.test(file.name)
  if (!generic) return file.name
  const now = new Date()
  const pad = (value: number) => String(value).padStart(2, '0')
  const stamp = `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}${pad(now.getSeconds())}`
  return `zdjecie-${stamp}.${file.type.split('/')[1] === 'jpeg' ? 'jpg' : file.type.split('/')[1]}`
}

function renamed(file: File, name: string): File {
  return name === file.name ? file : new File([file], name, { type: file.type })
}

/**
 * Adresy podglądu plików lokalnych (pusty = nie zdjęcie). Tworzone i zwalniane w tym samym efekcie: przy `useMemo`
 * StrictMode zwalniał adres zaraz po utworzeniu i podgląd był pusty.
 */
export function useObjectUrls(files: File[], isImage: (file: File) => boolean): string[] {
  const [urls, setUrls] = useState<string[]>([])
  useEffect(() => {
    const next = files.map((file) => (isImage(file) ? URL.createObjectURL(file) : ''))
    setUrls(next)
    return () => next.forEach((url) => url && URL.revokeObjectURL(url))
  }, [files, isImage])
  return urls
}
