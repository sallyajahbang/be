import express from 'express'
import qrcode from 'qrcode'
import pino from 'pino'
import {
  makeWASocket,
  useMultiFileAuthState,
  DisconnectReason,
  fetchLatestBaileysVersion
} from '@itsliaaa/baileys'

const AUTH_DIR = process.argv[2] || './auth'   // dikirim dari Kotlin
const PORT = 3000
const logger = pino({ level: 'silent' })

let sock = null
let latestQR = null
let pairingCode = null
let status = 'disconnected'

async function startSock() {
  const { state, saveCreds } = await useMultiFileAuthState(AUTH_DIR)
  const { version } = await fetchLatestBaileysVersion()

  sock = makeWASocket({
    version,
    auth: state,
    logger,
    printQRInTerminal: false,
    browser: ['WA Client', 'Chrome', '1.0.0']
  })

  sock.ev.on('creds.update', saveCreds)

  sock.ev.on('connection.update', (update) => {
    const { connection, lastDisconnect, qr } = update

    if (qr) {
      latestQR = qr
      status = 'waiting_qr'
    }

    if (connection === 'open') {
      status = 'connected'
      latestQR = null
      pairingCode = null
    }

    if (connection === 'close') {
      const code = lastDisconnect?.error?.output?.statusCode
      if (code === DisconnectReason.loggedOut) {
        status = 'logged_out'
      } else {
        status = 'disconnected'
        startSock().catch((e) => console.error('reconnect gagal', e))
      }
    }
  })
}

const app = express()
app.use(express.json())

app.get('/health', (req, res) => res.json({ ok: true }))

app.get('/status', (req, res) => {
  res.json({ status, registered: !!sock?.authState?.creds?.registered })
})

app.get('/qr', async (req, res) => {
  if (!latestQR) return res.status(404).json({ error: 'no qr' })
  res.type('png')
  res.send(await qrcode.toBuffer(latestQR))
})

// Kotlin mengirim nomor HP (format 628xxxx) untuk minta pairing code
app.post('/pair/request', async (req, res) => {
  const { phone } = req.body || {}
  if (!phone) return res.status(400).json({ error: 'phone required' })
  if (!sock) return res.status(409).json({ error: 'socket belum siap' })
  try {
    pairingCode = await sock.requestPairingCode(String(phone).replace(/\D/g, ''))
    status = 'waiting_pairing'
    res.json({ code: pairingCode })
  } catch (e) {
    res.status(500).json({ error: String(e) })
  }
})

app.get('/pair', (req, res) => {
  if (!pairingCode) return res.status(404).json({ error: 'no pairing code' })
  res.json({ code: pairingCode })
})

app.post('/send', async (req, res) => {
  const { to, text } = req.body || {}
  if (status !== 'connected') return res.status(409).json({ error: 'not connected' })
  if (!to || !text) return res.status(400).json({ error: 'to and text required' })
  const jid = to.includes('@') ? to : `${to}@s.whatsapp.net`
  const result = await sock.sendMessage(jid, { text })
  res.json({ ok: true, id: result.key.id })
})

app.listen(PORT, '127.0.0.1', () => console.log('engine up on', PORT))
startSock().catch((e) => console.error('start gagal', e))
