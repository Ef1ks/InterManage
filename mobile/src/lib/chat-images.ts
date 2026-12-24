import { File } from 'expo-file-system'
import { ImageManipulator, SaveFormat } from 'expo-image-manipulator'
import * as ImagePicker from 'expo-image-picker'

import { MAX_CHAT_FILE_BYTES } from './chat-files'

/** Zdjęcie gotowe do wysłania: plik lokalny po zmniejszeniu. */
export type PickedImage = { uri: string; name: string; type: string; width: number; height: number }

/** Plik do wysłania w czacie: zdjęcie, film, dokument albo nagranie głosu. */
export type PickedFile = {
  uri: string
  name: string
  type: string
  width?: number
  height?: number
  sizeBytes?: number
}

/** Jak w przeglądarce (`prepareChatFiles`): dłuższy bok najwyżej 2048 px, bo 10 MB na wiadomość i wolne łącze sklepu. */
const MAX_SIDE = 2048
export const MAX_IMAGES = 10

/** Zmniejsza zdjęcie i zapisuje jako JPEG 0,85 (WEBP nie wszędzie się zapisuje). */
async function prepare(asset: ImagePicker.ImagePickerAsset, index: number, maxSide: number): Promise<PickedImage> {
  const longer = Math.max(asset.width, asset.height)
  const context = ImageManipulator.manipulate(asset.uri)
  if (longer > maxSide) {
    context.resize(asset.width >= asset.height ? { width: maxSide } : { height: maxSide })
  }
  const image = await context.renderAsync()
  const saved = await image.saveAsync({ compress: 0.85, format: SaveFormat.JPEG })
  const stamp = new Date().toISOString().slice(0, 19).replace(/[-:T]/g, '')
  return {
    uri: saved.uri,
    name: `zdjecie-${stamp}${index > 0 ? `-${index + 1}` : ''}.jpg`,
    type: 'image/jpeg',
    width: saved.width,
    height: saved.height,
  }
}

/**
 * Zdjęcia z galerii (kilka naraz) albo z aparatu. {@code null}: brak zgody; pusta lista: pracownik zrezygnował.
 */
export async function pickImages(
  source: 'library' | 'camera',
  limit: number,
  maxSide = MAX_SIDE,
): Promise<PickedImage[] | null> {
  const permission =
    source === 'camera'
      ? await ImagePicker.requestCameraPermissionsAsync()
      : await ImagePicker.requestMediaLibraryPermissionsAsync()
  if (!permission.granted) return null
  const options: ImagePicker.ImagePickerOptions = {
    mediaTypes: ['images'],
    quality: 1,
    allowsMultipleSelection: source === 'library' && limit > 1,
    selectionLimit: limit,
  }
  const result =
    source === 'camera'
      ? await ImagePicker.launchCameraAsync(options)
      : await ImagePicker.launchImageLibraryAsync(options)
  if (result.canceled) return []
  return Promise.all(result.assets.slice(0, limit).map((asset, index) => prepare(asset, index, maxSide)))
}

/** Wynik wyboru: `null` = brak zgody; `tooLarge` = filmy i dokumenty, które nie zmieszczą się w wiadomości. */
export type PickedFiles = { files: PickedFile[]; tooLarge: string[] } | null

const VIDEO_TYPES: Record<string, string> = { mov: 'video/quicktime', webm: 'video/webm' }

/** Film bez przeróbki (telefon sam go zmniejsza przy wyborze); za duży wraca jako odrzucony. */
function prepareVideo(asset: ImagePicker.ImagePickerAsset, index: number): PickedFile {
  const extension = /\.([a-z0-9]{2,4})$/i.exec(asset.fileName ?? asset.uri)?.[1].toLowerCase() ?? 'mp4'
  const stamp = new Date().toISOString().slice(0, 19).replace(/[-:T]/g, '')
  return {
    uri: asset.uri,
    name: `film-${stamp}${index > 0 ? `-${index + 1}` : ''}.${extension}`,
    type: asset.mimeType ?? VIDEO_TYPES[extension] ?? 'video/mp4',
    width: asset.width,
    height: asset.height,
    sizeBytes: asset.fileSize ?? new File(asset.uri).size ?? undefined,
  }
}

