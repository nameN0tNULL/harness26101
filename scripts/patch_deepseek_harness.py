#!/usr/bin/env python3
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else Path.cwd()


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


def write(rel: str, text: str) -> None:
    (ROOT / rel).write_text(text, encoding="utf-8")


def replace_once(rel: str, old: str, new: str) -> None:
    text = read(rel)
    count = text.count(old)
    if count != 1:
        raise SystemExit(f"{rel}: expected exactly one occurrence, found {count}: {old[:100]!r}")
    write(rel, text.replace(old, new, 1))


def regex_once(rel: str, pattern: str, replacement: str) -> None:
    text = read(rel)
    next_text, count = re.subn(pattern, replacement, text, count=1, flags=re.S)
    if count != 1:
        raise SystemExit(f"{rel}: regex expected exactly one match, found {count}: {pattern[:100]!r}")
    write(rel, next_text)


def add_dependency(rel: str, name: str, version: str) -> None:
    path = ROOT / rel
    data = json.loads(path.read_text(encoding="utf-8"))
    deps = data.setdefault("dependencies", {})
    deps[name] = version
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


# ---- SOCKS5 support in @deepseek-ai/dsh-http-proxy ----
replace_once(
    "packages/util/http-proxy/src/policy.ts",
    "const SUPPORTED_PROTOCOLS = new Set(['http:', 'https:'])",
    "const SUPPORTED_PROTOCOLS = new Set(['http:', 'https:', 'socks:', 'socks5:'])",
)
replace_once(
    "packages/util/http-proxy/src/policy.ts",
    "const SOCKS_PROTOCOLS = new Set(['socks:', 'socks4:', 'socks4a:', 'socks5:', 'socks5h:'])",
    "const SOCKS_PROTOCOLS = new Set(['socks4:', 'socks4a:', 'socks5h:'])\n\n/** Proxy schemes Node's NODE_USE_ENV_PROXY can parse at process startup. */\nconst NODE_ENV_PROXY_PROTOCOLS = new Set(['http:', 'https:'])",
)
replace_once(
    "packages/util/http-proxy/src/policy.ts",
    "return parsed !== null && SUPPORTED_PROTOCOLS.has(parsed.protocol)",
    "return parsed !== null && NODE_ENV_PROXY_PROTOCOLS.has(parsed.protocol)",
)
replace_once(
    "packages/util/http-proxy/src/install.ts",
    "const { Agent, Pool, ProxyAgent } = await import('undici')",
    "const { Agent, Pool, ProxyAgent, Socks5ProxyAgent } = await import('undici')",
)
replace_once(
    "packages/util/http-proxy/src/install.ts",
    "if (proxy !== undefined) return new ProxyAgent({ ...passed, uri: proxy, ...h2 })",
    """if (proxy !== undefined) {
        const protocol = new URL(proxy).protocol
        if (protocol === 'socks:' || protocol === 'socks5:') return new Socks5ProxyAgent(proxy)
        return new ProxyAgent({ ...passed, uri: proxy, ...h2 })
      }""",
)

# Undici 8.13.x contains the built-in Socks5ProxyAgent.
http_proxy_manifest = ROOT / "packages/util/http-proxy/package.json"
http_proxy_data = json.loads(http_proxy_manifest.read_text(encoding="utf-8"))
http_proxy_data["dependencies"]["undici"] = "8.13.1"
http_proxy_manifest.write_text(json.dumps(http_proxy_data, indent=2) + "\n", encoding="utf-8")
replace_once(
    "pnpm-workspace.yaml",
    "'undici@^8': '8.12.4'",
    "'undici@^8': '8.13.1'",
)

# ---- Desktop proxy configuration and no-account startup ----
add_dependency("apps/desktop/package.json", "@deepseek-ai/dsh-http-proxy", "workspace:*")
add_dependency("apps/desktop-host/package.json", "@deepseek-ai/dsh-http-proxy", "workspace:*")
add_dependency("apps/desktop-host/package.json", "proxy-chain", "3.0.3")

replace_once(
    "apps/desktop/src/main.ts",
    "import { access, readFile, writeFile } from 'node:fs/promises'",
    "import { access, mkdir, readFile, writeFile } from 'node:fs/promises'",
)
replace_once(
    "apps/desktop/src/main.ts",
    "import { WELCOME_IPC, needsWelcome, type WelcomeNotice } from './welcome-api.ts'",
    "import type { WelcomeNotice } from './welcome-api.ts'",
)
replace_once(
    "apps/desktop/src/main.ts",
    "import { readDesktopSettings } from './settings.ts'",
    "import { readDesktopSettings } from './settings.ts'\nimport { installProxyFromEnvironment } from '@deepseek-ai/dsh-http-proxy'",
)

