# AiCode Server

The AiCode agent runs here, on a Linux VPS (for example an InstaBox machine). The
mobile app is only a window: it sends a message, the server runs the model and the
tools, and the answer streams back. When the phone goes offline the run keeps going
on the server.

## 1. Install

```bash
cd Server
npm install --omit=dev
cp .env.example .env
```

Edit `.env`:

```env
SERVER_PASSWORD=use-a-long-random-password
PORT=8787
HOST=0.0.0.0
AICODE_API_KEY=sk-...
```

`SERVER_PASSWORD` is the password the app asks for. `AICODE_API_KEY` is read by
`config/provider.json` through `"apiKeyEnv": "AICODE_API_KEY"`. Keys never go in
the JSON files.

Start:

```bash
npm start
```

Check: `curl http://127.0.0.1:8787/api/health` must return `{"ok":true,...}`.

## 2. Config files

All AI settings live in `config/`. The app loads them from `GET /api/config`.

| File | Purpose |
| --- | --- |
| `config/server.json` | Port defaults, max agent turns, stream throttle |
| `config/provider.json` | Providers, base URLs, model lists, which env var holds the key |
| `config/agent.json` | System prompt file, output tokens, temperature, limits |
| `config/tools.json` | Enabled tools, workspace root, shell and web limits |
| `config/prompts/system.md` | The system prompt |

`config/provider.json` accepts `"type": "openai" | "anthropic" | "gemini"`.
`baseUrl` plus `apiPath` form the endpoint. Change `"active"` to switch provider.

Each vendor has a stable `id`, an `enabled` flag and a `models` list. Each model has
its own `id`, `name`, `enabled` and `contextWindow`. Only enabled vendors with a key
in their `apiKeyEnv` can run. The app reads the vendors from `/api/vendors`.

## 3. Endpoints

Every path except `/api/health` needs the password:

```
Authorization: Bearer <SERVER_PASSWORD>
```

| Method | Path | What it does |
| --- | --- | --- |
| GET | `/api/health` | No password. Liveness check. |
| GET | `/api/config` | Provider list, models, enabled tools |
| GET | `/api/providers` | Providers only (old shape, models as ids) |
| GET | `/api/vendors` | Vendor list with `id`, `enabled` and model count |
| GET | `/api/vendors/:id` | One vendor with every model |
| GET | `/api/vendors/:id/models` | Models of one vendor. `?q=` text filter |
| GET | `/api/models` | All models. `?providerId=` and `?q=` filters |
| GET | `/api/settings` | Same as `/api/config` |
| GET | `/api/tools` | Enabled tool names |
| GET | `/api/sessions` | Chat list |
| POST | `/api/sessions` | Create a chat `{ "title": "..." }` |
| GET | `/api/sessions/:id` | Chat with all messages |
| DELETE | `/api/sessions/:id` | Delete a chat |
| POST | `/api/chat` | Run the agent, answer as Server-Sent Events |
| GET | `/api/runs/:sessionId` | Status, live text and final output of the last run |
| POST | `/api/sessions/:id/stop` | Stop the running agent |
| GET | `/api/files?path=.` | List one workspace folder |
| GET | `/api/files/tree?path=.&depth=2` | Nested file tree |
| GET | `/api/files/content?path=...` | Read one text file |
| PUT | `/api/files/content` | Write a file `{ "path", "content" }` |
| POST | `/api/files` | Create `{ "path", "type": "file"|"folder", "content" }` |
| POST | `/api/files/rename` | Rename or move `{ "from", "to" }` |
| DELETE | `/api/files?path=...` | Delete a file or folder |

### Chat request

```json
{
  "sessionId": "phone-session-id",
  "message": "List the files and summarize the project",
  "history": [{ "role": "user", "content": "earlier message" }],
  "currentFile": "app/Main.kt",
  "mode": "BUILD"
}
```

`history` is used only the first time a session is seen. The server stores its own
copy under `data/chats/<id>.json`.

The run does not stop when the phone disconnects. The app reads `/api/runs/:sessionId`
when it comes back and shows the finished answer.

### Stream events

`session`, `assistant_delta`, `reasoning_delta`, `tool_call_preparing`,
`tool_call_started`, `tool_call_finished`, `assistant_text`, `context_usage`,
`completed`, `failed`.

Each event is `event: <name>` plus one `data: <json>` line.

## 4. Data

```
data/
  chats/      one JSON file per chat
  workspace/  files the agent reads and writes, and the shell working directory
```

Change the workspace with `tools.fs.root` in `config/tools.json`. Move all data with
`AICODE_DATA_DIR`.

## 5. Tools

Enabled in `config/tools.json`: `readFile`, `writeFile`, `list`, `search`, `Bash`,
`webfetch`. File tools cannot leave the workspace. Remove a name from `enabled` to
disable that tool.

More tools are still only in the app (`Client/`) and are copied one by one. See
`../CompletedSteps/README.md`.

## 6. Run as a service

```bash
sudo cp deploy/aicode-server.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now aicode-server
sudo journalctl -u aicode-server -f
```

Edit `WorkingDirectory`, `User` and `ExecStart` in the unit file first.

## 7. Test

```bash
npm run check        # syntax
node scripts/smoke.mjs  # full agent turn against a fake provider, no API key needed
```
