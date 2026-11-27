#!/usr/bin/env node
import { execFile } from 'node:child_process';
import http from 'node:http';
import https from 'node:https';
import path from 'node:path';
import readline from 'node:readline';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';
import {
  ADB_TOOL_DEFINITIONS,
  ROOT_TOOL_NAMES,
  TOOL_DEFINITIONS,
  createAndroidTools,
  createDefaultRunner,
  getToolDefinitions,
  resolveAndroidLang,
  resolveImeConfig
} from '../daemon/android-tools.mjs';

const execFileAsync = promisify(execFile);

export { ADB_TOOL_DEFINITIONS, ROOT_TOOL_NAMES, TOOL_DEFINITIONS, getToolDefinitions };

export const SERVER_INFO = {
  name: 'android',
  version: '0.1.0'
};

export const DEFAULT_PROTOCOL_VERSION = '2024-11-05';

export function callDaemonInternalTool(
  name,
  args = {},
  {
    baseUrl = process.env.TURBO_ANDROID_URL || 'http://127.0.0.1:8765',
    token = process.env.TURBO_ANDROID_TOKEN || '',
    sessionId = process.env.TURBO_SESSION_ID || '',
    timeoutMs = 660000,
    lang = process.env.TURBO_ANDROID_LANG
  } = {}
) {
  const isVi = resolveAndroidLang(lang) === 'vi';
  return new Promise((resolve, reject) => {
    const url = new URL('/internal/tool', baseUrl);
    const body = Buffer.from(JSON.stringify({ name, args }), 'utf8');
    const lib = url.protocol === 'https:' ? https : http;

    const req = lib.request(
      url,
      {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json; charset=utf-8',
          'Content-Length': body.length,
          'X-Turbo-Session': sessionId,
          ...(token ? { Authorization: `Bearer ${token}` } : {})
        },
        timeout: timeoutMs
      },
      (res) => {
        const chunks = [];
        res.on('data', (chunk) => chunks.push(chunk));
        res.on('end', () => {
          const raw = Buffer.concat(chunks).toString('utf8');
          try {
            const parsed = JSON.parse(raw || '{}');
            if (res.statusCode && res.statusCode >= 400) {
              resolve({
                content: [
                  {
                    type: 'text',
                    text: isVi
                      ? `Lỗi daemon HTTP ${res.statusCode}: ${parsed.error || raw}`
                      : `Daemon HTTP error ${res.statusCode}: ${parsed.error || raw}`
                  }
                ],
                isError: true
              });
              return;
            }
            resolve({
              content: Array.isArray(parsed.content)
                ? parsed.content
                : [{ type: 'text', text: String(parsed.text ?? raw) }],
              isError: Boolean(parsed.isError)
            });
          } catch (err) {
            resolve({
              content: [
                {
                  type: 'text',
                  text: isVi
                    ? `Lỗi phản hồi không hợp lệ từ daemon: ${err.message}`
                    : `Invalid daemon response: ${err.message}`
                }
              ],
              isError: true
            });
          }
        });
      }
    );

    req.on('timeout', () => {
      req.destroy(
        new Error(
          isVi
            ? 'Quá thời gian chờ phản hồi từ daemon'
            : 'Timed out waiting for daemon response'
        )
      );
    });

    req.on('error', (err) => {
      reject(err);
    });

    req.write(body);
    req.end();
  });
}

let defaultDirectTools = null;

export function createDirectMcpToolCaller(options = {}) {
  const tools = options.androidTools || createAndroidTools(options.runner, options);
  return async (name, args = {}) => tools.executeTool(name, args);
}

function isDaemonMode(options = {}) {
  return Boolean(
    options.useDaemon ||
    options.callDaemonTool ||
    process.env.TURBO_ANDROID_URL ||
    process.env.TURBO_ANDROID_TOKEN ||
    process.env.TURBO_SESSION_ID
  );
}

function resolveDefaultToolCaller(options = {}) {
  if (options.callDaemonTool) return options.callDaemonTool;
  if (isDaemonMode(options)) return callDaemonInternalTool;
  if (options.androidTools || options.runner) {
    return createDirectMcpToolCaller(options);
  }
  if (!defaultDirectTools) {
    defaultDirectTools = createAndroidTools(undefined, options);
  }
  return async (name, args = {}) => defaultDirectTools.executeTool(name, args);
}