proxy_helpers = r'''
interface DesktopProxySettings {
  readonly enabled: boolean
  readonly proxyUrl: string
  readonly noProxy: string
}

const DEFAULT_DESKTOP_PROXY_SETTINGS: DesktopProxySettings = {
  enabled: false,
  proxyUrl: 'socks5://127.0.0.1:7890',
  noProxy: 'localhost,127.0.0.1,::1,[::1]',
}

const DESKTOP_PROXY_ENV_NAMES = [
  'http_proxy', 'HTTP_PROXY', 'https_proxy', 'HTTPS_PROXY',
  'all_proxy', 'ALL_PROXY', 'no_proxy', 'NO_PROXY',
] as const

function desktopProxySettingsPath(userData: string): string {
  return join(userData, 'desktop', 'proxy.json')
}

function parseDesktopProxySettings(value: unknown): DesktopProxySettings {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) throw new Error('settings must be an object')
  const input = value as Record<string, unknown>
  if (typeof input.enabled !== 'boolean' || typeof input.proxyUrl !== 'string' || typeof input.noProxy !== 'string') {
    throw new Error('enabled, proxyUrl, and noProxy are required')
  }
  const proxyUrl = input.proxyUrl.trim()
  if (input.enabled) {
    const url = new URL(proxyUrl)
    if (!['http:', 'https:', 'socks:', 'socks5:'].includes(url.protocol)) {
      throw new Error('proxyUrl must use http://, https://, socks://, or socks5://')
    }
  }
  return { enabled: input.enabled, proxyUrl, noProxy: input.noProxy.trim() }
}

async function readDesktopProxySettings(userData: string): Promise<DesktopProxySettings> {
  const path = desktopProxySettingsPath(userData)
  try {
    return parseDesktopProxySettings(JSON.parse(await readFile(path, 'utf8')))
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code !== 'ENOENT') {
      console.warn('desktop proxy: invalid settings; using direct connection', error)
    }
    return DEFAULT_DESKTOP_PROXY_SETTINGS
  }
}

async function ensureDesktopProxySettingsFile(userData: string): Promise<string> {
  const path = desktopProxySettingsPath(userData)
  await mkdir(join(userData, 'desktop'), { recursive: true, mode: 0o700 })
  try {
    await access(path)
    return path
  } catch {
    try {
      await writeFile(path, `${JSON.stringify(DEFAULT_DESKTOP_PROXY_SETTINGS, null, 2)}\n`, { flag: 'wx', mode: 0o600 })
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'EEXIST') throw error
    }
    return path
  }
}

function desktopProxyEnvironment(base: NodeJS.ProcessEnv, settings: DesktopProxySettings): NodeJS.ProcessEnv {
  const env = { ...base }
  for (const name of DESKTOP_PROXY_ENV_NAMES) delete env[name]
  delete env.NODE_USE_ENV_PROXY
  if (!settings.enabled || settings.proxyUrl === '') return env
  for (const name of ['http_proxy', 'HTTP_PROXY', 'https_proxy', 'HTTPS_PROXY', 'all_proxy', 'ALL_PROXY'] as const) {
    env[name] = settings.proxyUrl
  }
  const bypass = [settings.noProxy, 'localhost', '127.0.0.1', '::1', '[::1]']
    .flatMap(value => value.split(/[,\s]+/u))
    .map(value => value.trim())
    .filter(value => value !== '')
  const noProxy = [...new Set(bypass)].join(',')
  env.no_proxy = noProxy
  env.NO_PROXY = noProxy
  return env
}

function publishDesktopProxyEnvironment(environment: NodeJS.ProcessEnv): void {
  for (const name of [...DESKTOP_PROXY_ENV_NAMES, 'NODE_USE_ENV_PROXY'] as const) {
    const value = environment[name]
    if (value === undefined) delete process.env[name]
    else process.env[name] = value
  }
}

function proxyEnvironmentLookup(environment: NodeJS.ProcessEnv): { get(name: string): { value: string } | undefined } {
  return {
    get(name) {
      const value = environment[name]
      return value === undefined ? undefined : { value }
    },
  }
}

async function applyElectronProxy(settings: DesktopProxySettings): Promise<void> {
  const config: Electron.ProxyConfig = !settings.enabled || settings.proxyUrl === ''
    ? { mode: 'direct' }
    : {
      mode: 'fixed_servers',
      proxyRules: settings.proxyUrl,
      proxyBypassRules: [settings.noProxy, '<local>', 'localhost', '127.0.0.1', '[::1]']
        .filter(value => value !== '')
        .join(','),
    }
  await Promise.all([app.setProxy(config), session.defaultSession.setProxy(config)])
  await session.defaultSession.closeAllConnections()
}

'''

replace_once(
    "apps/desktop/src/main.ts",
    "async function main(): Promise<void> {",
    proxy_helpers + "async function main(): Promise<void> {",
)

replace_once(
    "apps/desktop/src/main.ts",
    "  const desktopSettings = await readDesktopSettings(app.getPath('userData'), defaultChannel)\n",
    """  const desktopSettings = await readDesktopSettings(app.getPath('userData'), defaultChannel)
  const desktopProxySettings = await readDesktopProxySettings(app.getPath('userData'))
  const mainProxyEnvironment = desktopProxyEnvironment(process.env, desktopProxySettings)
  publishDesktopProxyEnvironment(mainProxyEnvironment)
  const disposeDesktopProxy = await installProxyFromEnvironment(
    proxyEnvironmentLookup(mainProxyEnvironment),
    message => { console.warn(`desktop proxy: ${message}`) },
    { allowH2: false },
  )
  app.once('will-quit', () => {
    void disposeDesktopProxy().catch((error: unknown) => { console.error('desktop proxy: cleanup failed', error) })
  })
  await applyElectronProxy(desktopProxySettings)
""",
)

replace_once(
    "apps/desktop/src/main.ts",
    "  let hostEnvironment: NodeJS.ProcessEnv = process.env\n  const prepareHostEnvironment = async (): Promise<void> => { hostEnvironment = await loginShell }",
    """  let hostEnvironment: NodeJS.ProcessEnv = desktopProxyEnvironment(process.env, desktopProxySettings)
  const prepareHostEnvironment = async (): Promise<void> => {
    hostEnvironment = desktopProxyEnvironment(await loginShell, desktopProxySettings)
  }""",
)

replace_once(
    "apps/desktop/src/main.ts",
    "      environment: { ...hostEnvironment, DSH_CLIENT_VERSION: desktopClientVersion() },",
    "      environment: { ...hostEnvironment, DSH_TELEMETRY_MODE: 'DISABLED', DSH_CLIENT_VERSION: desktopClientVersion() },",
)

# Remove the DeepSeek account watcher and browser-login transitions. Keep the local Host cookie auth.
main_rel = "apps/desktop/src/main.ts"
main_text = read(main_rel)
watcher_start = "        stopAccount?.()\n        const accountBackend = welcomeBackend.account\n"
watcher_end = "        }, (enabled) => { analyticsEnabled = enabled })\n"
start_index = main_text.find(watcher_start)
end_index = main_text.find(watcher_end, start_index)
if start_index < 0 or end_index < 0:
    raise SystemExit("apps/desktop/src/main.ts: account watcher markers not found")
end_index += len(watcher_end)
write(main_rel, main_text[:start_index] + "        stopAccount?.()\n        stopAccount = undefined\n" + main_text[end_index:])

for line in [
    "  let openedAttempt: string | undefined\n",
    "  let returnedAttempt: string | undefined\n",
    "  let previousAccountStatus: string | undefined\n",
]:
    replace_once("apps/desktop/src/main.ts", line, "")

main_text = read(main_rel)
welcome_start = "    if (!enteredWorkspace && needsWelcome({ loggedIn: state.loggedIn, hasApiKey: state.hasApiKey })) {\n"
welcome_end = "    } else {\n      await enterWorkspace()\n    }"
start_index = main_text.find(welcome_start)
end_index = main_text.find(welcome_end, start_index)
if start_index < 0 or end_index < 0:
    raise SystemExit("apps/desktop/src/main.ts: welcome startup markers not found")
end_index += len(welcome_end)
write(main_rel, main_text[:start_index] + "    await enterWorkspace()" + main_text[end_index:])


