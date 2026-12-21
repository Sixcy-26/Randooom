# minip2p Official Relay (deepso7/minip2p)

Menjalankan relay resmi minip2p (`ghcr.io/deepso7/minip2p-relay`).

## Jalankan

```bash
cd relay-server/minip2p-relay
docker compose up -d
docker compose logs -f
```

Port:
- `19876/udp` (QUIC)
- `19876/tcp`

Data/identity key akan tersimpan di `./data/`.

## Catatan
- Untuk public relay, isi `announce` di `relay.toml` dengan domain/IP publik.
- Public relay minip2p yang kamu pakai: `relay.minip2p.com` (`12D3KooWNAHhp6rp11SvCDA84zua3hhEYTLNjgKmEDmt1BddtLdf`).
- Referensi resmi: https://github.com/deepso7/minip2p/tree/main/infra/relay
