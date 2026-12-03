import { existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

/**
 * DSH MCP & Skill Manager 0.10.1 has no runtime setting for its write gate.
 * It hardcodes the DSH versions it considers tested. Extend that exact list for
 * the DSH version shipped by this Desktop build before the profile is composed.
 */
export function patchMcpSkillManagerCompatibility(packageDir: string): void {
  const manifestPath = join(packageDir, 'package.json')
  const compatibilityPath = join(packageDir, 'compatibility.js')
  if (!existsSync(manifestPath) || !existsSync(compatibilityPath)) return

  let manifest: { version?: unknown; peerDependencies?: Record<string, string> }
  try {
    manifest = JSON.parse(readFileSync(manifestPath, 'utf8')) as typeof manifest
  } catch (error) {
    console.error(`mcp-skill-manager compatibility patch: cannot read manifest: ${String(error)}`)
    return
  }
  if (manifest.version !== '0.10.1') return

  const atomicWrite = (path: string, text: string): void => {
    const temp = `${path}.dsh-alpha3-${String(process.pid)}`
    writeFileSync(temp, text, { mode: 0o644 })
    renameSync(temp, path)
  }

  try {
    const source = readFileSync(compatibilityPath, 'utf8')
    const before = "export const testedRuntimeVersions = Object.freeze(['0.2.0-rc.2', '0.2.1-rc.2', '0.2.2-rc.1']);"
    const after = "export const testedRuntimeVersions = Object.freeze(['0.2.0-rc.2', '0.2.1-rc.2', '0.2.2-rc.1', '0.2.3-alpha.3']);"
    if (!source.includes(after)) {
      if (!source.includes(before)) throw new Error('unexpected compatibility.js source shape')
      atomicWrite(compatibilityPath, source.replace(before, after))
    }

    // Keep the package-level compatibility declaration aligned as well. This runs
    // before loadProfileDirectory(), so a fresh restart does not depend on a loader exemption.
    const peers = manifest.peerDependencies ?? {}
    let manifestChanged = false
    for (const name of ['@deepseek-ai/dsh', '@deepseek-ai/dsh-mcp-client', '@deepseek-ai/dsh-atomic-write']) {
      const range = peers[name]
      if (typeof range !== 'string' || range.includes('^0.2.3-alpha.3')) continue
      peers[name] = `${range} || ^0.2.3-alpha.3`
      manifestChanged = true
    }
    if (manifestChanged) {
      manifest.peerDependencies = peers
      atomicWrite(manifestPath, JSON.stringify(manifest, null, 2) + '\n')
    }

    console.error('mcp-skill-manager 0.10.1: enabled DSH 0.2.3-alpha.3 writes')
  } catch (error) {
    console.error(`mcp-skill-manager compatibility patch failed: ${String(error)}`)
  }
}
