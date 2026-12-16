export type PrintPhoto = {
  src: string
  /** Stopnie w prawo: 0, 90, 180, 270. */
  rotation: number
  caption: string
}

const STYLE = `*{box-sizing:border-box}body{margin:0;font:11px Arial,sans-serif;color:#000}
.page{display:flex;flex-direction:column;width:var(--w);height:var(--h);break-after:page;overflow:hidden}
.page:last-child{break-after:auto}.photo{position:relative;flex:1;min-height:0}
.photo img{position:absolute;top:50%;left:50%;object-fit:contain}.caption{height:6mm;padding-top:2mm}`

/** Pole na zdjęcie w mm (A4 bez marginesów 8 mm i podpisu, z zapasem na zaokrąglenia, żeby nie wyszła pusta strona). */
const LONG = 278
const SHORT = 194
const CAPTION = 6

/**
 * Drukuje zdjęcia dostawy, każde na osobnej kartce A4 z podpisem, z zapisanym obrotem. Kartka jest pozioma, gdy
 * wszystkie zdjęcia są poziome; przy mieszanych zostaje pionowa, a poziome zdjęcie leży na niej bokiem, żeby też
 * zajęło całą stronę. Kończy się, gdy okno drukowania jest już otwarte.
 */
export async function printPhotos(title: string, photos: PrintPhoto[]): Promise<void> {
  const frame = document.createElement('iframe')
  frame.style.cssText = 'position:fixed;right:0;bottom:0;width:0;height:0;border:0;visibility:hidden'
  frame.srcdoc = '<!doctype html><html lang="pl"><head><meta charset="utf-8"></head><body></body></html>'
  await new Promise((resolve) => {
    frame.onload = resolve
    document.body.append(frame)
  })
  try {
    const page = frame.contentDocument!
    page.title = title
    const images = await Promise.all(photos.map((photo) => loadImage(page, photo.src)))
    const wide = images.map((image, index) =>
      photos[index].rotation % 180 === 0
        ? image.naturalWidth > image.naturalHeight
        : image.naturalHeight > image.naturalWidth,
    )
    const landscape = wide.every(Boolean)
    const width = landscape ? LONG : SHORT
    const height = landscape ? SHORT : LONG

    const style = page.createElement('style')
    style.textContent = `@page{size:A4 ${landscape ? 'landscape' : 'portrait'};margin:8mm}:root{--w:${width}mm;--h:${height}mm}${STYLE}`
    page.head.append(style)
    images.forEach((image, index) => {
      const rotation = photos[index].rotation + (wide[index] && !landscape ? 90 : 0)
      const quarter = rotation % 180 !== 0
      image.style.width = `${quarter ? height - CAPTION : width}mm`
      image.style.height = `${quarter ? width : height - CAPTION}mm`
      image.style.transform = `translate(-50%,-50%) rotate(${rotation}deg)`
      const sheet = page.createElement('div')
      sheet.className = 'page'
      const box = page.createElement('div')
      box.className = 'photo'
      box.append(image)
      const caption = page.createElement('div')
      caption.className = 'caption'
      caption.textContent = photos[index].caption
      sheet.append(box, caption)
      page.body.append(sheet)
    })
    frame.contentWindow?.focus()
    frame.contentWindow?.print()
  } catch (error) {
    frame.remove()
    throw error
  }
  // Okno drukowania korzysta z ramki do końca wydruku, więc sprzątamy dopiero po dłuższej chwili.
  setTimeout(() => frame.remove(), 60_000)
}

function loadImage(page: Document, src: string) {
  return new Promise<HTMLImageElement>((resolve, reject) => {
    const image = page.createElement('img')
    image.onload = () => resolve(image)
    image.onerror = () => reject(new Error('Nie udało się wczytać zdjęcia do wydruku'))
    image.src = new URL(src, window.location.href).href
  })
}
