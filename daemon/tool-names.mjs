// Canonical spelling shared by adapters, policy and the Android executor.
export function normalizeToolName(tool) {
  return String(tool || '').replace(/^(?:mcp_android_|android[./])/, 'mcp__android__');
}
