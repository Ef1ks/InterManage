import assert from 'node:assert/strict'
import { EventEmitter } from 'node:events'
import { existsSync, mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { afterEach, beforeEach, test } from 'node:test'
import pino from 'pino'
import sharp from 'sharp'
import { createApp, prepareImage } from '../src/app.js'
import { Sessions } from '../src/sessions.js'

const STORE = '01890000-0000-7000-8000-000000000001'
const GROUP = '120363000000000001@g.us'
const logger = pino({ level: 'silent' })

/** Gniazdo bez sieci: test sam nadaje zdarzenia WhatsApp. */
class FakeSocket {
  ev = new EventEmitter()
  ws = new EventEmitter()
  sent = []
  ackError = null
  silent = false
  loggedOut = false
  constructor(auth) {
    this.auth = auth
  }
  async connect() {}
  async destroy() {}
  async logout() {
    this.loggedOut = true
  }
  pair() {
    this.auth.creds.me = { id: '48123456789:7@s.whatsapp.net', name: 'Sklep' }
    this.user = this.auth.creds.me
    this.ev.emit('creds.update', {})
    this.ev.emit('connection.update', { connection: 'open' })
  }
  close(code) {
    this.ev.emit('connection.update', {
      connection: 'close',
      lastDisconnect: { error: Object.assign(new Error('x'), { output: { statusCode: code } }) },
    })
  }
  async groupFetchAllParticipating() {
    return { b: { id: GROUP, subject: 'Zmiana' }, a: { id: '1@g.us', subject: 'Dostawy' }, c: { id: '2@g.us', isCommunity: true } }
  }
  async sendMessage(group, content, options) {
    this.sent.push({ group, content, options })
    if (this.silent) return
    const attrs = { id: options.messageId, ...(this.ackError ? { error: this.ackError } : {}) }
    setImmediate(() => this.ws.emit('CB:ack,class:message', { attrs }))
  }
}

let dataDir, sockets, sessions, server, base

function newSessions() {
  return new Sessions({
    dataDir,
    logger,
    ackTimeoutMs: 100,
    createSocket: (auth) => {
      const socket = new FakeSocket(auth)
      sockets.push(socket)
      return socket
    },
  })
}

beforeEach(async () => {
  dataDir = mkdtempSync(join(tmpdir(), 'whatsapp-'))
  sockets = []
  sessions = newSessions()
  server = createApp({ sessions, token: 'sekret', logger })
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
  base = `http://127.0.0.1:${server.address().port}/sessions/${STORE}`
})

afterEach(async () => {
  server.closeAllConnections()
  server.close()
  await sessions.stop()
  rmSync(dataDir, { recursive: true, force: true })
})

async function call(method, path = '', json, token = 'sekret') {
  const response = await fetch(base + path, {
    method,
    headers: { Authorization: `Bearer ${token}` },
    body: json && JSON.stringify(json),
  })
  return { status: response.status, body: await response.json() }
}

const until = async (check) => {
  for (let i = 0; i < 100; i++) {
    if (await check()) return
    await new Promise((resolve) => setTimeout(resolve, 10))
  }
  assert.fail('Warunek nie został spełniony')
}
const file = () => join(dataDir, `${STORE}.sqlite`)

test('żądanie bez właściwego tokenu jest odrzucane', async () => {
  assert.equal((await call('GET', '', null, 'zly')).status, 401)
  assert.equal((await call('POST', '/connect', null, '')).status, 401)
  assert.equal(sockets.length, 0)
})

test('kod QR, połączenie i lista grup', async () => {
  assert.equal((await call('GET')).body.state, 'DISCONNECTED')
  await Promise.all([call('POST', '/connect'), call('POST', '/connect')])
  assert.equal(sockets.length, 1)
  sockets[0].ev.emit('connection.update', { qr: 'kod' })
  await until(async () => (await call('GET')).body.state === 'QR')
  assert.match((await call('GET')).body.qr, /^data:image\/png;base64,/)
  assert.equal((await call('GET', '/groups')).status, 409)
  sockets[0].pair()
  const { body } = await call('GET')
  assert.deepEqual([body.state, body.qr, body.phone, body.name], ['CONNECTED', null, '48123456789', 'Sklep'])
  assert.deepEqual((await call('GET', '/groups')).body.map((group) => group.name), ['Dostawy', 'Zmiana'])
})

test('wysyłka czeka na potwierdzenie i zachowuje identyfikator', async () => {
  await call('POST', '/connect')
  sockets[0].pair()
  const message = { groupId: GROUP, messageId: '3EB0AAAAAAAAAAAAAAAAAA', text: 'Dostawa' }
  assert.equal((await call('POST', '/messages', message)).status, 200)
  const photo = await sharp({ create: { width: 40, height: 20, channels: 3, background: 'red' } }).webp().toBuffer()
  const sent = await call('POST', '/messages', { ...message, image: photo.toString('base64'), rotation: 90 })
  assert.equal(sent.status, 200)
  const [text, image] = sockets[0].sent
  assert.deepEqual([text.group, text.content, text.options], [GROUP, { text: 'Dostawa' }, { messageId: message.messageId }])
  const meta = await sharp(image.content.image).metadata()
  assert.deepEqual([meta.format, meta.width, meta.height, image.content.caption], ['jpeg', 20, 40, 'Dostawa'])

  sockets[0].ackError = '420'
  assert.equal((await call('POST', '/messages', message)).status, 502)
  sockets[0].silent = true
  assert.equal((await call('POST', '/messages', message)).status, 504)
  assert.equal((await call('POST', '/messages', { ...message, groupId: '48123@s.whatsapp.net' })).status, 400)
})

test('zerwane połączenie zostaje, odłączenie w telefonie kasuje dane logowania', async () => {
  await call('POST', '/connect')
  sockets[0].pair()
  sockets[0].close(428)
  assert.equal((await call('GET')).body.state, 'CONNECTING')
  assert.ok(existsSync(file()))
  sockets[0].close(401)
  await until(async () => (await call('GET')).body.state === 'DISCONNECTED')
  assert.match((await call('GET')).body.error, /odłączone/)
  assert.ok(!existsSync(file()))
})

test('rozłączenie w aplikacji wylogowuje urządzenie', async () => {
  await call('POST', '/connect')
  sockets[0].pair()
  assert.equal((await call('DELETE')).body.state, 'DISCONNECTED')
  assert.ok(sockets[0].loggedOut)
  assert.ok(!existsSync(file()))
})

test('po restarcie wraca tylko połączony sklep', async () => {
  await call('POST', '/connect')
  sockets[0].pair()
  await new Promise((resolve) => setTimeout(resolve, 50))
  await sessions.stop()
  const restarted = newSessions()
  await restarted.restore()
  assert.equal(sockets.length, 2)
  assert.equal(restarted.status(STORE).state, 'CONNECTING')
  await restarted.disconnect(STORE)

  await restarted.connect(STORE)
  await restarted.stop()
  const unpaired = newSessions()
  await unpaired.restore()
  assert.equal(unpaired.status(STORE).state, 'DISCONNECTED')
  assert.ok(!existsSync(file()))
})

test('uszkodzone zdjęcie daje błąd 422', async () => {
  await assert.rejects(prepareImage(Buffer.from('nie zdjęcie')), { status: 422 })
})
