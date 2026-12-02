import express from 'express'
import qrcode from 'qrcode'
import pino from 'pino'
import makeWASocket, {
  useMultiFileAuthState,
  DisconnectReason,
  fetchLatestBaileysVersion
} from '@whiskeysockets/baileys'

const PORT = process.env.PORT || 3000
const API_KEY = process.env.API_KEY        // wajib di-set di Railway
const AUTH_DIR = process.env.AUTH_DIR || './auth' // arahkan ke volume Railway
const PHONE = process.env.PHONE            // opsional, format 62812xxxxxxx untuk pairing code

const logger = pino({ level: 'silent' })
let sock = null
let latestQR = null
let pairingCode = null
let status = 'disconnected'

function auth(req, res, next) {
  if (req.headers['x-api-key'] !== API_KEY) return res.status(401).json({ error: 'unauthorized' })
  next()
}

async function startSock() {
  const { state, saveCreds } = await useMultiFileAuthState(AUTH_DIR)
  const { version } = await fetchLatestBaileysVersion()

  sock = makeWASocket({
    version,
    auth: state,
    logger,
    printQRInTerminal: false,
    browser: ['WA Backend', 'Chrome', '1.0.0']
  })

  sock.ev.on('creds.update', saveCreds)

  sock.ev.on('connection.update', async (update) => {
    const { connection, lastDisconnect, qr } = update

    if (qr) {
      latestQR = qr
      status = 'waiting_qr'
    }

    if (connection === 'open') {
      status = 'connected'
      latestQR = null
      pairingCode = null
      console.log('WhatsApp connected')
    }

    if (connection === 'close') {
      const code = lastDisconnect?.error?.output?.statusCode
      const loggedOut = code === DisconnectReason.loggedOut
      status = 'disconnected'
      if (!loggedOut) startSock()
      else console.log('Logged out, scan ulang diperlukan')
    }
  })

  // Pairing code jika belum terdaftar dan PHONE di-set
  if (!sock.authState.creds.registered && PHONE) {
    setTimeout(async () => {
      try {
        pairingCode = await sock.requestPairingCode(PHONE)
        status = 'waiting_pairing'
        console.log('Pairing code:', pairingCode)
      } catch (e) {
        console.error('Gagal ambil pairing code', e)
      }
    }, 3000)
  }
}

const app = express()
app.use(express.json())

app.get('/health', (req, res) => res.json({ ok: true }))

app.get('/status', auth, (req, res) => {
  res.json({ status, registered: !!sock?.authState?.creds?.registered })
})

// Halaman QR sebagai gambar PNG, bisa dibuka langsung di browser
app.get('/qr', auth, async (req, res) => {
  if (!latestQR) return res.status(404).json({ error: 'no qr available' })
  res.type('png')
  res.send(await qrcode.toBuffer(latestQR))
})

app.get('/pair', auth, (req, res) => {
  if (!pairingCode) return res.status(404).json({ error: 'no pairing code' })
  res.json({ code: pairingCode })
})

app.post('/send', auth, async (req, res) => {
  const { to, text } = req.body
  if (status !== 'connected') return res.status(409).json({ error: 'not connected' })
  if (!to || !text) return res.status(400).json({ error: 'to and text required' })
  const jid = to.includes('@') ? to : `${to}@s.whatsapp.net`
  const result = await sock.sendMessage(jid, { text })
  res.json({ ok: true, id: result.key.id })
})

app.listen(PORT, () => console.log(`Listening on ${PORT}`))
startSock()