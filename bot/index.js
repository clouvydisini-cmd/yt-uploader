const { default: makeWASocket, useMultiFileAuthState, DisconnectReason, fetchLatestBaileysVersion } = require('@whiskeysockets/baileys');
const pino = require('pino');
const express = require('express');
const fs = require('fs');

const PORT = process.env.PORT || 3001;
const PHONE = process.env.PHONE_NUMBER || '';
const AUTH_DIR = './auth_info';
const TARGETS_FILE = './targets.json';

let sock = null;
let connected = false;
let pairingCode = null;

function loadTargets() {
  try { return JSON.parse(fs.readFileSync(TARGETS_FILE, 'utf8')); } catch (e) { return []; }
}
function saveTargets(t) { fs.writeFileSync(TARGETS_FILE, JSON.stringify(t, null, 2)); }

async function startSock() {
  const { state, saveCreds } = await useMultiFileAuthState(AUTH_DIR);
  const { version } = await fetchLatestBaileysVersion();
  sock = makeWASocket({
    version,
    logger: pino({ level: 'silent' }),
    printQRInTerminal: false,
    auth: state,
    browser: ['YT Uploader Bot', 'Chrome', '1.0']
  });
  sock.ev.on('creds.update', saveCreds);
  sock.ev.on('connection.update', async (update) => {
    const { connection, lastDisconnect } = update;
    if (connection === 'open') { connected = true; console.log('WhatsApp terhubung'); }
    if (connection === 'close') {
      connected = false;
      const statusCode = lastDisconnect && lastDisconnect.error && lastDisconnect.error.output
        ? lastDisconnect.error.output.statusCode : 0;
      const shouldReconnect = statusCode !== DisconnectReason.loggedOut;
      console.log('Koneksi tertutup, reconnect:', shouldReconnect);
      if (shouldReconnect) setTimeout(() => { startSock().catch(e => console.error(e)); }, 3000);
    }
  });
  if (!state.creds.registered && PHONE) {
    setTimeout(async () => {
      try {
        const code = await sock.requestPairingCode(PHONE.replace(/\D/g, ''));
        pairingCode = code;
        console.log('Kode pairing:', code);
      } catch (e) { console.error('Gagal minta kode pairing:', e && e.message); }
    }, 3000);
  }
}

startSock().catch(e => console.error(e));

const app = express();
app.use(express.json({ limit: '20mb' }));

app.get('/status', (req, res) => res.json({ connected, pairingCode, phone: PHONE || null, targets: loadTargets() }));

app.post('/pair', async (req, res) => {
  const phone = (req.body.phone || '').replace(/\D/g, '');
  if (!phone) return res.status(400).json({ error: 'phone required' });
  if (!sock) return res.status(503).json({ error: 'socket not ready' });
  try {
    const code = await sock.requestPairingCode(phone);
    pairingCode = code;
    res.json({ code });
  } catch (e) { res.status(500).json({ error: e && e.message }); }
});

app.get('/targets', (req, res) => res.json(loadTargets()));
app.post('/targets', (req, res) => {
  const id = (req.body.id || '').trim();
  if (!id) return res.status(400).json({ error: 'id required' });
  const list = loadTargets();
  if (!list.includes(id)) { list.push(id); saveTargets(list); }
  res.json(list);
});
app.delete('/targets', (req, res) => {
  const id = (req.body.id || '').trim();
  const list = loadTargets().filter(x => x !== id);
  saveTargets(list);
  res.json(list);
});

app.post('/send', async (req, res) => {
  const text = (req.body.text || '').trim();
  const image = (req.body.image || '').trim(); // base64
  const mime = (req.body.mime || 'image/jpeg').trim();
  if (!text && !image) return res.status(400).json({ error: 'text or image required' });
  if (!connected || !sock) return res.status(503).json({ error: 'not connected' });
  const targets = loadTargets();
  const delayMs = Number(req.body.delayMs) || 5000;
  const results = [];
  for (let i = 0; i < targets.length; i++) {
    const id = targets[i];
    try {
      if (image) {
        const buffer = Buffer.from(image, 'base64');
        await sock.sendMessage(id, { image: buffer, caption: text || undefined, mimetype: mime });
      } else {
        await sock.sendMessage(id, { text });
      }
      results.push({ id, ok: true });
    } catch (e) {
      results.push({ id, ok: false, error: e && e.message });
    }
    if (i < targets.length - 1) await new Promise(r => setTimeout(r, delayMs));
  }
  res.json({ sent: results.length, results });
});

app.listen(PORT, () => console.log('Bot HTTP listening on', PORT));
EOF
node --check index.js && echo OK