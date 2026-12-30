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
let ready = false;
let pairingCode = null;
let starting = false;
let readyWaiters = [];

function loadTargets() {
  try { return JSON.parse(fs.readFileSync(TARGETS_FILE, 'utf8')); } catch (e) { return []; }
}
function saveTargets(t) { fs.writeFileSync(TARGETS_FILE, JSON.stringify(t, null, 2)); }

function notifyReady() {
  const waiters = readyWaiters.slice();
  readyWaiters = [];
  waiters.forEach(fn => { try { fn(); } catch (e) {} });
}

function waitForReady(timeoutMs) {
  if (ready && sock) return Promise.resolve(true);
  return new Promise(resolve => {
    const timer = setTimeout(() => {
      readyWaiters = readyWaiters.filter(f => f !== onReady);
      resolve(ready && !!sock);
    }, timeoutMs);
    function onReady() {
      clearTimeout(timer);
      readyWaiters = readyWaiters.filter(f => f !== onReady);
      resolve(true);
    }
    readyWaiters.push(onReady);
  });
}

async function startSock() {
  if (starting) return;
  starting = true;
  try {
    const { state, saveCreds } = await useMultiFileAuthState(AUTH_DIR);
    const { version } = await fetchLatestBaileysVersion();
    console.log('Memakai versi Baileys:', version.join('.'));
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
      if (connection === 'connecting') {
        ready = true;
        console.log('Socket siap');
        notifyReady();
      }
      if (connection === 'open') {
        connected = true;
        ready = true;
        console.log('WhatsApp terhubung');
        notifyReady();
      }
      if (connection === 'close') {
        connected = false;
        ready = false;
        const statusCode = lastDisconnect && lastDisconnect.error && lastDisconnect.error.output
          ? lastDisconnect.error.output.statusCode : 0;
        const reason = lastDisconnect && lastDisconnect.error ? lastDisconnect.error.message : '';
        console.log('Koneksi tertutup, kode:', statusCode, reason);
        const shouldReconnect = statusCode !== DisconnectReason.loggedOut;
        if (shouldReconnect) setTimeout(() => { startSock().catch(e => console.error(e)); }, 3000);
      }
    });
    if (!state.creds.registered && PHONE) {
      setTimeout(async () => {
        if (!sock) return;
        await waitForReady(10000);
        if (!sock) return;
        try {
          const code = await sock.requestPairingCode(PHONE.replace(/\D/g, ''));
          pairingCode = code;
          console.log('Kode pairing:', code);
        } catch (e) {
          console.error('Gagal minta kode pairing:', e && (e.stack || e.message));
        }
      }, 3000);
    }
  } catch (e) {
    console.error('Gagal start socket:', e && (e.stack || e.message));
    sock = null;
    connected = false;
  } finally {
    starting = false;
  }
}

startSock().catch(e => console.error(e));

const app = express();
app.use(express.json({ limit: '20mb' }));

app.get('/status', (req, res) => res.json({ connected, pairingCode, phone: PHONE || null, targets: loadTargets() }));

app.post('/reset', async (req, res) => {
  try {
    if (fs.existsSync(AUTH_DIR)) fs.rmSync(AUTH_DIR, { recursive: true, force: true });
  } catch (e) { console.error('Gagal hapus session:', e && e.message); }
  sock = null;
  connected = false;
  ready = false;
  pairingCode = null;
  try { await startSock(); } catch (e) { console.error(e); }
  res.json({ ok: true });
});

app.post('/pair', async (req, res) => {
  const phone = (req.body.phone || '').replace(/\D/g, '');
  if (!phone) return res.status(400).json({ error: 'phone required' });
  if (!sock) {
    try { await startSock(); } catch (e) {}
  }
  const ok = await waitForReady(10000);
  if (!ok) return res.status(503).json({ error: 'socket belum siap' });
  try {
    const code = await sock.requestPairingCode(phone);
    pairingCode = code;
    console.log('Kode pairing:', code);
    res.json({ code });
  } catch (e) {
    console.error('Gagal minta kode pairing:', e && (e.stack || e.message));
    res.status(500).json({ error: (e && e.message) || 'unknown error' });
  }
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
