import { File } from 'expo-file-system'
import { ImageManipulator, SaveFormat } from 'expo-image-manipulator'
import * as ImagePicker from 'expo-image-picker'

/** Zdjęcie gotowe do wysłania: plik lokalny po zmniejszeniu. */
export type PickedImage = { uri: string; name: string; type: string; width: number; height: number }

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
