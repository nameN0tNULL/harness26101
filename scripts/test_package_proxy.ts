import assert from 'node:assert/strict'
import { createServer } from 'node:net'
import { spawn } from 'node:child_process'
import { mkdtemp, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import { pathToFileURL } from 'node:url'

const root = resolve(process.argv[2] ?? 'upstream')
const { createPackageProxy } = await import(pathToFileURL(join(root, 'apps/desktop-host/src/package-proxy.ts')).href)
const destinations: string[] = []
const sockets = new Set<import('node:net').Socket>()
// No real network is forwarded. This fake SOCKS5 server records CONNECT and refuses it.
const socks = createServer(socket => {
  sockets.add(socket)
  socket.on('close', () => sockets.delete(socket))
  socket.on('error', () => undefined)
  let bytes = Buffer.alloc(0)
  let hello = false
  socket.on('data', chunk => {
    bytes = Buffer.concat([bytes, chunk])
    if (!hello) {
      if (bytes.length < 2 || bytes.length < 2 + bytes[1]!) return
      bytes = bytes.subarray(2 + bytes[1]!)
      hello = true
      socket.write(Buffer.from([5, 0]))
    }
    if (bytes.length < 5) return
    const type = bytes[3]
    const n = type === 3 ? 1 + bytes[4]! : type === 1 ? 4 : type === 4 ? 16 : 0
    if (n === 0 || bytes.length < 4 + n + 2) return
    const host = type === 3 ? bytes.subarray(5, 4 + n).toString() : bytes.subarray(4, 4 + n).toString('hex')
    destinations.push(host)
    socket.end(Buffer.from([5, 4, 0, 1, 0, 0, 0, 0, 0, 0]))
  })
})
await new Promise<void>((ok, fail) => { socks.once('error', fail); socks.listen(0, '127.0.0.1', ok) })
const address = socks.address()
assert.ok(address && typeof address !== 'string')
const url = 'socks5://127.0.0.1:' + address.port
const proxy = await createPackageProxy({ get: (name: string) => name.toLowerCase() === 'https_proxy' ? { value: url } : undefined })
const dir = await mkdtemp(join(tmpdir(), 'dsh-package-proxy-'))
try {
  assert.match(proxy.env.HTTPS_PROXY, /^http:\/\/127\.0\.0\.1:/)
  assert.equal(proxy.env.npm_config_https_proxy, proxy.env.HTTPS_PROXY)
  assert.equal(proxy.env.pnpm_config_https_proxy, proxy.env.HTTPS_PROXY)
  assert.equal(proxy.env.GIT_CONFIG_VALUE_0, proxy.env.HTTPS_PROXY)
  await writeFile(join(dir, 'package.json'), '{"name":"dsh-proxy-smoke","version":"1.0.0","private":true}')
  // pnpm 11's --config.fetch-timeout=... remains a string and reaches AbortSignal.timeout.
  // YAML preserves numeric types. Keep the outer process deadline as an independent safety net.
  await writeFile(join(dir, 'pnpm-workspace.yaml'), 'fetchRetries: 0\nfetchTimeout: 3000\n')
  async function probe(command: string, args: string[], host: string): Promise<void> {
    const before = destinations.length
    let output = ''
    const result = await new Promise<string>((ok, fail) => {
      const child = spawn(command, args, { cwd: dir, env: { ...process.env, ...proxy.env, CI: 'true' }, stdio: ['ignore', 'pipe', 'pipe'] })
      const append = (chunk: Buffer) => { output = (output + chunk.toString()).slice(-8000) }
      child.stdout.on('data', append)
      child.stderr.on('data', append)
      const timeout = setTimeout(() => child.kill('SIGKILL'), 18_000)
      child.once('error', error => { clearTimeout(timeout); fail(error) })
      child.once('close', (code, signal) => { clearTimeout(timeout); ok(`exit=${code}, signal=${signal}`) })
    })
    // The mock refuses all CONNECTs, so a nonzero exit is expected. A network
    // observation, not an exit status, is the positive proof of routing.
    assert.ok(destinations.slice(before).includes(host), `${command} failed to route ${host} via SOCKS5; saw ${destinations.slice(before).join(',')}; ${result}\n${output}`)
    console.log(`SOCKS5 CONNECT observed: ${command} -> ${host}`)
  }
  const opts = ['--config.fetch-retries=0']
  await probe('pnpm', ['view', 'dsh-proxy-smoke', '--registry=https://registry-proxy-smoke.invalid', ...opts], 'registry-proxy-smoke.invalid')
  await probe('pnpm', ['add', 'https://codeload.github.com/dsh-proxy-smoke/not-a-real-repository/tar.gz/refs/heads/main', ...opts], 'codeload.github.com')
  await probe('git', ['ls-remote', 'https://github.com/dsh-proxy-smoke/not-a-real-repository.git'], 'github.com')
  console.log('pnpm registry, GitHub tarball and Git transport SOCKS5 smoke: PASS')
} finally {
  await proxy.close()
  for (const socket of sockets) socket.destroy()
  await new Promise<void>(ok => socks.close(() => ok()))
  await rm(dir, { recursive: true, force: true })
}
