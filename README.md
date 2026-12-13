# AiCode

AiCode is now a client and server pair. The AI agent runs on a Linux server. The
Android app shows the chat and streams the answer from the server.

| Folder | What it holds |
| --- | --- |
| `Client/` | The Android app (Kotlin, Compose, Hilt). The full previous codebase. |
| `Server/` | The Node.js agent server. Agent loop, providers, tools, JSON config. |
| `CompletedSteps/` | Reference copies of the steps moved from the app to the server. |
| `.github/workflows/` | GitHub Actions. They build the app in `Client/`. |

## Where to start

- Run the server: see [Server/README.md](Server/README.md).
- Build the app: `cd Client && ./gradlew :app:assembleUniversalDebug`.
- Build in CI: run the `CI` workflow from the Actions page (or push to `main`).
  The APK is in the run's artifacts. The app installs as `com.aicode.cloud`
  (`com.aicode.cloud.debug` for debug), so it sits next to the on-device app.
- On first start the app asks for the server address and access password. All other
  AI settings (provider, models, tools) come from `Server/config/*.json`.

## How a message flows

1. The app sends `POST /api/chat` with the message and the server password.
2. The server calls the model, runs the requested tools on the server, and streams
   events back over Server-Sent Events.
3. If the phone disconnects, the run continues on the server and the result is saved
   under `Server/data/chats/`.
4. The chat input shows an overlay while the server cannot be reached. Reconnect
   checks the server again.