export function resolveMcpToolDefinitions(options = {}) {
  if (options.includeRootTools !== undefined) {
    return getToolDefinitions({ includeRoot: Boolean(options.includeRootTools) });
  }
  if (process.env.TURBO_ANDROID_INCLUDE_ROOT_TOOLS === '1') {
    return getToolDefinitions({ includeRoot: true });
  }
  if (isDaemonMode(options)) {
    return getToolDefinitions({ includeRoot: true });
  }
  const explicitKind =
    options.androidTools?.runner?.kind ||
    options.runner?.kind ||
    (options.transport ? String(options.transport).trim().toLowerCase() : '');
  if (explicitKind) {
    return getToolDefinitions({ includeRoot: explicitKind !== 'adb' });
  }
  const activeRunner = defaultDirectTools?.runner || createDefaultRunner(options);
  return getToolDefinitions({ includeRoot: activeRunner?.kind !== 'adb' });
}

/**
 * Pure JSON-RPC 2.0 handler for MCP messages.
 * Returns a JSON-RPC response object, or null for notifications.
 */
export async function handleMcpJsonRpc(msg, options = {}) {
  const callTool = resolveDefaultToolCaller(options);
  const isVi = resolveAndroidLang(options.lang) === 'vi';

  if (!msg || typeof msg !== 'object' || Array.isArray(msg)) {
    return {
      jsonrpc: '2.0',
      id: null,
      error: { code: -32600, message: 'Invalid Request' }
    };
  }

  const { id, method, params } = msg;
  const isNotification = id === undefined;

  if (typeof method !== 'string') {
    if (isNotification) return null;
    return {
      jsonrpc: '2.0',
      id: id ?? null,
      error: { code: -32600, message: 'Invalid Request: missing method' }
    };
  }

  // Notifications produce no response
  if (isNotification || method.startsWith('notifications/')) {
    return null;
  }

  switch (method) {
    case 'initialize': {
      const requestedVersion =
        typeof params?.protocolVersion === 'string' && params.protocolVersion
          ? params.protocolVersion
          : DEFAULT_PROTOCOL_VERSION;
      return {
        jsonrpc: '2.0',
        id,
        result: {
          protocolVersion: requestedVersion,
          capabilities: {
            tools: {}
          },
          serverInfo: { ...SERVER_INFO }
        }
      };
    }

    case 'ping': {
      return {
        jsonrpc: '2.0',
        id,
        result: {}
      };
    }

    case 'tools/list': {
      return {
        jsonrpc: '2.0',
        id,
        result: {
          tools: resolveMcpToolDefinitions(options)
        }
      };
    }

    case 'tools/call': {
      const toolName = params?.name;
      const toolArgs =
        params?.arguments && typeof params.arguments === 'object' ? params.arguments : {};

      if (typeof toolName !== 'string' || !toolName.trim()) {
        return {
          jsonrpc: '2.0',
          id,
          error: {
            code: -32602,
            message: 'Invalid params: tool name is required'
          }
        };
      }

      try {
        const res = await callTool(toolName, toolArgs);
        return {
          jsonrpc: '2.0',
          id,
          result: {
            content: Array.isArray(res?.content)
              ? res.content
              : [{ type: 'text', text: String(res ?? '') }],
            isError: Boolean(res?.isError)
          }
        };
      } catch (err) {
        return {
          jsonrpc: '2.0',
          id,
          result: {
            content: [
              {
                type: 'text',
                text: isVi
                  ? `Lỗi kết nối tới turbo-android-d: ${err?.message || String(err)}`
                  : `Error connecting to turbo-android-d: ${err?.message || String(err)}`
              }
            ],
            isError: true
          }
        };
      }
    }

    case 'resources/list': {
      return {
        jsonrpc: '2.0',
        id,
        result: { resources: [] }
      };
    }

    case 'prompts/list': {
      return {
        jsonrpc: '2.0',
        id,
        result: { prompts: [] }
      };
    }

    default: {
      return {
        jsonrpc: '2.0',
        id,
        error: {
          code: -32601,
          message: `Method not found: ${method}`
        }
      };
    }
  }
}

