const { default: makeWASocket, useMultiFileAuthState, DisconnectReason, fetchLatestBaileysVersion } = require('@whiskeysockets/baileys');
const pino = require('pino');
const express = require('express');
const fs = require('fs');

const PORT = process.env.PORT || 3001;
const AUTH_DIR = './auth_info';
const TARGETS_FILE = './targets.json';

let sock = null;
let connected = false;
let ready = false;
let pairingCode = null;
let startingPromise = null;
let reconnectTimer = null;
let pairingInProgress = false;
let pairingActive = false;
let pairingStartedAt = 0;

function loadTargets() {
  try { return JSON.parse(fs.readFileSync(TARGETS_FILE, 'utf8')); } catch (e) { return []; }
}
function saveTargets(t) { fs.writeFileSync(TARGETS_FILE, JSON.stringify(t, null, 2)); }

function clearReconnect() {
  if (reconnectTimer) { clearTimeout(reconnectTimer); reconnectTimer = null; }
}

function waitForReady(timeoutMs) {
  if (ready && sock) return Promise.resolve(true);
  return new Promise(resolve => {
    const timer = setTimeout(() => resolve(ready && !!sock), timeoutMs);
    const iv = setInterval(() => {
      if (ready && sock) {
        clearTimeout(timer);
        clearInterval(iv);
        resolve(true);
      }
    }, 200);
  });
}

let lock = Promise.resolve();
function runExclusive(fn) {
  const run = lock.then(() => fn());
  lock = run.then(() => {}, () => {});
  return run;
}

async function startSock() {
  if (startingPromise) return startingPromise;
  startingPromise = (async () => {
    clearReconnect();
    let registered = false;
    try {
      const { state, saveCreds } = await useMultiFileAuthState(AUTH_DIR);
      registered = !!state.creds.registered;
      const { version } = await fetchLatestBaileysVersion();
      console.log('Memakai versi Baileys:', version.join('.'));
      sock = makeWASocket({
        version,
        logger: pino({ level: 'silent' }),
        printQRInTerminal: false,
        auth: state,
        browser: ['YT Uploader Bot', 'Chrome', '1.0'],
        connectTimeoutMs: 60000,
        qrTimeout: 300000
      });
      sock.ev.on('creds.update', saveCreds);
      sock.ev.on('connection.update', (update) => {
        const { connection, lastDisconnect } = update;
        if (connection === 'connecting') {
          ready = true;
          console.log('Socket siap');
        }
        if (connection === 'open') {
          connected = true;
          ready = true;
          pairingActive = false;
          pairingInProgress = false;
          pairingCode = null;
          console.log('WhatsApp terhubung');
        }
        if (connection === 'close') {
          connected = false;
          ready = false;
          const statusCode = lastDisconnect && lastDisconnect.error && lastDisconnect.error.output
            ? lastDisconnect.error.output.statusCode : 0;
          const reason = lastDisconnect && lastDisconnect.error ? lastDisconnect.error.message : '';
          console.log('Koneksi tertutup, kode:', statusCode, reason);
          const shouldReconnect = statusCode !== DisconnectReason.loggedOut;
          // Reconnect jika sesi terdaftar, atau sedang pairing, atau server minta restart (515).
          const allowReconnect = shouldReconnect &&
            (registered || pairingActive || statusCode === DisconnectReason.restartRequired);
          if (allowReconnect && !pairingInProgress) {
            const delay = statusCode === DisconnectReason.restartRequired ? 1000 : 3000;
            console.log('Mencoba reconnect dalam', delay, 'ms...');
            try { if (sock) sock.end(); } catch (e) {}
            clearReconnect();
            reconnectTimer = setTimeout(() => { startSock().catch(e => console.error(e)); }, delay);
          } else {
            try { if (sock) sock.end(); } catch (e) {}
            sock = null;
            ready = false;
          }
        }
      });
    } catch (e) {
      console.error('Gagal start socket:', e && (e.stack || e.message));
      sock = null;
      connected = false;
      ready = false;
    } finally {
      startingPromise = null;
    }
  })();
  return startingPromise;
}

// Mulai koneksi hanya jika sesi sudah terdaftar; jika belum, diam dan tunggu /pair.
(async () => {
  try {
    const { state } = await useMultiFileAuthState(AUTH_DIR);
    if (state.creds.registered) await startSock();
  } catch (e) { console.error('Gagal cek sesi awal:', e && e.message); }
})();

const app = express();
app.use(express.json({ limit: '20mb' }));

app.get('/status', (req, res) => res.json({ connected, pairingCode, targets: loadTargets() }));

app.post('/reset', async (req, res) => {
  clearReconnect();
  try {
    if (fs.existsSync(AUTH_DIR)) fs.rmSync(AUTH_DIR, { recursive: true, force: true });
  } catch (e) { console.error('Gagal hapus session:', e && e.message); }
  try { if (sock) sock.end(); } catch (e) {}
  sock = null;
  connected = false;
  ready = false;
  pairingCode = null;
  pairingActive = false;
  try { await startSock(); } catch (e) { console.error(e); }
  res.json({ ok: true });
});