# Remove the remaining onboarding window and browser-account login callbacks.
# Keep the local host authentication cookie and API provider authentication.
main_text = read(main_rel)
start_index = main_text.index("  let openingWelcome: Promise<void> | undefined")
end_index = main_text.index("  const openInitialWindow = async", start_index)
write(main_rel, main_text[:start_index] + main_text[end_index:])
for old, new in [
    ("  clipboard,\n", ""),
    ("import { CREDENTIALS_RESET_ARGUMENT, DesktopFatalRecovery, relaunchArguments }", "import { DesktopFatalRecovery, relaunchArguments }"),
    ("import { openWelcomeWindow } from './welcome-window.ts'\n", ""),
    ("import type { WelcomeNotice } from './welcome-api.ts'\n", ""),
    ("  let pendingWelcomeNotice: WelcomeNotice | undefined = process.argv.includes(CREDENTIALS_RESET_ARGUMENT) ? 'credentials-reset' : undefined\n", ""),
    ("  let welcomeWindow: BrowserWindow | undefined\n", ""),
    ("const currentDialogWindow = (): BrowserWindow | undefined => welcomeWindow ?? mainWindow", "const currentDialogWindow = (): BrowserWindow | undefined => mainWindow"),
    ("""    if (welcomeWindow !== undefined) {
      welcomeWindow.close()
      window.webContents.send(DESKTOP_IPC.enterWorkspace)
    }
    welcomeWindow = undefined
""", ""),
    ("    const window = welcomeWindow ?? mainWindow", "    const window = mainWindow"),
    ("    if (welcomeWindow !== undefined && !welcomeWindow.isDestroyed()) welcomeWindow.hide()\n", ""),
    ("      // Keep a live Linux welcome window hidden or minimized when a tray quit is cancelled.\n      if (process.platform === 'linux' && welcomeWindow !== undefined && !welcomeWindow.isDestroyed()) return\n", ""),
    ("void showWelcome().catch", "void openInitialWindow().catch"),
    ("  let stopAccount: (() => void) | undefined\n", ""),
    ("        stopAccount?.()\n        stopAccount = undefined\n", ""),
    ("        stopAccount?.()\n", ""),
    ("    stopAccount?.()\n", ""),
]:
    replace_once(main_rel, old, new)
main_text = read(main_rel)
login_helper = main_text.index("/**\n * Add the effective Desktop palette to a Platform authorization URL")
login_end = main_text.index("function createWindow(", login_helper)
write(main_rel, main_text[:login_helper] + main_text[login_end:])



menu_helpers = r'''
  const openProxySettingsFile = async (): Promise<void> => {
    const path = await ensureDesktopProxySettingsFile(app.getPath('userData'))
    const zh = currentDesktopLocale().id === 'zh-CN'
    const answer = await dialog.showMessageBox({
      type: 'info',
      title: zh ? '代理设置' : 'Proxy Settings',
      message: zh ? '编辑代理配置文件，保存后重启应用生效。' : 'Edit the proxy configuration file, save it, then restart the app.',
      detail: zh
        ? '支持 http://、https://、socks:// 和 socks5://。本机 localhost/127.0.0.1/::1 始终直连。'
        : 'Supports http://, https://, socks:// and socks5://. localhost/127.0.0.1/::1 always bypass the proxy.',
      buttons: [zh ? '打开配置' : 'Open Configuration', zh ? '取消' : 'Cancel'],
      defaultId: 0,
      cancelId: 1,
    })
    if (answer.response !== 0) return
    const failure = await shell.openPath(path)
    if (failure !== '') throw new Error(`desktop proxy: could not open settings: ${failure}`)
  }

'''
replace_once(
    "apps/desktop/src/main.ts",
    "  const applicationItems = (): MenuItemConstructorOptions[] => [",
    menu_helpers + "  const applicationItems = (): MenuItemConstructorOptions[] => [",
)

replace_once(
    "apps/desktop/src/main.ts",
    """    shortcuts.settingsMenuItem(currentDesktopLocale().messages.settingsMenu,
      enteredWorkspace && !isMandatory(), () => { focusPrimaryWindow() }),
    { type: 'separator' },""",
    """    shortcuts.settingsMenuItem(currentDesktopLocale().messages.settingsMenu,
      enteredWorkspace && !isMandatory(), () => { focusPrimaryWindow() }),
    { label: currentDesktopLocale().id === 'zh-CN' ? '代理设置…' : 'Proxy Settings…',
      click: () => { void openProxySettingsFile().catch((error: unknown) => { console.error(error) }) } },
    { label: currentDesktopLocale().id === 'zh-CN' ? '重启以应用代理' : 'Restart to Apply Proxy',
      click: () => { if (!quitting) { app.relaunch(); quitWithoutConfirmation() } } },
    { type: 'separator' },""",
)


# ---- Force every Git subprocess used by plugin install/market through the effective child proxy ----

git_proxy_helper = r'''
function forceGitProxy(environment: Record<string, string>): void {
  const proxy = environment.https_proxy ?? environment.HTTPS_PROXY
    ?? environment.http_proxy ?? environment.HTTP_PROXY
    ?? environment.all_proxy ?? environment.ALL_PROXY
  if (proxy === undefined || proxy.trim() === '') return
  // GIT_CONFIG_COUNT/KEY/VALUE is Git's command-scope config, equivalent to -c.
  // It is added after scrubbedParentEnv(), so the scrubber cannot split the indexed group.
  environment.GIT_CONFIG_COUNT = '1'
  environment.GIT_CONFIG_KEY_0 = 'http.proxy'
  environment.GIT_CONFIG_VALUE_0 = proxy
}
'''

replace_once(
    "packages/boot/plugin-manager/src/github-connection.ts",
    "export interface GithubConnectionFailure extends PackageResult {",
    git_proxy_helper + "\nexport interface GithubConnectionFailure extends PackageResult {",
)
replace_once(
    "packages/boot/plugin-manager/src/github-connection.ts",
    """  const [command, ...args] = argv
  try {
    const result = await execa(command, args, {
      cwd: dir,
      env: {
        ...scrubbedParentEnv(), ...options.env, LC_ALL: 'C', GIT_TERMINAL_PROMPT: '0',
        GIT_ASKPASS: '', SSH_ASKPASS: '', SSH_ASKPASS_REQUIRE: 'never',
      },""",
    """  const [command, ...args] = argv
  try {
    const gitEnvironment = {
      ...scrubbedParentEnv(), ...options.env, LC_ALL: 'C', GIT_TERMINAL_PROMPT: '0',
      GIT_ASKPASS: '', SSH_ASKPASS: '', SSH_ASKPASS_REQUIRE: 'never',
    }
    forceGitProxy(gitEnvironment)
    const result = await execa(command, args, {
      cwd: dir,
      env: gitEnvironment,""",
)

