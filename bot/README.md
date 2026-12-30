# Bot WhatsApp YT Uploader

Bot ini menggunakan Baileys (WhatsApp Web) dengan kode pairing. Jalankan di Termux (HP) atau PC.

## Instalasi (Termux/PC)
```bash
cd bot
npm install
```

## Menjalankan
Set nomor WhatsApp yang akan dipakai bot (format internasional tanpa +):
```bash
PHONE_NUMBER=62812xxxxxxx PORT=3001 npm start
```
Saat pertama jalan, bot mencetak kode pairing. Buka WhatsApp di HP utama -> Perangkat tertaut -> Tautkan dengan nomor telepon -> masukkan kode.

## Endpoint
- `GET /status` status koneksi + kode pairing + target
- `POST /pair` body `{ "phone": "628..." }` minta kode pairing baru
- `GET /targets` daftar ID grup/saluran
- `POST /targets` body `{ "id": "123@g.us" }` tambah target
- `DELETE /targets` body `{ "id": "123@g.us" }` hapus target
- `POST /send` body `{ "text": "...", "delayMs": 5000 }` kirim ke semua target dengan delay

ID grup biasanya berakhiran `@g.us`. ID saluran (channel/newsletter) biasanya berakhiran `@newsletter`.

## Integrasi Android
Di Pengaturan aplikasi, aktifkan Bot WhatsApp, isi URL bot (mis. `http://127.0.0.1:3001`), template teks, dan delay. Setelah upload video selesai, aplikasi memanggil `POST /send` dengan teks yang sudah berisi link YouTube.