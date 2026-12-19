import pino from 'pino'
import { createApp } from './app.js'
import { Sessions } from './sessions.js'

const logger = pino({ level: process.env.LOG_LEVEL ?? 'warn' })
const token = process.env.WHATSAPP_TOKEN?.trim()

if (!token) {
  // Bez tokenu funkcja jest wyłączona; proces czeka, żeby Compose nie restartował kontenera w kółko.
  logger.warn('Brak WHATSAPP_TOKEN: powiadomienia WhatsApp wyłączone')
  const idle = setInterval(() => {}, 2 ** 30)
  for (const signal of ['SIGTERM', 'SIGINT']) process.once(signal, () => clearInterval(idle))
} else {
  const sessions = new Sessions({ dataDir: process.env.DATA_DIR ?? './data', logger })
  const server = createApp({ sessions, token, logger })
  server.listen(Number(process.env.PORT ?? 3000), process.env.HOST ?? '0.0.0.0')
  await sessions.restore()
  for (const signal of ['SIGTERM', 'SIGINT']) {
    process.once(signal, async () => {
      server.close()
      await sessions.stop()
      process.exit(0)
    })
  }
}