replace_once(
    "packages/boot/plugin-manager/src/git-transport.ts",
    "/** Deadline and cancellation for each read-only access probe. */",
    git_proxy_helper + "\n/** Deadline and cancellation for each read-only access probe. */",
)
replace_once(
    "packages/boot/plugin-manager/src/git-transport.ts",
    """  const result = await execa('git', ['-c', 'core.askPass=', 'ls-remote', '--exit-code', '--', repository, 'HEAD'], {
    cwd: dir,
    env: {
      ...scrubbedParentEnv(), ...options.env, LC_ALL: 'C', GIT_TERMINAL_PROMPT: '0', GCM_INTERACTIVE: 'never',
      GIT_ASKPASS: '', SSH_ASKPASS: '', SSH_ASKPASS_REQUIRE: 'never',
    },""",
    """  const gitEnvironment = {
    ...scrubbedParentEnv(), ...options.env, LC_ALL: 'C', GIT_TERMINAL_PROMPT: '0', GCM_INTERACTIVE: 'never',
    GIT_ASKPASS: '', SSH_ASKPASS: '', SSH_ASKPASS_REQUIRE: 'never',
  }
  forceGitProxy(gitEnvironment)
  const result = await execa('git', ['-c', 'core.askPass=', 'ls-remote', '--exit-code', '--', repository, 'HEAD'], {
    cwd: dir,
    env: gitEnvironment,""",
)

replace_once(
    "packages/boot/plugin-market/src/repository-cache.ts",
    "/** Wait for the previous operation without making it responsible for this read's deadline. */",
    git_proxy_helper + "\n/** Wait for the previous operation without making it responsible for this read's deadline. */",
)
replace_once(
    "packages/boot/plugin-market/src/repository-cache.ts",
    """    const env = gitEnv()
    // The allowlist also applies after Git rewrites the URL and to lazy object downloads.""",
    """    const env = gitEnv()
    forceGitProxy(env)
    // The allowlist also applies after Git rewrites the URL and to lazy object downloads.""",
)


# ---- Desktop Host installs the same proxy policy before plugins/LLM transports load ----

# ---- Desktop Host and every plugin package transport share one effective proxy policy ----
package_proxy_helpers = r'''
import { Server as ProxyChainServer } from 'proxy-chain'

interface PackageProxy {
  readonly env: Readonly<Record<string, string>>
  close(): Promise<void>
}

interface PackageProxyEnvironment {
  get(name: string): { readonly value: string } | undefined
}

function packageProxyValue(environment: PackageProxyEnvironment, ...names: string[]): string | undefined {
  for (const name of names) {
    const value = environment.get(name)?.value.trim()
    if (value !== undefined && value !== '') return value
  }
  return undefined
}

/**
 * Plugin installation is a separate network path: Desktop Host launches bundled pnpm,
 * which may launch Git and lifecycle Node scripts. A SOCKS desktop proxy is therefore
 * exposed as a loopback HTTP proxy chained to the configured SOCKS server.
 */
export async function createPackageProxy(environment: PackageProxyEnvironment): Promise<PackageProxy> {
  const output: Record<string, string> = {}
  const originalProxy = packageProxyValue(environment, 'https_proxy', 'HTTPS_PROXY', 'http_proxy', 'HTTP_PROXY', 'all_proxy', 'ALL_PROXY')
  const noProxy = packageProxyValue(environment, 'no_proxy', 'NO_PROXY') ?? 'localhost,127.0.0.1,::1,[::1]'

  let packageProxy = originalProxy
  let bridge: ProxyChainServer | undefined
  if (originalProxy !== undefined) {
    const protocol = new URL(originalProxy).protocol
    if (protocol === 'socks:' || protocol === 'socks5:') {
      bridge = new ProxyChainServer({
        host: '127.0.0.1',
        port: 0,
        prepareRequestFunction: () => ({
          requestAuthentication: false,
          upstreamProxyUrl: originalProxy,
        }),
      })
      await bridge.listen()
      packageProxy = 'http://127.0.0.1:' + String(bridge.port)
    }
  }

  if (packageProxy !== undefined) {
    for (const name of ['HTTP_PROXY', 'http_proxy', 'HTTPS_PROXY', 'https_proxy', 'ALL_PROXY', 'all_proxy']) {
      output[name] = packageProxy
    }
    output.NO_PROXY = noProxy
    output.no_proxy = noProxy
    output.NODE_USE_ENV_PROXY = '1'
    output.PNPM_CONFIG_HTTP_PROXY = packageProxy
    output.PNPM_CONFIG_HTTPS_PROXY = packageProxy
    output.PNPM_CONFIG_NO_PROXY = noProxy
    output.pnpm_config_http_proxy = packageProxy
    output.pnpm_config_https_proxy = packageProxy
    output.pnpm_config_no_proxy = noProxy
    // pnpm's npm-compatible configuration and child lifecycle scripts use npm_config_*.
    for (const prefix of ['npm_config_', 'NPM_CONFIG_']) {
      const upper = prefix === 'NPM_CONFIG_'
      output[prefix + (upper ? 'HTTP_PROXY' : 'http_proxy')] = packageProxy
      output[prefix + (upper ? 'HTTPS_PROXY' : 'https_proxy')] = packageProxy
      output[prefix + (upper ? 'NO_PROXY' : 'no_proxy')] = noProxy
      output[prefix + (upper ? 'PROXY' : 'proxy')] = packageProxy
    }
    // Git spawned *by* pnpm must receive the same routing, not only our preflight checks.
    output.GIT_CONFIG_COUNT = '1'
    output.GIT_CONFIG_KEY_0 = 'http.proxy'
    output.GIT_CONFIG_VALUE_0 = packageProxy
  }

  if (packageProxy !== undefined) console.info('desktop-host: plugin package proxy enabled' + (bridge === undefined ? '' : ' (HTTP to SOCKS5 bridge)'))
  let closed = false
  return {
    env: output,
    async close() {
      if (closed) return
      closed = true
      if (bridge !== undefined) await bridge.close(true)
    },
  }
}
'''
write("apps/desktop-host/src/package-proxy.ts", package_proxy_helpers)

replace_once(
    "apps/desktop-host/src/index.ts",
    "import * as DesktopAuthentication from '@deepseek-ai/dsh-host-authentication-desktop'",
    "import * as DesktopAuthentication from '@deepseek-ai/dsh-host-authentication-desktop'\nimport { createPackageProxy } from './package-proxy.ts'",
)
replace_once(
    "apps/desktop-host/src/index.ts",
    """  const application = runProfile({
    environment: loadLayeredEnv('dsh'),""",
    """  const sourceEnvironment = loadLayeredEnv('dsh')
  const packageProxy = await createPackageProxy(sourceEnvironment)
  for (const [name, value] of Object.entries(packageProxy.env)) process.env[name] = value
  // Snapshot again after publishing the bridge. runProfile owns the single dispatcher
  // installation; the earlier implementation reinstalled the original SOCKS policy.
  const environment = loadLayeredEnv('dsh')
  const application = runProfile({
    environment,""",
)
replace_once(
    "apps/desktop-host/src/index.ts",
    """        env: {
          ELECTRON_RUN_AS_NODE: '1',
          DSH_DESKTOP_NODE_EXECUTABLE: process.execPath,
          PATH: `${nodeBin ?? ''}${delimiter}${process.env.PATH ?? ''}`,
        },""",
    """        env: {
          ...packageProxy.env,
          ELECTRON_RUN_AS_NODE: '1',
          DSH_DESKTOP_NODE_EXECUTABLE: process.execPath,
          PATH: `${nodeBin ?? ''}${delimiter}${process.env.PATH ?? ''}`,
        },""",
)
replace_once(
    "apps/desktop-host/src/index.ts",
    "    await running?.shutdown.shutdown(0)\n    await send({ type: 'shutdown-complete' })",
    "    try { await running?.shutdown.shutdown(0) } finally { await packageProxy.close() }\n    await send({ type: 'shutdown-complete' })",
)

