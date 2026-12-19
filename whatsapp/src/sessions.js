import { mkdirSync, readdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { makeWASocket, useSqliteAuthState, DisconnectReason, proto } from '@whiskeysockets/baileys'
import QRCode from 'qrcode'

const ID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/
const GROUP = /^[0-9-]+@g\.us$/
/** Sesja skończona po stronie WhatsApp: dane logowania są już bezużyteczne, trzeba zeskanować kod od nowa. */
const GONE = new Set([DisconnectReason.loggedOut, DisconnectReason.forbidden, DisconnectReason.multideviceMismatch])

/** Błąd z kodem HTTP i komunikatem po polsku (backend pokazuje go użytkownikowi). */
export class ServiceError extends Error {
  constructor(status, message) {
    super(message)
    this.status = status
  }
}

function openSocket(auth, logger) {
  return makeWASocket({
    auth,
    logger,
    autoConnect: false,
    browser: ['retilo', 'Chrome', '1.0'],
    // Tylko wysyłamy: bez statusu „online” (telefon dalej dostaje powiadomienia) i bez historii rozmów. Zostaje sam
    // pierwszy pakiet po sparowaniu, bo niesie mapowanie identyfikatorów kontaktów, bez którego sesja bywa niestabilna.
    syncFullHistory: false,
    shouldSyncHistoryMessage: ({ syncType }) => syncType === proto.HistorySync.HistorySyncType.INITIAL_BOOTSTRAP,
    markOnlineOnConnect: false,
    emitOwnEvents: false,
  })
}

/**
 * Połączenia z WhatsApp, po jednym na sklep (id sklepu). Dane logowania są w pliku SQLite sklepu w `dataDir`, więc po
 * restarcie kontenera sesja wraca bez skanowania. Wiadomości przychodzące nie są zapisywane ani logowane.
 */
export class Sessions {
  #sessions = new Map()
  /** Ostatni komunikat sklepu bez sesji, np. dlaczego trzeba zeskanować kod od nowa. */
  #notices = new Map()
  #busy = new Map()

  constructor({ dataDir, logger, createSocket = openSocket, ackTimeoutMs = 25_000 }) {
    this.dataDir = dataDir
    this.logger = logger
    this.createSocket = createSocket
    this.ackTimeoutMs = ackTimeoutMs
    mkdirSync(dataDir, { recursive: true })
  }

  /** Po starcie: połączone wcześniej sklepy łączą się same, a niedokończone parowania znikają. */
  async restore() {
    for (const file of readdirSync(this.dataDir)) {
      const id = file.replace(/\.sqlite$/, '')
      if (!file.endsWith('.sqlite') || !ID.test(id)) continue
      try {
        await this.#exclusive(id, () => this.#open(id, true))
      } catch (error) {
        this.logger.error({ err: error, id }, 'Nie udało się przywrócić sesji')
      }
    }
  }

  status(id) {
    this.#check(id)
    const session = this.#sessions.get(id)
    if (!session) return { state: 'DISCONNECTED', qr: null, phone: null, name: null, error: this.#notices.get(id) ?? null }
    return { state: session.state, qr: session.qr, phone: session.phone, name: session.name, error: session.error }
  }

  async connect(id) {
    this.#check(id)
    await this.#exclusive(id, async () => {
      const session = this.#sessions.get(id)
      if (session && session.state !== 'ERROR') return
      if (session) await this.#close(session)
      this.#notices.delete(id)
      await this.#open(id, false)
    })
    return this.status(id)
  }

  /** Rozłączenie przez użytkownika: urządzenie znika też z „Połączonych urządzeń” w telefonie. */
  async disconnect(id) {
    this.#check(id)
    await this.#exclusive(id, async () => {
      const session = this.#sessions.get(id)
      if (session?.state === 'CONNECTED') {
        await session.socket.logout().catch((error) => this.logger.warn({ err: error, id }, 'Wylogowanie'))
      }
      if (session) await this.#close(session)
      this.#deleteFiles(id)
      this.#notices.delete(id)
    })
    return this.status(id)
  }

  async groups(id) {
    const { socket } = this.#connected(id)
    const all = await socket.groupFetchAllParticipating()
    return Object.values(all)
      .filter((group) => !group.isCommunity)
      .map((group) => ({ id: group.id, name: group.subject || 'Grupa bez nazwy' }))
      .sort((a, b) => a.name.localeCompare(b.name, 'pl'))
  }

  /**
   * Wysyła wiadomość i czeka, aż przyjmie ją serwer WhatsApp. Ponowienie ma ten sam `messageId`, więc wiadomość, która
   * jednak doszła, nie pokaże się w grupie drugi raz.
   */
  async send(id, { groupId, messageId, text, image }) {
    const { socket } = this.#connected(id)
    if (!GROUP.test(groupId ?? '')) throw new ServiceError(400, 'Nieprawidłowa grupa')
    if (!/^[0-9A-F]{16,40}$/.test(messageId ?? '')) throw new ServiceError(400, 'Nieprawidłowy identyfikator wiadomości')
    if (!text && !image) throw new ServiceError(400, 'Pusta wiadomość')
    const ack = this.#ack(socket, messageId)
    try {
      await socket.sendMessage(groupId, image ? { image, caption: text || undefined } : { text }, { messageId })
      await ack.promise
    } finally {
      ack.stop()
    }
  }

  async stop() {
    for (const session of [...this.#sessions.values()]) await this.#close(session)
  }

  async #open(id, onlyPaired) {
    const auth = await useSqliteAuthState({ dbPath: this.#file(id), driver: 'node:sqlite' })
    if (onlyPaired && !auth.state.creds.me?.id) {
      auth.close()
      this.#deleteFiles(id)
      return
    }
    const socket = this.createSocket(auth.state, this.logger)
    const session = { id, socket, auth, state: 'CONNECTING', qr: null, phone: null, name: null, error: null }
    this.#sessions.set(id, session)
    socket.ev.on('creds.update', () => {
      auth.saveCreds().catch((error) => this.logger.error({ err: error, id }, 'Zapis danych logowania'))
    })
    socket.ev.on('connection.update', (update) => {
      this.#onUpdate(session, update).catch((error) => this.logger.error({ err: error, id }, 'Stan połączenia'))
    })
    // Wynik połączenia przychodzi zdarzeniami; odrzucenie obietnicy to to samo rozłączenie.
    socket.connect().catch(() => {})
  }

  async #onUpdate(session, { connection, lastDisconnect, qr }) {
    if (this.#sessions.get(session.id) !== session) return
    if (qr) {
      const image = await QRCode.toDataURL(qr, { margin: 1, width: 320 })
      if (session.state === 'CONNECTED') return
      session.state = 'QR'
      session.qr = image
      session.error = null
    }
    if (connection === 'open') {
      const me = session.socket.user
      session.state = 'CONNECTED'
      session.qr = null
      session.error = null
      session.phone = me?.id ? me.id.split(/[:@]/)[0] : null
      session.name = me?.name ?? null
      this.logger.info({ id: session.id }, 'Połączono z WhatsApp')
    }
    if (connection === 'close') await this.#onClose(session, lastDisconnect?.error)
  }

  async #onClose(session, error) {
    const code = error?.output?.statusCode
    const paired = Boolean(session.auth.state.creds.me?.id)
    session.qr = null
    this.logger.info({ id: session.id, code }, 'Rozłączono z WhatsApp')
    if (code === DisconnectReason.restartRequired) {
      session.state = 'CONNECTING'
    } else if (GONE.has(code) || !paired) {
      await this.#exclusive(session.id, async () => {
        if (this.#sessions.get(session.id) !== session) return
        await this.#close(session)
        this.#deleteFiles(session.id)
        this.#notices.set(
          session.id,
          !paired
            ? 'Kod QR wygasł albo nie udało się połączyć. Spróbuj jeszcze raz.'
            : code === DisconnectReason.forbidden
              ? 'WhatsApp zablokował to konto albo odrzucił połączenie. Sprawdź WhatsApp na telefonie.'
              : 'Konto zostało odłączone w WhatsApp. Zeskanuj kod QR jeszcze raz.',
        )
      })
    } else if (code === DisconnectReason.connectionReplaced) {
      session.state = 'ERROR'
      session.error = 'To połączenie przejął inny serwer. Połącz ponownie.'
    } else {
      // Biblioteka sama łączy się dalej, z rosnącą przerwą do 30 s.
      session.state = 'CONNECTING'
      session.error = 'Brak połączenia z WhatsApp, łączę ponownie.'
    }
  }

  #ack(socket, messageId) {
    let stop = () => {}
    const promise = new Promise((resolve, reject) => {
      const onAck = (node) => {
        if (node?.attrs?.id !== messageId) return
        if (node.attrs.error) reject(new ServiceError(502, `WhatsApp odrzucił wiadomość (błąd ${node.attrs.error})`))
        else resolve()
      }
      const timer = setTimeout(
        () => reject(new ServiceError(504, 'WhatsApp nie potwierdził wiadomości')),
        this.ackTimeoutMs,
      )
      socket.ws.on('CB:ack,class:message', onAck)
      stop = () => {
        clearTimeout(timer)
        socket.ws.off('CB:ack,class:message', onAck)
      }
    })
    // Gdy wysyłka rzuci wcześniej, nikt nie czeka na tę obietnicę.
    promise.catch(() => {})
    return { promise, stop }
  }

  #connected(id) {
    this.#check(id)
    const session = this.#sessions.get(id)
    if (session?.state !== 'CONNECTED') throw new ServiceError(409, 'WhatsApp nie jest połączony')
    return session
  }

  async #close(session) {
    this.#sessions.delete(session.id)
    await session.socket.destroy().catch((error) => this.logger.warn({ err: error }, 'Zamykanie połączenia'))
    session.auth.close()
  }

  /** Połączenie i rozłączenie jednego sklepu po kolei (podwójne kliknięcie, rozłączenie w trakcie łączenia). */
  #exclusive(id, action) {
    const run = (this.#busy.get(id) ?? Promise.resolve()).then(action)
    const settled = run.catch(() => {})
    this.#busy.set(id, settled)
    return run
  }

  #check(id) {
    if (!ID.test(id)) throw new ServiceError(400, 'Nieprawidłowy sklep')
  }

  #file(id) {
    return join(this.dataDir, `${id}.sqlite`)
  }

  #deleteFiles(id) {
    for (const suffix of ['', '-wal', '-shm', '-journal']) rmSync(this.#file(id) + suffix, { force: true })
  }
}
