import { expect, it } from 'vitest'
import { catalogProviderIds, catalogModels } from '../src/catalog.ts'
import { supportedProtocols } from '../src/provider.ts'

it('reports installed OpenCode Go and CommandCode catalog routes and supports custom compatible endpoints', () => {
  const ids = catalogProviderIds()
  const normalized = (id: string): string => id.toLowerCase().replace(/[^a-z0-9]/gu, '')
  for (const target of ['opencodego', 'commandcode']) {
    const matches = ids.filter(id => normalized(id) === target)
    console.info(`Provider catalog ${target}: ${matches.length === 0 ? 'not built in; configure an explicit compatible endpoint' : matches.map(id => `${id} (${catalogModels(id).size} models)`).join(', ')}`)
    for (const id of matches) expect(catalogModels(id).size).toBeGreaterThan(0)
  }
  expect(supportedProtocols()).toContain('openai-completions')
  expect(supportedProtocols()).toContain('anthropic-messages')
})
