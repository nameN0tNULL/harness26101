import { mkdtemp, mkdir, realpath, readFile, writeFile, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { expect, it } from 'vitest'
import { Context } from '@deepseek-ai/cordis'
import Storage from '@deepseek-ai/dsh-storage'
import { DomainFacility } from '@deepseek-ai/dsh-storage-domain'
import { JsonStorageBackend } from '../../../storage/storage-json/src/index.ts'
import WorkspaceRegistry from '../src/index.ts'

for (const version of [2, 3]) {
  it(`opens a native v${version} JSON registry and creates a workspace in v3 format`, async () => {
    const root = await mkdtemp(join(tmpdir(), 'dsh-workspace-native-'))
    const ctx = new Context()
    const backend = new JsonStorageBackend(root)
    try {
      const oldPath = join(root, 'old'), extraPath = join(root, 'extra'), newPath = join(root, 'new')
      await mkdir(oldPath); await mkdir(extraPath); await mkdir(newPath)
      const main = await realpath(oldPath), extra = await realpath(extraPath)
      const now = new Date().toISOString()
      const global = {initialized:true, workspaceIds:['w'], archivedSessionIds:[], pinnedSessionIds:[], defaultWorkspaceId:'w'}
      const record = {title:'Existing',sessionIds:[],createdAt:now,updatedAt:now}
      const resources = [{kind:'dir',path:main},{kind:'dir',path:extra}]
      const tables = version === 2 ? {workspaces:{w:{...record,path:main}}} : {workspaces:{w:{...record,defaultEnvironmentId:'e'}},environments:{e:{resources,createdAt:now,updatedAt:now}}}
      const path = join(root,'workspace.json')
      await writeFile(path,JSON.stringify({unit:{name:'workspace',version},global,tables}))
      await ctx.plugin(Storage)
      ctx.storage.backend.register('json',backend)
      const facility = new DomainFacility(ctx,{backend:'json',routes:{}})
      ctx.storage.mount('domain',facility)
      ctx.provide('storageDomain',facility)
      ctx.provide('sessionPersistence',{list:async()=>[]} as never)
      await ctx.plugin(WorkspaceRegistry)
      const existing = ctx.workspaceRegistry.list()[0]!
      expect(existing.id).toBe('w')
      if (version === 3) {
        expect(existing.defaultEnvironmentId).toBe('e')
        expect(ctx.workspaceRegistry.environments.get(existing.defaultEnvironmentId)?.resources).toEqual(resources)
      }
      const created = await ctx.workspaceRegistry.create(newPath)
      expect(ctx.workspaceRegistry.list().map(workspace=>workspace.id)).toEqual([created.id,'w'])
      const persisted = JSON.parse(await readFile(path,'utf8'))
      expect(persisted.unit.version).toBe(3)
      expect(persisted.tables.workspaces.w.title).toBe('Existing')
      if (version === 3) expect(persisted.tables.environments.e.resources).toEqual(resources)
    } finally {
      await ctx.fiber.dispose()
      await backend.close()
      await rm(root,{recursive:true,force:true})
    }
  })
}
