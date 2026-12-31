# kbadmui

Admin UI for the [kbadm](../README.md) knowledge-base service: list the
configured knowledge bases, inspect and manage their documents, load new
documents, and chat with a KB assistant — styled after the esgdashboard
(MUI, purple theme, dark activity bar, slide-out chat panel).

## Stack

- Create React App (`react-scripts` 5), React 18 — same stack as esgdashboard
- MUI 7 (`@mui/material`, `@mui/icons-material`) + MUI X Chat (`@mui/x-chat`)
- `react-router-dom` 6

## Run

```sh
cd kbadmui
npm install
npm start        # dev server on http://localhost:3000
npm run build    # production build in build/
```

The kbadm service must be running (e.g. `cd kbadmapp && mvn spring-boot:run`,
serving under the `/llm` context path).

## Configuration

The kbadm app root, **including the `/llm` context path**, is resolved at
runtime (see `src/config.js`), in order:

1. `window._env_.REACT_APP_KB_BASE_URL` — from a runtime `env-config.js`
   (drop one next to the built `index.html` for deployments)
2. `REACT_APP_KB_BASE_URL` — CRA build-time environment variable
3. `http://localhost:8080/llm` — the local-dev default

Example for a deployed build:

```js
// build/env-config.js (served next to index.html)
window._env_ = { REACT_APP_KB_BASE_URL: 'http://kbadm-host:8080/llm' };
```

and add `<script src="./env-config.js"></script>` to `public/index.html`
when deploying with a runtime config file.

## API used

| Call | Purpose |
| --- | --- |
| `GET /api/kbs` | list configured knowledge bases |
| `GET /api/kbs/{kb}/documents` | list documents in a KB |
| `DELETE /api/kbs/{kb}/documents/{id}` | delete a document and its chunks |
| `POST /load/{kb}` | load server-side file paths (JSON list) |
| `POST /api/chat/stream` | SSE chat; body `{ prompt, kb?, chatId? }` |

CORS for the dev server is enabled on the kbadmapp side (`/api/**`,
`/load/**`, `/ask/**`, `/refs/**`).

## Layout

- `src/index.js` — theme (purple[500] primary), routes
- `src/components/Shell.jsx` — activity bar + navigation sidebar
- `src/components/KnowledgeBases.jsx` — main view (KB list, documents, load form)
- `src/components/ChatLauncher.jsx` / `ChatPanel.jsx` — floating launcher + right slide-out drawer
- `src/components/chat/AssistantChat.jsx` — MUI X ChatBox surface
- `src/components/chat/kbAdapter.js` — x-chat adapter for the kbadm SSE chat
  (per-KB targeting via `kb`, chat resumption via `chat-id`/`chatId`)
- `src/config.js` / `src/api.js` — base URL resolution and fetch helper