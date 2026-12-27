/** Convert a single-directory DSH v3 workspace registry for the RC.5 v2 reader.
 * Does not rewrite sessions or other data. Refuses any lossy/ambiguous mapping.
 */
import { randomUUID } from 'node:crypto'
import { closeSync, fsyncSync, lstatSync, openSync, readFileSync, renameSync, unlinkSync, writeFileSync } from 'node:fs'
import { isAbsolute } from 'node:path'

type Dict = Record<string, unknown>
function object(value: unknown, label: string): Dict {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) throw new Error(`${label} must be an object`)
  return value as Dict
}
function string(value: unknown, label: string): string {
  if (typeof value !== 'string') throw new Error(`${label} must be a string`)
  return value
}
function strings(value: unknown, label: string): string[] {
  if (!Array.isArray(value) || !value.every(item => typeof item === 'string')) throw new Error(`${label} must be a string array`)
  return value as string[]
}
function exact(value: Dict, allowed: string[], label: string): void {
  if (Object.keys(value).some(key => !allowed.includes(key))) throw new Error(`${label} contains unrecognized fields; use DSH 0.4 instead`)
}
export function convertWorkspaceV3(document: unknown): Dict | undefined {
  const root = object(document, 'workspace file')
  const unit = object(root.unit, 'unit')
  if (unit.name !== 'workspace') throw new Error('not a workspace registry')
  if (unit.version === 2) return undefined
  if (unit.version !== 3) throw new Error('unsupported workspace storage version')
  exact(root, ['unit', 'global', 'tables'], 'workspace file')
  exact(unit, ['name', 'version'], 'unit')
  const tables = object(root.tables, 'tables')
  exact(tables, ['workspaces', 'environments'], 'tables')
  const workspaces = object(tables.workspaces ?? {}, 'workspaces')
  const environments = object(tables.environments ?? {}, 'environments')
  const state = root.global === null ? null : object(root.global, 'global')
  if (state !== null) {
    exact(state, ['initialized', 'defaultWorkspaceId', 'workspaceIds', 'archivedSessionIds', 'pinnedSessionIds', 'pendingMutation'], 'global')
    if (typeof state.initialized !== 'boolean') throw new Error('invalid initialized state')
    if (state.pendingMutation !== undefined) throw new Error('workspace has an unfinished mutation; open it in DSH 0.4 first')
    if (state.defaultWorkspaceId !== undefined) string(state.defaultWorkspaceId, 'defaultWorkspaceId')
    const order = strings(state.workspaceIds, 'workspaceIds')
    if (new Set(order).size !== order.length || order.some(id => !Object.hasOwn(workspaces, id)) || (state.initialized && order.length !== Object.keys(workspaces).length)) throw new Error('inconsistent workspace order')
    strings(state.archivedSessionIds ?? [], 'archivedSessionIds')
    strings(state.pinnedSessionIds ?? [], 'pinnedSessionIds')
  }
  const converted: Dict = Object.create(null) as Dict
  const paths = new Set<string>(), sessions = new Set<string>(), owned = new Set<string>()
  for (const [id, value] of Object.entries(workspaces)) {
    const record = object(value, `workspace ${id}`)
    exact(record, ['path', 'defaultEnvironmentId', 'title', 'sessionIds', 'createdAt', 'updatedAt'], 'workspace record')
    let path: string
    if (record.defaultEnvironmentId !== undefined) {
      if (record.path !== undefined) throw new Error('ambiguous workspace directory')
      const envId = string(record.defaultEnvironmentId, 'defaultEnvironmentId')
      if (!Object.hasOwn(environments, envId) || owned.has(envId)) throw new Error('missing or shared workspace environment')
      owned.add(envId)
      const environment = object(environments[envId], 'environment')
      exact(environment, ['resources', 'createdAt', 'updatedAt'], 'environment')
      string(environment.createdAt, 'environment createdAt'); string(environment.updatedAt, 'environment updatedAt')
      if (!Array.isArray(environment.resources) || environment.resources.length !== 1) throw new Error('multi-directory or invalid environment cannot be safely downgraded; use DSH 0.4 instead')
      const resource = object(environment.resources[0], 'resource')
      exact(resource, ['kind', 'path'], 'resource')
      if (resource.kind !== 'dir') throw new Error('unsupported resource kind')
      path = string(resource.path, 'resource path')
    } else { path = string(record.path, 'legacy workspace path') }
    if (!isAbsolute(path) || paths.has(path)) throw new Error('non-absolute or duplicate workspace path')
    paths.add(path)
    const sessionIds = strings(record.sessionIds, 'sessionIds')
    for (const sessionId of sessionIds) {
      if (sessions.has(sessionId)) throw new Error('duplicate workspace session ownership')
      sessions.add(sessionId)
    }
    converted[id] = { path, title: string(record.title, 'title'), sessionIds, createdAt: string(record.createdAt, 'createdAt'), updatedAt: string(record.updatedAt, 'updatedAt') }
  }
  if (owned.size !== Object.keys(environments).length) throw new Error('unowned environment; open in DSH 0.4 first')
  return { unit: { name: 'workspace', version: 2 }, global: state, tables: { workspaces: converted } }
}

function exclusiveWrite(path: string, data: string | Buffer): void {
  const fd = openSync(path, 'wx', 0o600)
  try { writeFileSync(fd, data); fsyncSync(fd) } finally { closeSync(fd) }
}

/** Caller must have exclusive access (Desktop profile lock or all DSH processes closed). */
export function migrateWorkspaceV3(path: string, dryRun = false): string | undefined {
  try { if (!lstatSync(path).isFile()) throw new Error('workspace registry must be a regular file') }
  catch (error) { if ((error as NodeJS.ErrnoException).code === 'ENOENT') return undefined; throw error }
  const original = readFileSync(path)
  const converted = convertWorkspaceV3(JSON.parse(original.toString('utf8')))
  if (converted === undefined) return undefined
  const backup = `${path}.v3-backup-${randomUUID()}`
  if (dryRun) return backup
  const temporary = `${backup}.tmp`
  exclusiveWrite(backup, original)
  try {
    exclusiveWrite(temporary, `${JSON.stringify(converted, null, 2)}\n`)
    if (!readFileSync(path).equals(original)) throw new Error('workspace registry changed during migration; close all DSH processes')
    renameSync(temporary, path)
  } finally {
    try { unlinkSync(temporary) } catch (error) { if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error }
  }
  return backup
}

