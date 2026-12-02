# macOS SOCKS5 DMG build

This branch builds a pinned DeepSeek Harness macOS arm64 DMG with no-account startup and HTTP/HTTPS/SOCKS5 proxy support, including plugin downloads through pnpm/Git.

Build trigger: registered workflow on default branch.

Plugin-proxy rebuild trigger: 2026-11-30-r2.

Build note: Git subprocesses for GitHub/plugin-market are forced through the configured proxy bridge.
- Models settings now include a per-provider `Use proxy` toggle. Default: on; off forces that LLM provider direct while Git/plugin traffic keeps the desktop proxy.
