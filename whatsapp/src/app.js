import { createServer } from 'node:http'
import { createHash, timingSafeEqual } from 'node:crypto'
import sharp from 'sharp'
import { ServiceError } from './sessions.js'

const MAX_BODY = 40 * 1024 * 1024
/** Dłuższy bok zdjęcia na WhatsAppie; aplikacja i tak zmniejsza je do ok. 1600 px. */
const MAX_SIDE = 1600

const digest = (value) => createHash('sha256').update(value).digest()

async function readJson(request) {
  const chunks = []
  let size = 0
  for await (const chunk of request) {
    size += chunk.length
    if (size > MAX_BODY) throw new ServiceError(413, 'Za duże zdjęcie')
    chunks.push(chunk)
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8'))
  } catch {
    throw new ServiceError(400, 'Nieprawidłowe dane')
  }
}

/** Zdjęcie jak w aplikacji: obrócone o `rotation` stopni w prawo, JPEG (WhatsApp nie pokazuje WEBP jako zdjęcia). */
export async function prepareImage(content, rotation = 0) {
  try {
    const upright = await sharp(content).rotate().toBuffer()
    return await sharp(upright)
      .rotate(rotation)
      .resize({ width: MAX_SIDE, height: MAX_SIDE, fit: 'inside', withoutEnlargement: true })
      .jpeg({ quality: 82 })
      .toBuffer()
  } catch {
    throw new ServiceError(422, 'Nie da się odczytać zdjęcia')
  }
}

/** API tylko dla backendu (sieć wewnętrzna Compose), każde żądanie z tokenem. */
export function createApp({ sessions, token, logger }) {
  if (!token) throw new Error('Brak tokenu')
  const expected = digest(`Bearer ${token}`)

  async function route(request) {
    const { pathname } = new URL(request.url, 'http://localhost')
    if (request.method === 'GET' && pathname === '/health') return { status: 'ok' }
    if (!timingSafeEqual(digest(request.headers.authorization ?? ''), expected)) {
      throw new ServiceError(401, 'Brak dostępu')
    }
    const [, root, id, action, extra] = pathname.split('/')
    const key = `${request.method} ${action ?? ''}`
    if (root !== 'sessions' || !id || extra !== undefined) throw new ServiceError(404, 'Nie ma takiego adresu')
    if (key === 'GET ') return sessions.status(id)
    if (key === 'DELETE ') return sessions.disconnect(id)
    if (key === 'POST connect') return sessions.connect(id)
    if (key === 'GET groups') return sessions.groups(id)
    if (key === 'POST messages') {
      const body = await readJson(request)
      const image = body.image ? await prepareImage(Buffer.from(body.image, 'base64'), body.rotation ?? 0) : null
      await sessions.send(id, { groupId: body.groupId, messageId: body.messageId, text: body.text, image })
      return { sent: true }
    }
    throw new ServiceError(404, 'Nie ma takiego adresu')
  }

  return createServer(async (request, response) => {
    let status = 200
    let body
    try {
      body = await route(request)
    } catch (error) {
      status = error instanceof ServiceError ? error.status : 502
      body = { message: error instanceof ServiceError ? error.message : 'WhatsApp nie odpowiada' }
      if (!(error instanceof ServiceError)) logger.error({ err: error }, 'Błąd żądania')
    }
    response.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
    response.end(JSON.stringify(body))
  })
}
