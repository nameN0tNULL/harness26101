import assert from 'node:assert/strict'
import { mkdtempSync, readFileSync, writeFileSync, readdirSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { convertWorkspaceV3, migrateWorkspaceV3 } from './workspace_v3_to_v2.ts'
const sample = () => ({ unit: {name:'workspace',version:3}, global:{initialized:true,workspaceIds:['w'],archivedSessionIds:['s'],pinnedSessionIds:[],defaultWorkspaceId:'w'}, tables:{workspaces:{w:{title:'Example',sessionIds:['s'],createdAt:'a',updatedAt:'b',defaultEnvironmentId:'e'}},environments:{e:{resources:[{kind:'dir',path:'/tmp/example'}],createdAt:'a',updatedAt:'b'}}} })
const document = sample()
const converted = convertWorkspaceV3(document)
assert.deepEqual(JSON.parse(JSON.stringify(converted)), {unit:{name:'workspace',version:2},global:document.global,tables:{workspaces:{w:{path:'/tmp/example',title:'Example',sessionIds:['s'],createdAt:'a',updatedAt:'b'}}}})
assert.equal(convertWorkspaceV3(converted), undefined)
const bad = sample(); bad.tables.environments.e.resources.push({kind:'dir',path:'/other'})
assert.throws(() => convertWorkspaceV3(bad), /multi-directory/)
const missing = sample(); missing.tables.workspaces.w.defaultEnvironmentId = 'missing'
assert.throws(() => convertWorkspaceV3(missing), /missing or shared/)
const dir = mkdtempSync(join(tmpdir(),'dsh-workspace-migration-'))
try {
  const path = join(dir,'workspace.json')
  assert.equal(migrateWorkspaceV3(path), undefined)
  const original = JSON.stringify(document)
  writeFileSync(path, original)
  assert.ok(migrateWorkspaceV3(path, true)); assert.equal(readdirSync(dir).length,1); assert.equal(readFileSync(path,'utf8'),original)
  const backup = migrateWorkspaceV3(path); assert.ok(backup)
  assert.equal(readFileSync(backup,'utf8'),original)
  assert.equal(JSON.parse(readFileSync(path,'utf8')).unit.version,2)
  assert.equal(migrateWorkspaceV3(path),undefined)
  writeFileSync(path,JSON.stringify(bad)); assert.throws(()=>migrateWorkspaceV3(path),/multi-directory/)
  assert.equal(readFileSync(path,'utf8'),JSON.stringify(bad)); assert.equal(readdirSync(dir).length,2)
} finally { rmSync(dir,{recursive:true,force:true}) }
console.log('workspace v3 migration tests PASS')