app.post('/pair', async (req, res) => {
  const phone = (req.body.phone || '').replace(/\D/g, '');
  if (!phone) return res.status(400).json({ error: 'phone required' });
  try {
    const result = await runExclusive(async () => {
      if (connected && sock) {
        return { code: pairingCode, connected: true };
      }
      // Bersihkan sesi yang belum terdaftar agar pairing mulai bersih,
      // kecuali sesi yang sedang dalam proses pairing.
      try {
        const { state } = await useMultiFileAuthState(AUTH_DIR);
        if (!state.creds.registered && !state.creds.me) {
          fs.rmSync(AUTH_DIR, { recursive: true, force: true });
        }
      } catch (e) { console.error('Gagal cek sesi:', e && e.message); }

      pairingCode = null;
      pairingActive = true;
      pairingStartedAt = Date.now();
      // Batasi durasi pairing agar tidak loop selamanya.
      setTimeout(() => {
        if (pairingActive && !connected) {
          pairingActive = false;
          console.log('Pairing timeout, idle.');
        }
      }, 300000);
      await startSock();
      const ok = await waitForReady(15000);
      if (!ok || !sock) throw new Error('socket belum siap');
      await new Promise(r => setTimeout(r, 1500));
      if (!sock) throw new Error('socket tertutup');
      pairingInProgress = true;
      try {
        const code = await sock.requestPairingCode(phone);
        pairingCode = code;
        console.log('Kode pairing:', code);
        return { code };
      } finally {
        pairingInProgress = false;
      }
    });
    res.json(result);
  } catch (e) {
    pairingInProgress = false;
    console.error('Gagal minta kode pairing:', e && (e.stack || e.message));
    const msg = (e && e.message) || 'unknown error';
    let status = 500;
    if (/rate-overlimit/i.test(msg)) status = 429;
    else if (/timeout|belum siap|tertutup|closed|not open/i.test(msg)) status = 503;
    res.status(status).json({ error: msg });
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

// Cek/resolve ID dari link WhatsApp atau JID langsung.
app.post('/resolve', async (req, res) => {
  const input = (req.body.link || req.body.id || '').trim();
  if (!input) return res.status(400).json({ error: 'link required' });
  // JID langsung.
  if (/@/.test(input)) {
    let type = 'user';
    if (input.endsWith('@g.us')) type = 'group';
    else if (input.endsWith('@newsletter')) type = 'channel';
    return res.json({ id: input, name: '', type });
  }
  // Link grup.
  let m = input.match(/chat\.whatsapp\.com\/(?:invite\/)?([A-Za-z0-9_-]+)/i);
  if (m) {
    if (!connected || !sock) return res.status(503).json({ error: 'bot belum terhubung' });
    try {
      const meta = await sock.groupGetInviteInfo(m[1]);
      return res.json({ id: meta.id, name: meta.subject || '', type: 'group' });
    } catch (e) {
      return res.status(500).json({ error: (e && e.message) || 'gagal resolve grup' });
    }
  }
  // Link saluran.
  m = input.match(/whatsapp\.com\/channel\/([A-Za-z0-9_-]+)/i);
  if (m) {
    if (!connected || !sock) return res.status(503).json({ error: 'bot belum terhubung' });
    try {
      const meta = await sock.newsletterMetadata('invite', m[1]);
      if (!meta) throw new Error('saluran tidak ditemukan');
      return res.json({ id: meta.id, name: meta.name || '', type: 'channel' });
    } catch (e) {
      return res.status(500).json({ error: (e && e.message) || 'gagal resolve saluran' });
    }
  }
  return res.status(400).json({ error: 'link tidak dikenali' });
});

app.post('/send', async (req, res) => {
  const text = (req.body.text || '').trim();
  const image = (req.body.image || '').trim(); // base64
  const mime = (req.body.mime || 'image/jpeg').trim();
  const channelId = (req.body.channelId || '').trim();
  const channelName = (req.body.channelName || '').trim();
  if (!text && !image) return res.status(400).json({ error: 'text or image required' });
  if (!connected || !sock) return res.status(503).json({ error: 'not connected' });
  const targets = loadTargets();
  const delayMs = Number(req.body.delayMs) || 5000;
  // Jika id dan nama saluran diisi, pesan dikirim seolah diteruskan dari saluran itu.
  const contextInfo = (channelId && channelName) ? {
    isForwarded: true,
    forwardingScore: 1,
    forwardedNewsletterMessageInfo: {
      newsletterJid: channelId,
      newsletterName: channelName,
      serverMessageId: 1,
      contentType: 1
    }
  } : undefined;
  const results = [];
  for (let i = 0; i < targets.length; i++) {
    const id = targets[i];
    try {
      if (image) {
        const buffer = Buffer.from(image, 'base64');
        await sock.sendMessage(id, { image: buffer, caption: text || undefined, mimetype: mime, contextInfo });
      } else {
        await sock.sendMessage(id, { text, contextInfo });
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
