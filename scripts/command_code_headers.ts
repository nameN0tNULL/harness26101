import { randomUUID } from 'node:crypto'

/** Command Code requires a stable conversation ID. Never attach this header to other origins. */
export function applyCommandCodeSessionHeader(headers: Headers, baseURL: string, sessionId?: string): void {
  let url: URL
  try { url = new URL(baseURL) } catch { return }
  if (url.origin !== 'https://api.commandcode.ai' || !/^\/provider\/v1\/?$/u.test(url.pathname)) return
  // Harness session IDs remain stable across turns. A call without a session is a standalone conversation.
  headers.set('CommandCode-Session-Id', sessionId ?? randomUUID())
}
