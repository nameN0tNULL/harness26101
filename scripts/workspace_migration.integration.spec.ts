import { mkdtemp, mkdir, realpath, readFile, writeFile, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { expect, it } from 'vitest'
import { Context } from '@deepseek-ai/cordis'
import Storage from '@deepseek-ai/dsh-storage'
import { DomainFacility } from '@deepseek-ai/dsh-storage-domain'
import { JsonStorageBackend } from '../../../storage/storage-json/src/index.ts'
import WorkspaceRegistry from '../src/index.ts'
import { migrateWorkspaceV3 } from '../../../../apps/desktop-host/src/workspace-v3-to-v2.ts'

it('opens a migrated v3 JSON workspace and creates a new workspace through the real v2 registry', async () => {
  const root = await mkdtemp(join(tmpdir(), 'dsh-workspace-v3-integration-'))
  const ctx = new Context()
  const backend = new JsonStorageBackend(root)
  let disposeRegistry: (() => Promise<unknown>) | undefined
  try {
    const oldPath = join(root, 'old'), newPath = join(root, 'new')
    await mkdir(oldPath); await mkdir(newPath)
    const canonicalOld = await realpath(oldPath)
    const now = new Date().toISOString()
    const path = join(root, 'workspace.json')
    const original = JSON.stringify({unit:{name:'workspace',version:3},global:{initialized:true,workspaceIds:['w'],archivedSessionIds:[],pinnedSessionIds:[],defaultWorkspaceId:'w'},tables:{workspaces:{w:{title:'Existing',defaultEnvironmentId:'e',sessionIds:[],createdAt:now,updatedAt:now}},environments:{e:{resources:[{kind:'dir',path:canonicalOld}],createdAt:now,updatedAt:now}}}})
    await writeFile(path,original)
    const backup = migrateWorkspaceV3(path)
    expect(backup).toBeDefined()
    expect(await readFile(backup!, 'utf8')).toBe(original)
    await ctx.plugin(Storage)
    ctx.storage.backend.register('json',backend)
    const facility = new DomainFacility(ctx,{backend:'json',routes:{}})
    ctx.storage.mount('domain',facility)
    ctx.provide('storageDomain',facility)
    ctx.provide('sessionPersistence',{list:async()=>[]} as never)
    const fiber = await ctx.plugin(WorkspaceRegistry)
    disposeRegistry = async () => fiber.dispose()
    expect(ctx.workspaceRegistry.list().map(workspace=>workspace.id)).toEqual(['w'])
    const created = await ctx.workspaceRegistry.create(newPath)
    expect(ctx.workspaceRegistry.list().map(workspace=>workspace.id)).toEqual([created.id,'w'])
    expect(JSON.parse(await readFile(path,'utf8')).unit.version).toBe(2)
  } finally {
    await disposeRegistry?.()
    await backend.close()
    await rm(root,{recursive:true,force:true})
  }
})