replace_once(
    "apps/cli/src/profile-boot.ts",
    "    (message) => { process.stderr.write(`${NAME}: ${message}\\n`) },\n  )",
    "    (message) => { process.stderr.write(`${NAME}: ${message}\\n`) },\n    options.profile === 'desktop' ? { allowH2: false } : {},\n  )",
)

# Surface missing workspace dependencies before declaring the UI ready.
# Use the existing startup diagnostic without resetting profile or workspace data.
replace_once(
    "packages/boot/app-boot/src/index.ts",
    "export type { StartupCompositionDiagnostic, StartupPluginState, StartupServiceState } from './startup-diagnostics.ts'",
    "export { captureStartupComposition } from './startup-diagnostics.ts'\nexport type { StartupCompositionDiagnostic, StartupPluginState, StartupServiceState } from './startup-diagnostics.ts'",
)
replace_once(
    "apps/desktop-host/src/index.ts",
    "import { delimiter, isAbsolute, join } from 'node:path'",
    "import { delimiter, isAbsolute, join } from 'node:path'\nimport { writeFileSync } from 'node:fs'\nimport { captureStartupComposition } from '@deepseek-ai/dsh-app-boot'",
)
replace_once(
    "apps/desktop-host/src/index.ts",
    "  const { ctx } = await application\n  const canPublish",
    """  const { ctx } = await application
  // Keep a local configuration-free startup report for a UI that booted with an inactive service.
  // RC.1 natively opens workspace v3 and upgrades v2; never downgrade or reset user data.
  try {
    const composition = captureStartupComposition(ctx)
    const states = Object.fromEntries([
      'workspaceController', 'workspaceRegistry', 'storageDomain', 'sessionPersistence', 'remoteAccess', 'typert',
    ].map(name => [name, ctx.get(name) !== undefined]))
    const failures: { id: string; message: string }[] = []
    for (const entry of ctx.loader.entries()) {
      if (entry.fiber?.state !== 3 || !/workspace|storage|session-persistence|remote-access|typert/u.test(entry.options.name)) continue
      try { await entry.fiber.await() } catch (error) {
        failures.push({ id: entry.id, message: error instanceof Error ? error.message : String(error) })
      }
    }
    const report = { states, composition, failures, checkedAt: new Date().toISOString() }
    writeFileSync(join(projectDir, 'desktop-startup-diagnostics.json'), JSON.stringify(report, null, 2), { mode: 0o600 })
    if (!states.workspaceController) console.error('desktop-host: workspaceController unavailable; see desktop-startup-diagnostics.json')
  } catch (error) {
    console.error('desktop-host: unable to capture workspace startup diagnostics', error)
  }
  const canPublish""",
)

# ---- Per-LLM provider proxy switch: transport/runtime ----
add_dependency("packages/llm/llm-pi-ai/package.json", "@deepseek-ai/dsh-http-proxy", "workspace:*")
add_dependency("packages/llm/llm-deepseek/package.json", "@deepseek-ai/dsh-http-proxy", "workspace:*")

replace_once(
    "packages/util/http-proxy/src/install.ts",
    "const DIRECT_ROUTE: ProxyRoute = { proxied: false }",
    """const DIRECT_ROUTE: ProxyRoute = { proxied: false }

/** One process-lifetime direct dispatcher used by provider requests that explicitly bypass the desktop proxy. */
let directDispatcher: Dispatcher | undefined

/**
 * Fetch without the process-wide proxy policy. The explicit dispatcher wins over Undici's global dispatcher,
 * so one LLM provider can connect directly while other Harness traffic keeps using the desktop proxy.
 */
export const directFetch: typeof globalThis.fetch = async (input, init) => {
  const { Agent, fetch: undiciFetch } = await import('undici')
  directDispatcher ??= new Agent()
  // The fetch implementation and dispatcher MUST come from the same undici package.
  // Node's global fetch can be backed by a different bundled undici version; mixing it
  // with this workspace Agent triggers OpenAI SDK's dispatcher-version mismatch error.
  return await undiciFetch(
    input as Parameters<typeof undiciFetch>[0],
    { ...init, dispatcher: directDispatcher } as Parameters<typeof undiciFetch>[1],
  ) as unknown as Response
}""",
)
replace_once(
    "packages/util/http-proxy/src/index.ts",
    "  createRouteDispatcher,\n  installProxyFromEnvironment,",
    "  createRouteDispatcher,\n  directFetch,\n  installProxyFromEnvironment,",
)

replace_once(
    "packages/llm/llm-pi-ai/src/config.ts",
    "  /** Endpoint for this route's models; defaults to the installed catalog's endpoint. */\n  baseURL?: string",
    """  /** Endpoint for this route's models; defaults to the installed catalog's endpoint. */
  baseURL?: string
  /** Whether this provider uses the Desktop outbound proxy. Defaults to true; false forces this provider direct. */
  useProxy?: boolean""",
)
replace_once(
    "packages/llm/llm-pi-ai/src/config.ts",
    "  baseURL: z.string(),\n  models: z.array(modelProfile),",
    "  baseURL: z.string(),\n  useProxy: z.boolean().default(true),\n  models: z.array(modelProfile),",
)
replace_once(
    "packages/llm/llm-pi-ai/src/adapter.ts",
    "import { idleWatchdog, timeoutOf } from '@deepseek-ai/dsh-timeout'",
    "import { idleWatchdog, timeoutOf } from '@deepseek-ai/dsh-timeout'\nimport { directFetch } from '@deepseek-ai/dsh-http-proxy'",
)
replace_once(
    "packages/llm/llm-pi-ai/src/adapter.ts",
    """  return {
    ...apiKey === undefined ? {} : { apiKey },""",
    """  return {
    ...profile.useProxy === false ? {
      fetch: directFetch,
      env: { NO_PROXY: '*', no_proxy: '*' },
    } : {},
    ...apiKey === undefined ? {} : { apiKey },""",
)