export async function handleMcpLine(line, options = {}) {
  const trimmed = String(line ?? '').trim();
  if (!trimmed) return null;

  let parsed;
  try {
    parsed = JSON.parse(trimmed);
  } catch {
    return {
      jsonrpc: '2.0',
      id: null,
      error: { code: -32700, message: 'Parse error' }
    };
  }

  if (Array.isArray(parsed)) {
    const responses = [];
    for (const item of parsed) {
      const r = await handleMcpJsonRpc(item, options);
      if (r !== null) responses.push(r);
    }
    return responses.length > 0 ? responses : null;
  }

  return handleMcpJsonRpc(parsed, options);
}

export function startMcpStdioServer(options = {}) {
  const input = options.input || process.stdin;
  const output = options.output || process.stdout;

  const rl = readline.createInterface({
    input,
    crlfDelay: Infinity
  });

  let queue = Promise.resolve();

  rl.on('line', (line) => {
    queue = queue
      .then(async () => {
        const response = await handleMcpLine(line, options);
        if (response !== null) {
          output.write(`${JSON.stringify(response)}\n`);
        }
      })
      .catch((err) => {
        process.stderr.write(`[android-mcp] Error processing line: ${err?.stack || err}\n`);
      });
  });

  rl.on('close', () => {
    if (!options.input) {
      process.exit(0);
    }
  });

  return rl;
}

export function parseCliArgs(argv = process.argv.slice(2)) {
  const args = Array.isArray(argv) ? argv.map((a) => String(a)) : [];
  const result = {
    help: false,
    version: false,
    doctor: false,
    adbPath: '',
    serial: ''
  };
  for (let i = 0; i < args.length; i++) {
    const arg = args[i];
    if (arg === '-h' || arg === '--help') {
      result.help = true;
    } else if (arg === '-v' || arg === '--version') {
      result.version = true;
    } else if (arg === '--doctor') {
      result.doctor = true;
    } else if (arg === '--adb' && i + 1 < args.length) {
      result.adbPath = args[++i];
    } else if (arg.startsWith('--adb=')) {
      result.adbPath = arg.slice('--adb='.length);
    } else if ((arg === '-s' || arg === '--serial') && i + 1 < args.length) {
      result.serial = args[++i];
    } else if (arg.startsWith('--serial=')) {
      result.serial = arg.slice('--serial='.length);
    }
  }
  return result;
}

export function formatCliHelp() {
  return [
    `turbo-android-mcp v${SERVER_INFO.version}`,
    '',
    'MCP server for Android UI automation over ADB or rooted chroot.',
    '',
    'Usage:',
    '  npx -y turbo-android-mcp [options]',
    '',
    'Options:',
    '  -h, --help              Show this help message and exit',
    '  -v, --version           Print package version and exit',
    '      --doctor            Check adb binary, connected Android devices, and TurboImeService',
    '      --adb <path>        Override adb binary path (default: TURBO_ANDROID_ADB or "adb")',
    '  -s, --serial <serial>   Target Android device serial (default: TURBO_ANDROID_SERIAL)',
    '',
    'Environment Variables:',
    '  TURBO_ANDROID_ADB           Path to adb executable (default: "adb")',
    '  TURBO_ANDROID_SERIAL        Device serial passed to adb -s <serial>',
    '  TURBO_ANDROID_LANG          Output language: "en" (default) or "vi"',
    '  TURBO_ANDROID_IME_PACKAGE   Companion IME package (default: "vn.trungthanh.turboandroid")',
    '  TURBO_ANDROID_TRANSPORT     Force "adb" or "chroot" transport',
    '',
    'Claude Code:',
    '  claude mcp add turbo-android -- npx -y turbo-android-mcp'
  ].join('\n');
}

