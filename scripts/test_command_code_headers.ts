import assert from 'node:assert/strict'
import { applyCommandCodeSessionHeader } from './command_code_headers.ts'
for (const base of ['https://api.commandcode.ai/provider/v1','https://api.commandcode.ai/provider/v1/']) {
  const headers = new Headers()
  applyCommandCodeSessionHeader(headers,base,'session-one')
  assert.equal(headers.get('CommandCode-Session-Id'),'session-one')
  applyCommandCodeSessionHeader(headers,base,'session-one')
  assert.equal(headers.get('CommandCode-Session-Id'),'session-one')
  applyCommandCodeSessionHeader(headers,base,'session-two')
  assert.equal(headers.get('CommandCode-Session-Id'),'session-two')
  applyCommandCodeSessionHeader(headers,base)
  assert.match(headers.get('CommandCode-Session-Id')!,/^[0-9a-f-]{36}$/u)
}
for (const base of ['https://api.commandcode.ai.evil.invalid/provider/v1','http://api.commandcode.ai/provider/v1','https://example.invalid/provider/v1','https://api.commandcode.ai/unrelated']) {
  const headers = new Headers()
  applyCommandCodeSessionHeader(headers,base,'session-one')
  assert.equal(headers.get('CommandCode-Session-Id'),null)
}
console.log('Command Code conversation-header tests PASS')