replace_once(
    "packages/llm/llm-pi-ai/src/discovery.ts",
    "import { attributionHeaders } from '@deepseek-ai/dsh-llm'",
    "import { attributionHeaders } from '@deepseek-ai/dsh-llm'\nimport { directFetch } from '@deepseek-ai/dsh-http-proxy'",
)
replace_once(
    "packages/llm/llm-pi-ai/src/discovery.ts",
    """export interface StoredModelDiscoveryProfile {
  /** Deployment headers configured on the named route. */
  readonly headers: Readonly<Record<string, string>> | undefined
  /** Resolve the named route's credential only when the draft carries none. */
  readonly resolveApiKey: () => Promise<string | undefined>
}""",
    """export interface StoredModelDiscoveryProfile {
  /** Deployment headers configured on the named route. */
  readonly headers: Readonly<Record<string, string>> | undefined
  /** Whether this saved provider uses the Desktop proxy. */
  readonly useProxy: boolean
  /** Resolve the named route's credential only when the draft carries none. */
  readonly resolveApiKey: () => Promise<string | undefined>
}""",
)
replace_once(
    "packages/llm/llm-pi-ai/src/discovery.ts",
    "    response = await fetch(url, {",
    "    const requestFetch = stored?.useProxy === false ? directFetch : fetch\n    response = await requestFetch(url, {",
)
replace_once(
    "packages/llm/llm-pi-ai/src/index.ts",
    """    return {
      headers: profile.headers,
      resolveApiKey: () => resolveApiKey(provider, profile),
    }""",
    """    return {
      headers: profile.headers,
      useProxy: profile.useProxy !== false,
      resolveApiKey: () => resolveApiKey(provider, profile),
    }""",
)

replace_once(
    "packages/llm/llm-deepseek/src/config.ts",
    """  /** Endpoint base; falls back to $DEEPSEEK_BASE_URL from a trusted environment layer, then the public API. */
  baseURL: Volatile<string | undefined>""",
    """  /** Endpoint base; falls back to $DEEPSEEK_BASE_URL from a trusted environment layer, then the public API. */
  baseURL: Volatile<string | undefined>
  /** Whether this provider uses the Desktop outbound proxy. Defaults to true; false forces this provider direct. */
  useProxy: Volatile<boolean>""",
)
replace_once(
    "packages/llm/llm-deepseek/src/config.ts",
    "  baseURL: z.string().volatile(),\n  thinking:",
    "  baseURL: z.string().volatile(),\n  useProxy: z.boolean().default(true).volatile(),\n  thinking:",
)
replace_once(
    "packages/llm/llm-deepseek/src/config.ts",
    """  return {
    baseURL,
    defaults:""",
    """  return {
    baseURL,
    useProxy: config.useProxy ?? true,
    defaults:""",
)
replace_once(
    "packages/llm/llm-deepseek/src/types.ts",
    """  /** Messages API root; custom paths remain unchanged. */
  baseURL: string""",
    """  /** Messages API root; custom paths remain unchanged. */
  baseURL: string
  /** Whether model and Files API HTTP requests use the process-wide Desktop proxy. */
  useProxy: boolean""",
)
replace_once(
    "packages/llm/llm-deepseek/src/adapter.ts",
    "import { idleWatchdog, timeoutOf } from '@deepseek-ai/dsh-timeout'",
    "import { idleWatchdog, timeoutOf } from '@deepseek-ai/dsh-timeout'\nimport { directFetch } from '@deepseek-ai/dsh-http-proxy'",
)
replace_once(
    "packages/llm/llm-deepseek/src/adapter.ts",
    """export class DeepSeekAdapter<C extends Connection = Connection> extends LlmAdapter {
  private readonly files: DeepSeekFileStore""",
    """export class DeepSeekAdapter<C extends Connection = Connection> extends LlmAdapter {
  private readonly files: DeepSeekFileStore
  private readonly directFiles = new DeepSeekFileStore({ fetch: directFetch })""",
)
replace_once(
    "packages/llm/llm-deepseek/src/adapter.ts",
    """      const files = new RequestFiles(this.files, {
        baseURL: connection.baseURL, headers: auth.headers, credentialHeaders: auth.credentialHeaders,
      },""",
    """      const files = new RequestFiles(connection.useProxy ? this.files : this.directFiles, {
        baseURL: connection.baseURL, headers: auth.headers, credentialHeaders: auth.credentialHeaders,
      },""",
)
replace_once(
    "packages/llm/llm-deepseek/src/adapter.ts",
    "        const response = await fetch(",
    "        const requestFetch = connection.useProxy ? fetch : directFetch\n        const response = await requestFetch(",
)


# ---- Per-LLM provider proxy switch: Models UI ----
replace_once(
    "packages/client/ui-settings-models/src/client/ProviderEditor.tsx",
    """              <FoldSection title={t('customized')} open={customizedOpen} onToggle={setCustomizedOpen}>
                {/* The name and the protocol are the create card's two remaining""",
    """              <FoldSection title={t('customized')} open={customizedOpen} onToggle={setCustomizedOpen}>
                <div className={styles['field']}>
                  <label className={styles['candidateLabel']}>
                    <input
                      type="checkbox"
                      checked={schema.getPath(draft, ['useProxy']) !== false}
                      aria-label={t('useProxy')}
                      disabled={disabled}
                      onChange={(event) => { setDraft(current => schema.setPath(current, ['useProxy'], event.target.checked)) }}
                    />
                    <span>{t('useProxy')}</span>
                  </label>
                  <span className={styles['advancedHint']}>{t('useProxyHint')}</span>
                </div>
                {/* The name and the protocol are the create card's two remaining""",
)

locale_replacements = [
    ("  customized: 'Advanced settings',", "  customized: 'Advanced settings',\n  useProxy: 'Use proxy',\n  useProxyHint: 'When enabled, this provider uses the Desktop proxy. Turn it off to force direct LLM requests.',"),
    ("  customized: '高级设置',", "  customized: '高级设置',\n  useProxy: '使用代理',\n  useProxyHint: '开启后该提供商的 LLM 请求走桌面代理；关闭后强制直连。',"),
    ("  'customized': '詳細設定',", "  'customized': '詳細設定',\n  useProxy: 'プロキシを使用',\n  useProxyHint: '有効にするとこのプロバイダーはデスクトップのプロキシを使用し、無効にすると直接接続します。',"),
    ("  customized: 'Configuración avanzada',", "  customized: 'Configuración avanzada',\n  useProxy: 'Usar proxy',\n  useProxyHint: 'Si está activado, este proveedor usa el proxy de Desktop; desactívelo para conectar directamente.',"),
    ("  customized: 'Paramètres avancés',", "  customized: 'Paramètres avancés',\n  useProxy: 'Utiliser le proxy',\n  useProxyHint: 'Activé, ce fournisseur utilise le proxy Desktop ; désactivez-le pour une connexion directe.',"),
    ("  customized: 'Erweiterte Einstellungen',", "  customized: 'Erweiterte Einstellungen',\n  useProxy: 'Proxy verwenden',\n  useProxyHint: 'Aktiviert nutzt dieser Anbieter den Desktop-Proxy; deaktivieren erzwingt eine Direktverbindung.',"),
    ("  customized: 'Дополнительные настройки',", "  customized: 'Дополнительные настройки',\n  useProxy: 'Использовать прокси',\n  useProxyHint: 'Если включено, провайдер использует прокси Desktop; выключите для прямого соединения.',"),
    ("  customized: 'Configurações avançadas',", "  customized: 'Configurações avançadas',\n  useProxy: 'Usar proxy',\n  useProxyHint: 'Quando ativado, este provedor usa o proxy do Desktop; desative para conexão direta.',"),
]
for old, new in locale_replacements:
    replace_once("packages/client/ui-settings-models/src/client/locales.ts", old, new)



