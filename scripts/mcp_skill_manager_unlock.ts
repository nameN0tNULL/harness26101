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
    const temp = `${path}.dsh-compat-${String(process.pid)}`
    writeFileSync(temp, text, { mode: 0o644 })
    renameSync(temp, path)
  }

  try {
    const source = readFileSync(compatibilityPath, 'utf8')
    const version = '0.4.0-rc.1'
    // Accept only the known 0.10.1 declaration and known earlier compatibility patches.
    const declaration = /export const testedRuntimeVersions = Object\.freeze\(\[([^\]\n]*)\]\);/u
    const match = source.match(declaration)
    if (match === null) throw new Error('unexpected compatibility.js source shape')
    const versions = match[1]!.split(',').map(value => value.trim())
    const known = new Set(["'0.2.0-rc.2'", "'0.2.1-rc.2'", "'0.2.2-rc.1'", "'0.2.3-alpha.3'", "'0.4.0-alpha.1'", "'0.3.0-rc.5'", "'0.4.0-rc.1'"])
    if (versions.some(value => !known.has(value)) || !versions.includes("'0.2.2-rc.1'")) throw new Error('unexpected compatibility version list')
    if (!versions.includes(`'${version}'`)) {
      atomicWrite(compatibilityPath, source.replace(declaration, `export const testedRuntimeVersions = Object.freeze([${[...versions, `'${version}'`].join(', ')}]);`))
    }

    // Keep the package-level compatibility declaration aligned as well. This runs
    // before loadProfileDirectory(), so a fresh restart does not depend on a loader exemption.
    const peers = manifest.peerDependencies ?? {}
    let manifestChanged = false
    for (const name of ['@deepseek-ai/dsh', '@deepseek-ai/dsh-mcp-client', '@deepseek-ai/dsh-atomic-write']) {
      const range = peers[name]
      if (typeof range !== 'string' || range.split(' || ').includes(version)) continue
      peers[name] = `${range} || ${version}`
      manifestChanged = true
    }
    if (manifestChanged) {
      manifest.peerDependencies = peers
      atomicWrite(manifestPath, JSON.stringify(manifest, null, 2) + '\n')
    }

    console.error('mcp-skill-manager 0.10.1: added DSH 0.4.0-rc.1 to version allowlist (capability checks remain)')
  } catch (error) {
    console.error(`mcp-skill-manager compatibility patch failed: ${String(error)}`)
  }
}

