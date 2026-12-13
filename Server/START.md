# Start the server in 5 commands

```bash
git clone https://github.com/Abdull247/AiCode__Cloud.git
cd AiCode__Cloud/Server
npm install --omit=dev
cp .env.example .env
nano .env          # set SERVER_PASSWORD and AICODE_API_KEY
```

Then run it:

```bash
npm start          # listens on PORT (default 8787) on 0.0.0.0
```

Test from the VPS: `curl http://127.0.0.1:8787/api/health` → `{"ok":true,...}`

From outside, open the port (for example 8787) in the provider firewall, and use
`http://<vps-ip>:8787` as the server URL in the app with the same password.

Keep it running after you log out: use `tmux`/`screen`, or the systemd unit in
`deploy/aicode-server.service` (see README section 6).

Full docs: `README.md`.