/** Zdjęcia i filmy z galerii albo nagranie z aparatu (`camera` = zdjęcie, `video` = film). */
export async function pickMedia(source: 'library' | 'camera' | 'video', limit: number): Promise<PickedFiles> {
  const permission =
    source === 'library'
      ? await ImagePicker.requestMediaLibraryPermissionsAsync()
      : await ImagePicker.requestCameraPermissionsAsync()
  if (!permission.granted) return null
  const options: ImagePicker.ImagePickerOptions = {
    mediaTypes: source === 'library' ? ['images', 'videos'] : source === 'camera' ? ['images'] : ['videos'],
    quality: 1,
    allowsMultipleSelection: source === 'library' && limit > 1,
    selectionLimit: limit,
    // Film musi zmieścić się w 10 MB: krótszy i w mniejszej jakości.
    videoMaxDuration: 60,
    videoQuality: ImagePicker.UIImagePickerControllerQualityType.Medium,
    videoExportPreset: ImagePicker.VideoExportPreset.MediumQuality,
  }
  const result =
    source === 'library'
      ? await ImagePicker.launchImageLibraryAsync(options)
      : await ImagePicker.launchCameraAsync(options)
  if (result.canceled) return { files: [], tooLarge: [] }
  const files = await Promise.all(
    result.assets
      .slice(0, limit)
      .map((asset, index) => (asset.type === 'video' ? prepareVideo(asset, index) : prepare(asset, index, MAX_SIDE))),
  )
  return splitLarge(files)
}

/** Dokumenty dowolnego rodzaju z plików telefonu. */
export async function pickDocuments(limit: number): Promise<PickedFiles> {
  const picked = await File.pickFileAsync({ multipleFiles: true })
  if (picked.canceled) return { files: [], tooLarge: [] }
  return splitLarge(
    picked.result.slice(0, limit).map((file) => ({
      uri: file.uri,
      name: file.name || 'plik',
      type: file.type || 'application/octet-stream',
      sizeBytes: file.size ?? undefined,
    })),
  )
}

function splitLarge(files: PickedFile[]) {
  const large = files.filter((file) => (file.sizeBytes ?? 0) > MAX_CHAT_FILE_BYTES)
  return { files: files.filter((file) => !large.includes(file)), tooLarge: large.map((file) => file.name) }
}

export const PDF_TYPE = 'application/pdf'

/** Skany PDF z telefonu (kilka naraz); pusta lista: pracownik zrezygnował. */
export async function pickPdfs(limit: number): Promise<{ uri: string; name: string; type: string }[]> {
  const picked = await File.pickFileAsync({ multipleFiles: true, mimeTypes: [PDF_TYPE] })
  if (picked.canceled) return []
  return picked.result.slice(0, limit).map((file, index) => ({
    uri: file.uri,
    // Z niektórych aplikacji (np. z poczty) plik przychodzi bez rozszerzenia.
    name: /\.pdf$/i.test(file.name) ? file.name : `skan-${index + 1}.pdf`,
    type: PDF_TYPE,
  }))
}

/** Logo grupy: środek zdjęcia jako kwadrat 256 px (jak w przeglądarce, łącze sklepu jest wolne). {@code null}: brak zgody. */
export async function pickLogo(source: 'library' | 'camera'): Promise<string | null | undefined> {
  const permission =
    source === 'camera'
      ? await ImagePicker.requestCameraPermissionsAsync()
      : await ImagePicker.requestMediaLibraryPermissionsAsync()
  if (!permission.granted) return null
  const options: ImagePicker.ImagePickerOptions = {
    mediaTypes: ['images'],
    quality: 1,
    allowsEditing: true,
    aspect: [1, 1],
  }
  const result =
    source === 'camera'
      ? await ImagePicker.launchCameraAsync(options)
      : await ImagePicker.launchImageLibraryAsync(options)
  if (result.canceled) return undefined
  const asset = result.assets[0]
  const side = Math.min(asset.width, asset.height)
  const context = ImageManipulator.manipulate(asset.uri)
  context.crop({
    originX: Math.round((asset.width - side) / 2),
    originY: Math.round((asset.height - side) / 2),
    width: side,
    height: side,
  })
  context.resize({ width: 256, height: 256 })
  const image = await context.renderAsync()
  const saved = await image.saveAsync({ compress: 0.9, format: SaveFormat.JPEG })
  return saved.uri
}