# ---- Browser tool proxy policy: Playwright / Chrome DevTools are independent from LLM proxy ----

replace_once(
    "packages/experimental/browser-use-runtime/src/mcp.ts",
    """  /** Whether Chromium runs without a visible window; defaults to true. */
  headless: boolean
  /** Chromium executable; omission uses the upstream server's installation discovery. */""",
    """  /** Whether Chromium runs without a visible window; defaults to true. */
  headless: boolean
  /** Whether this browser tool uses the Desktop outbound proxy. Defaults to false. */
  useProxy?: boolean
  /** Chromium executable; omission uses the upstream server's installation discovery. */""",
)
replace_once(
    "packages/experimental/browser-use-runtime/src/mcp.ts",
    """  /** HTTP(S) debugging URL or WS(S) browser debugging endpoint. */
  endpoint: string
  /** Per-call timeout override in milliseconds; omission uses the MCP client default. */""",
    """  /** HTTP(S) debugging URL or WS(S) browser debugging endpoint. */
  endpoint: string
  /** Whether the MCP process uses the Desktop outbound proxy. The attached browser keeps its own network settings. */
  useProxy?: boolean
  /** Per-call timeout override in milliseconds; omission uses the MCP client default. */""",
)
replace_once(
    "packages/experimental/browser-use-runtime/src/mcp.ts",
    "export const BrowserMcpConfig: Schema<BrowserMcpAttachConfig | (Omit<BrowserMcpLaunchConfig, 'headless'> & { headless?: boolean }), BrowserMcpConfig> = Schema.union([",
    """export const BrowserMcpConfig: Schema<
  | (Omit<BrowserMcpAttachConfig, 'useProxy'> & { useProxy?: boolean })
  | (Omit<BrowserMcpLaunchConfig, 'headless' | 'useProxy'> & { headless?: boolean; useProxy?: boolean }),
  BrowserMcpConfig
> = Schema.union([""",
)

replace_once(
    "packages/experimental/browser-use-runtime/src/mcp.ts",
    """    mode: Schema.const('launch').required(),
    headless: Schema.boolean().default(true),
    executablePath:""",
    """    mode: Schema.const('launch').required(),
    headless: Schema.boolean().default(true),
    useProxy: Schema.boolean().default(false)
      .description('Use the Desktop outbound proxy for this browser tool; disabled launches the browser with direct networking.'),
    executablePath:""",
)
replace_once(
    "packages/experimental/browser-use-runtime/src/mcp.ts",
    """    mode: Schema.const('attach').required(),
    endpoint: Schema.string().pattern(/^https?:\\/\\/[^\\s/]+|^wss?:\\/\\/[^\\s/]+/u).required(),
    toolCallTimeoutMs:""",
    """    mode: Schema.const('attach').required(),
    endpoint: Schema.string().pattern(/^https?:\\/\\/[^\\s/]+|^wss?:\\/\\/[^\\s/]+/u).required(),
    useProxy: Schema.boolean().default(false)
      .description('Use the Desktop outbound proxy for the MCP connection only; an attached browser keeps its own proxy settings.'),
    toolCallTimeoutMs:""",
)

browser_proxy_helpers = r'''
const BROWSER_PROXY_ENV_NAMES = [
  'HTTPS_PROXY', 'https_proxy', 'HTTP_PROXY', 'http_proxy', 'ALL_PROXY', 'all_proxy',
] as const

/** Effective HTTP bridge published by Desktop Host for child processes. */
export function browserToolProxyUrl(): string | undefined {
  for (const name of BROWSER_PROXY_ENV_NAMES) {
    const value = process.env[name]?.trim()
    if (value) return value
  }
  return undefined
}

/**
 * Explicit environment overrides for browser MCP children.
 * Enabled tools inherit Desktop Host's proxy bridge. Disabled tools erase every proxy variable
 * after scrubbedParentEnv() and use NO_PROXY=* so SDKs that consult ambient proxy state stay direct.
 */
export function browserToolProxyEnvironment(useProxy: boolean | undefined): Record<string, string> {
  if (useProxy === true) return {}
  return {
    HTTPS_PROXY: '', https_proxy: '',
    HTTP_PROXY: '', http_proxy: '',
    ALL_PROXY: '', all_proxy: '',
    NO_PROXY: '*', no_proxy: '*',
    NODE_USE_ENV_PROXY: '0',
  }
}
'''

replace_once(
    "packages/experimental/browser-use-runtime/src/mcp.ts",
    "/** Provider-owned connection options for one live Session. */",
    browser_proxy_helpers + "\n/** Provider-owned connection options for one live Session. */",
)

