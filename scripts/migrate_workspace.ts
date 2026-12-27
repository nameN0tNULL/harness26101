import { migrateWorkspaceV3 } from './workspace_v3_to_v2.ts'
const args = process.argv.slice(2)
const dryRun = args[0] === '--dry-run'
const path = args[dryRun ? 1 : 0]
if (path === undefined) throw new Error('Usage: node migrate_workspace.ts [--dry-run] /path/to/workspace.json')
const backup = migrateWorkspaceV3(path, dryRun)
console.log(backup === undefined ? 'No migration needed (file missing or already v2)' : dryRun ? 'Workspace v3 can be safely converted to v2 (no files changed)' : `Workspace migrated to v2; original backup: ${backup}`)
