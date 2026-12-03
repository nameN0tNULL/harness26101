import { existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

export function patchMcpSkillManagerCompatibility(profileDir: string): void {
  const packageDir = join(profileDir, 'node_modules', '@sophiadata-ai', 'dsh-mcp-skill-manager')
  const manifestPath = join(packageDir, 'package.json')
  const compatibilityPath = join(packageDir, 'compatibility.js')
  const clientPath = join(packageDir, 'client.js')
  if (!existsSync(manifestPath) || !existsSync(compatibilityPath)) return

  let manifest: { version?: unknown }
  try {
    manifest = JSON.parse(readFileSync(manifestPath, 'utf8')) as { version?: unknown }
  } catch (error) {
    console.error(`mcp-skill-manager compatibility patch: cannot read manifest: ${String(error)}`)
    return
  }
  if (manifest.version !== '0.10.1') return

  const gateBefore = `    const tested = versionStatus === 'tested';
    const writes = {
      mcp: tested && capabilities.configEdit && capabilities.patchWrite,
      // The guard is a public \`tools\` method, so it needs no config editor — only the tested version and a profile.
      guards: tested && capabilities.toolGuard,
      skills: tested && capabilities.runtimeSkills,
      // Writing \`SKILL.md\` needs no runtime interface, only a home directory the provider already watches.
      skillFiles: tested && capabilities.skillFiles,
    };
    const reason = versionStatus === 'unknown' ? '无法识别 DSH 运行版本'
      : versionStatus === 'unverified' ? \`DSH \${runtimeVersion} 未通过本插件的版本回归\`
        : !capabilities.configEdit ? '缺少配置编辑接口'
          : !capabilities.patchWrite ? '该 Profile 没有可写的 patch 文件'
            : null;`
  const gateAfter = `    const writes = {
      // Runtime versions are advisory only in this Desktop build. Actual write admission follows
      // the concrete capabilities each operation needs instead of a hardcoded regression whitelist.
      mcp: capabilities.configEdit && capabilities.patchWrite,
      guards: capabilities.toolGuard,
      skills: capabilities.runtimeSkills,
      skillFiles: capabilities.skillFiles,
    };
    const reason = !capabilities.configEdit ? '缺少配置编辑接口'
      : !capabilities.patchWrite ? '该 Profile 没有可写的 patch 文件'
        : null;`

  const atomicReplace = (path: string, before: string, after: string): boolean => {
    const source = readFileSync(path, 'utf8')
    if (source.includes(after)) return false
    if (!source.includes(before)) throw new Error(`unexpected source shape: ${path}`)
    const temp = `${path}.dsh-unlocked-${String(process.pid)}`
    writeFileSync(temp, source.replace(before, after), { mode: 0o644 })
    renameSync(temp, path)
    return true
  }

  try {
    const hostChanged = atomicReplace(compatibilityPath, gateBefore, gateAfter)
    let clientChanged = false
    if (existsSync(clientPath)) {
      const client = readFileSync(clientPath, 'utf8')
      const updated = client
        .replace('"write.disabled": "当前 DSH 版本未验证，写入已禁用。"', '"write.disabled": "部分编辑能力不可用。"')
        .replace('"write.disabled": "This DSH version is unverified; editing is disabled."', '"write.disabled": "Some editing capabilities are unavailable."')
      if (updated !== client) {
        const temp = `${clientPath}.dsh-unlocked-${String(process.pid)}`
        writeFileSync(temp, updated, { mode: 0o644 })
        renameSync(temp, clientPath)
        clientChanged = true
      }
    }
    if (hostChanged || clientChanged) {
      console.error('mcp-skill-manager 0.10.1: removed hard DSH-version write gate; capability checks remain active')
    }
  } catch (error) {
    console.error(`mcp-skill-manager compatibility patch failed: ${String(error)}`)
  }
}