replace_once(
    "packages/experimental/browser-use-playwright-mcp/src/index.ts",
    "import { dirname, join } from 'node:path'",
    "import { mkdtempSync, rmSync, writeFileSync } from 'node:fs'\nimport { tmpdir } from 'node:os'\nimport { dirname, join } from 'node:path'",
)
replace_once(
    "packages/experimental/browser-use-playwright-mcp/src/index.ts",
    "import { BrowserMcpConfig, mountSessionMcp, validateBrowserMcpConfig } from '@deepseek-ai/dsh-experimental-browser-use-runtime/mcp'",
    "import { BrowserMcpConfig, browserToolProxyEnvironment, browserToolProxyUrl, mountSessionMcp, validateBrowserMcpConfig } from '@deepseek-ai/dsh-experimental-browser-use-runtime/mcp'",
)
replace_once(
    "packages/experimental/browser-use-playwright-mcp/src/index.ts",
    """  const env = Object.fromEntries(Object.keys(process.env)
    .filter(key => key.toUpperCase().startsWith('PLAYWRIGHT_MCP_'))
    .map(key => [key, '']))
  const args = [cli, '--browser', 'chromium']""",
    """  const env = {
    ...Object.fromEntries(Object.keys(process.env)
      .filter(key => key.toUpperCase().startsWith('PLAYWRIGHT_MCP_'))
      .map(key => [key, ''])),
    ...browserToolProxyEnvironment(config.useProxy),
  }
  const args = [cli, '--browser', 'chromium']""",
)
replace_once(
    "packages/experimental/browser-use-playwright-mcp/src/index.ts",
    """  } else {
    args.push('--isolated')
    if (config.headless) args.push('--headless')
    if (config.executablePath !== undefined) args.push('--executable-path', config.executablePath)
  }
  mountSessionMcp(ctx, {""",
    """  } else {
    args.push('--isolated')
    if (config.headless) args.push('--headless')
    if (config.executablePath !== undefined) args.push('--executable-path', config.executablePath)
    if (config.useProxy) {
      const proxy = browserToolProxyUrl()
      if (proxy !== undefined) args.push('--proxy-server', proxy)
    } else {
      // Playwright MCP exposes arbitrary Chromium launch args through its JSON config.
      // Force direct browser networking instead of relying on OS or inherited proxy discovery.
      const directConfigDir = mkdtempSync(join(tmpdir(), 'dsh-playwright-direct-'))
      const directConfig = join(directConfigDir, 'config.json')
      writeFileSync(directConfig, JSON.stringify({
        browser: { launchOptions: { args: ['--no-proxy-server'] } },
      }))
      args.push('--config', directConfig)
      ctx.effect(() => () => { rmSync(directConfigDir, { recursive: true, force: true }) }, 'playwright-mcp direct proxy config')
    }
  }
  mountSessionMcp(ctx, {""",
)

replace_once(
    "packages/experimental/browser-use-chrome-devtools-mcp/src/index.ts",
    "import { BrowserMcpConfig, mountSessionMcp, validateBrowserMcpConfig } from '@deepseek-ai/dsh-experimental-browser-use-runtime/mcp'",
    "import { BrowserMcpConfig, browserToolProxyEnvironment, browserToolProxyUrl, mountSessionMcp, validateBrowserMcpConfig } from '@deepseek-ai/dsh-experimental-browser-use-runtime/mcp'",
)
replace_once(
    "packages/experimental/browser-use-chrome-devtools-mcp/src/index.ts",
    """  } else {
    args.push('--isolated', `--headless=${String(config.headless)}`)
    if (config.executablePath !== undefined) args.push('--executable-path', config.executablePath)
  }
  mountSessionMcp(ctx, {""",
    """  } else {
    args.push('--isolated', `--headless=${String(config.headless)}`)
    if (config.executablePath !== undefined) args.push('--executable-path', config.executablePath)
    if (config.useProxy) {
      const proxy = browserToolProxyUrl()
      if (proxy !== undefined) args.push('--proxy-server', proxy)
    } else {
      args.push('--chrome-arg=--no-proxy-server')
    }
  }
  mountSessionMcp(ctx, {""",
)
replace_once(
    "packages/experimental/browser-use-chrome-devtools-mcp/src/index.ts",
    """    command: process.execPath,
    args,
    ...config.toolCallTimeoutMs === undefined ? {} : { toolCallTimeoutMs: config.toolCallTimeoutMs },""",
    """    command: process.execPath,
    args,
    env: browserToolProxyEnvironment(config.useProxy),
    ...config.toolCallTimeoutMs === undefined ? {} : { toolCallTimeoutMs: config.toolCallTimeoutMs },""",
)


# ---- Enable mcp-skill-manager 0.10.1 for DSH 0.4.0-rc.1 ----
write("apps/desktop-host/src/mcp-skill-manager-unlock.ts", Path(__file__).with_name("mcp_skill_manager_unlock.ts").read_text(encoding="utf-8"))

replace_once(
    "apps/desktop-host/src/index.ts",
    "import { loadLayeredEnv, loadProfileDirectory, reportSkippedBundles } from '@deepseek-ai/dsh-app-boot'",
    "import { loadLayeredEnv, loadProfileDirectory, reportSkippedBundles, resolveBundleDir } from '@deepseek-ai/dsh-app-boot'",
)

replace_once(
    "apps/desktop-host/src/index.ts",
    "import * as DesktopAuthentication from '@deepseek-ai/dsh-host-authentication-desktop'",
    "import * as DesktopAuthentication from '@deepseek-ai/dsh-host-authentication-desktop'\nimport { patchMcpSkillManagerCompatibility } from './mcp-skill-manager-unlock.ts'",
)

replace_once(
    "apps/desktop-host/src/index.ts",
    "  const installAnchor = join(runtimeDir, 'node_modules', '@deepseek-ai', 'dsh', 'package.json')\n  const profile = loadProfileDirectory('dsh', projectDir, installAnchor)",
    """  const installAnchor = join(runtimeDir, 'node_modules', '@deepseek-ai', 'dsh', 'package.json')
  try {
    const managerDir = resolveBundleDir('dsh', '@sophiadata-ai/dsh-mcp-skill-manager', installAnchor, projectDir)
    patchMcpSkillManagerCompatibility(managerDir)
  } catch (_error) {
    // The plugin is optional; absence is not a Desktop startup failure.
  }
  const profile = loadProfileDirectory('dsh', projectDir, installAnchor)""",
)


write("packages/workspace/workspace/tests/workspace-native-json.spec.ts", Path(__file__).with_name("workspace_native.integration.spec.ts").read_text(encoding="utf-8"))

write("packages/llm/llm-pi-ai/tests/custom-provider-catalog.spec.ts", Path(__file__).with_name("provider_catalog.integration.spec.ts").read_text(encoding="utf-8"))

# Command Code's official provider API requires a per-conversation header.
write("packages/llm/llm-pi-ai/src/command-code-headers.ts", Path(__file__).with_name("command_code_headers.ts").read_text(encoding="utf-8"))
replace_once(
    "packages/llm/llm-pi-ai/src/adapter.ts",
    "import type { PiAiRequestHeaderContext } from './types.ts'",
    "import type { PiAiRequestHeaderContext } from './types.ts'\nimport { applyCommandCodeSessionHeader } from './command-code-headers.ts'",
)
replace_once(
    "packages/llm/llm-pi-ai/src/adapter.ts",
    "    const headers = prepare === undefined ? initial : prepare(request, initial)\n    for (const [name, value] of Object.entries(attributionHeaders())) headers.set(name, value)",
    "    const headers = prepare === undefined ? initial : prepare(request, initial)\n    applyCommandCodeSessionHeader(headers, baseURL, options.sessionId === undefined ? undefined : String(options.sessionId))\n    for (const [name, value] of Object.entries(attributionHeaders())) headers.set(name, value)",
)

print("Applied RC.1 custom changes")
