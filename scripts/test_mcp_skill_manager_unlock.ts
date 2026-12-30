import assert from 'node:assert/strict'
import { cpSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import { pathToFileURL } from 'node:url'
import { patchMcpSkillManagerCompatibility } from './mcp_skill_manager_unlock.ts'

const source = resolve(process.argv[2] ?? '')
const root = mkdtempSync(join(tmpdir(), 'dsh-mcp-manager-smoke-'))
try {
  for (const legacy of [false, true]) {
    const dir = join(root, legacy ? 'previous-patch' : 'clean')
    cpSync(source, dir, { recursive: true })
    const path = join(dir, 'compatibility.js')
    if (legacy) {
      const content = readFileSync(path, 'utf8')
      writeFileSync(path, content.replace("'0.2.2-rc.1']);", "'0.2.2-rc.1', '0.2.3-alpha.3', '0.3.0-rc.5']);"))
    }
    patchMcpSkillManagerCompatibility(dir)
    const patched = readFileSync(path, 'utf8')
    patchMcpSkillManagerCompatibility(dir)
    assert.equal(readFileSync(path, 'utf8'), patched)
    const manifest = JSON.parse(readFileSync(join(dir, 'package.json'), 'utf8'))
    for (const name of ['@deepseek-ai/dsh', '@deepseek-ai/dsh-mcp-client', '@deepseek-ai/dsh-atomic-write'])
      assert.ok(manifest.peerDependencies[name].split(' || ').includes('0.4.0-rc.1'))
    const { createCompatibility, testedRuntimeVersions } = await import(pathToFileURL(path).href)
    assert.ok(testedRuntimeVersions.includes('0.4.0-rc.1'))
    if (legacy) { assert.ok(testedRuntimeVersions.includes('0.2.3-alpha.3')); assert.ok(testedRuntimeVersions.includes('0.3.0-rc.5')) }
    const method = () => {}
    const services: Record<string, unknown> = {
      configEditor: { configuration: method, edit: method },
      skills: { snapshot: method, get: method, register: method },
      tools: { guard: method },
      profileContext: { dir, patchPath: join(dir, 'cordis.patch.yml') },
    }
    const ctx = { get: (key: string) => services[key] }
    const report = await createCompatibility(ctx, async () => '0.4.0-rc.1').report()
    assert.deepEqual(report.writes, { mcp: true, guards: true, skills: true, skillFiles: true })
    const unknown = await createCompatibility(ctx, async () => '9.0.0').report()
    assert.ok(Object.values(unknown.writes).every(value => value === false))
    const missing = await createCompatibility({ get: () => undefined }, async () => '0.4.0-rc.1').report()
    assert.ok(Object.values(missing.writes).every(value => value === false))
  }
  console.log('MCP Skill Manager 0.10.1 version/capability smoke: PASS')
} finally {
  rmSync(root, { recursive: true, force: true })
}
