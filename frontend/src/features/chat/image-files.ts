/** Przygotowanie zdjęć do czatu w przeglądarce: zmniejszenie, WEBP, nazwa wklejonego zrzutu. */

/** Dłuższy bok zdjęcia po zmniejszeniu: ostre na ekranie, a mało danych na łączu sklepu (ok. 200 kB/s). */
const MAX_SIDE = 2048
const QUALITY = 0.85
/** Mniejszych zdjęć w dobrym formacie nie ruszamy. */
const KEEP_BELOW_BYTES = 600 * 1024
const RESIZABLE = new Set(['image/jpeg', 'image/png', 'image/webp'])

export function isChatImage(file: File): boolean {
  return RESIZABLE.has(file.type)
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
 * 100-300 kB), z obrotem z EXIF. Wklejony zrzut („image.png”) dostaje nazwę z datą. Inne pliki bez zmian.
 */
export async function prepareChatFiles(files: File[]): Promise<File[]> {
  return Promise.all(files.map((file) => (isChatImage(file) ? prepareImage(file) : file)))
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
      return renamed(file, name)
    }
    const canvas = document.createElement('canvas')
    canvas.width = Math.round(bitmap.width * scale)
    canvas.height = Math.round(bitmap.height * scale)
    const context = canvas.getContext('2d')
    if (!context) return renamed(file, name)
    context.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/webp', QUALITY))
    // Przeglądarka bez zapisu WEBP oddaje PNG: wtedy zostaje oryginał, o ile nie był większy.
    if (!blob || blob.type !== 'image/webp' || (blob.size >= file.size && scale === 1)) {
      return renamed(file, name)
    }
    return new File([blob], name.replace(/\.[^.]+$/, '') + '.webp', { type: 'image/webp' })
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
