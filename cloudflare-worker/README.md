# Cloudflare Worker Sync + Web Viewer

Self-hosted sync backend and Web Viewer for [Notepad](../README.md) using **Cloudflare Workers + D1**.

## Quick Deploy

```bash
npx wrangler login
cp wrangler.toml.example wrangler.toml
npx wrangler d1 create notepad-db                # paste database_id into wrangler.toml
npx wrangler d1 execute notepad-db --remote --file=schema.sql
npx wrangler secret put SYNC_KEY                 # set your secret Bearer key
npx wrangler deploy
```

## Endpoints
All API endpoints (except `GET /`) require `Authorization: Bearer <SYNC_KEY>`.

- `GET /` — Web Viewer (native editor, Light/Dark theme, auto-pull on tab focus)
- `GET /health` — check connection and Sync Key
- `GET /notes` — list notes (metadata)
- `GET /notes/:id` — read a single note
- `PUT /notes/:id` — save/update a note (`409` conflict detection; pass `"force": true` to overwrite)
- `DELETE /notes/:id` — soft-delete a note (`deleted = 1`)
