# DeepSeek Harness 0.4.0-rc.1 — macOS SOCKS5 build

Pinned upstream: `a27af8b2726eccfcbdbffc1c79b5100248bb81bc` (official `dsh-v0.4.0-rc.1` release candidate).

- Apple Silicon macOS unsigned DMG, built by the pinned upstream packaging script.
- Launch directly into the workspace without DeepSeek account onboarding; local Host authentication and LLM API credentials remain intact.
- Desktop Proxy Settings supports HTTP/HTTPS/SOCKS5 and keeps loopback direct. Plugin package installation uses a local HTTP-to-SOCKS5 bridge (pnpm registry, GitHub tarballs and Git).
- Model provider **Use proxy** defaults to on; off requests direct routing. Browser MCP tools have a separate `useProxy` option, default off.
- MCP Skill Manager 0.10.1 allows this RC version while retaining capability tests.
- Native workspace format v3; upstream handles v2 to v3, no custom downgrade or data reset. Startup diagnostics: `$DSH_HOME/profiles/desktop/desktop-startup-diagnostics.json` (default home `~/.dsh`).
- OpenCode Go: use the installed pi-ai catalog route if listed, or an explicit compatible endpoint.
- Command Code: custom pi-ai provider, `https://api.commandcode.ai/provider/v1`, OpenAI Chat Completions or a protocol supported by the selected model, using your own API-enabled key. The adapter adds a conversation-stable CommandCode-Session-Id only for the official API endpoint. See https://commandcode.ai/docs/provider. Catalog tests report built-in provider IDs; live credentials are not used in CI.

GitHub Actions verifies the workspace JSON format and controller, plugin capability gate, package-proxy CONNECT paths, LLM provider catalog and Command Code header behavior before packaging. The result is an unsigned local-use DMG, not a notarized signed release.