export async function diagnoseAdbEnvironment(options = {}) {
  const adbPath =
    String(options.adbPath || process.env.TURBO_ANDROID_ADB || 'adb').trim() || 'adb';
  const requestedSerial =
    String(options.serial ?? process.env.TURBO_ANDROID_SERIAL ?? '').trim();
  const { imePackage, imeComponent } = resolveImeConfig(options.imePackage);
  const execImpl = options.execFile || execFileAsync;

  const report = {
    ok: false,
    name: 'turbo-android-mcp',
    version: SERVER_INFO.version,
    nodeVersion: options.nodeVersion || process.version,
    adbPath,
    adbAvailable: false,
    adbVersion: null,
    serial: requestedSerial || null,
    deviceConnected: false,
    devices: [],
    imePackage,
    imeComponent,
    imeAvailable: false,
    turboImeAvailable: false
  };

  try {
    const verRes = await execImpl(adbPath, ['version'], { timeout: 5000 });
    const verOut = Buffer.isBuffer(verRes?.stdout)
      ? verRes.stdout.toString('utf8')
      : String(verRes?.stdout ?? '');
    report.adbAvailable = true;
    report.adbVersion = verOut.split(/\r?\n/).map((l) => l.trim()).find(Boolean) || 'adb';
  } catch (err) {
    report.error = `adb binary check failed (${adbPath}): ${err?.message || String(err)}`;
    return report;
  }

  try {
    const devRes = await execImpl(adbPath, ['devices', '-l'], { timeout: 5000 });
    const devOut = Buffer.isBuffer(devRes?.stdout)
      ? devRes.stdout.toString('utf8')
      : String(devRes?.stdout ?? '');
    const lines = devOut.split(/\r?\n/).map((l) => l.trim());
    const devices = [];
    for (const line of lines) {
      if (!line || line.startsWith('List of devices') || line.startsWith('*')) continue;
      const parts = line.split(/\s+/);
      if (parts.length >= 2) {
        devices.push({
          serial: parts[0],
          state: parts[1],
          details: parts.slice(2).join(' ')
        });
      }
    }
    report.devices = devices;
    const readyDevices = devices.filter((d) => d.state === 'device');
    const targetDevice = requestedSerial
      ? readyDevices.find((d) => d.serial === requestedSerial)
      : readyDevices[0];

    if (targetDevice) {
      report.deviceConnected = true;
      report.serial = targetDevice.serial;
      const imeArgs = targetDevice.serial
        ? ['-s', targetDevice.serial, 'shell', 'ime list -a -s']
        : ['shell', 'ime list -a -s'];
      try {
        const imeRes = await execImpl(adbPath, imeArgs, { timeout: 5000 });
        const imeOut = Buffer.isBuffer(imeRes?.stdout)
          ? imeRes.stdout.toString('utf8')
          : String(imeRes?.stdout ?? '');
        const hasIme = imeOut
          .split(/\r?\n/)
          .some((line) => line.trim() === imeComponent);
        report.imeAvailable = hasIme;
        report.turboImeAvailable = hasIme;
      } catch (imeErr) {
        report.imeError = imeErr?.message || String(imeErr);
      }
    }
  } catch (err) {
    report.error = `adb devices check failed: ${err?.message || String(err)}`;
    return report;
  }

  report.ok = report.adbAvailable && report.deviceConnected;
  return report;
}

export async function runCli(argv = process.argv.slice(2), options = {}) {
  const parsed = parseCliArgs(argv);
  const output = options.output || process.stdout;

  if (parsed.version) {
    output.write(`${SERVER_INFO.version}\n`);
    return { handled: true, code: 0, mode: 'version' };
  }

  if (parsed.help) {
    output.write(`${formatCliHelp()}\n`);
    return { handled: true, code: 0, mode: 'help' };
  }

  if (parsed.doctor) {
    const report = await diagnoseAdbEnvironment({
      ...options,
      ...(parsed.adbPath ? { adbPath: parsed.adbPath } : {}),
      ...(parsed.serial ? { serial: parsed.serial } : {})
    });
    output.write(`${JSON.stringify(report, null, 2)}\n`);
    return { handled: true, code: 0, mode: 'doctor', report };
  }

  return { handled: false, code: 0, mode: 'stdio' };
}

const isMain =
  process.argv[1] &&
  path.resolve(fileURLToPath(import.meta.url)) === path.resolve(process.argv[1]);

if (isMain) {
  const cliArgs = parseCliArgs(process.argv.slice(2));
  if (cliArgs.version || cliArgs.help || cliArgs.doctor) {
    runCli(process.argv.slice(2)).then(
      ({ code }) => process.exit(code),
      (err) => {
        process.stderr.write(`[android-mcp] CLI error: ${err?.stack || err}\n`);
        process.exit(1);
      }
    );
  } else {
    startMcpStdioServer();
  }
}
