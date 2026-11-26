// Canonical spelling shared by adapters, policy and the Android executor.
const ANDROID_TOOL_ALIASES = {
  uiTree: 'ui_tree',
  'ui-tree': 'ui_tree',
  typeText: 'type_text',
  'type-text': 'type_text',
  openApp: 'open_app',
  'open-app': 'open_app',
  openSettings: 'open_settings',
  'open-settings': 'open_settings',
  listApps: 'list_apps',
  'list-apps': 'list_apps',
  currentApp: 'current_app',
  'current-app': 'current_app',
  batchActions: 'batch_actions',
  'batch-actions': 'batch_actions',
  rootShell: 'root_shell',
  'root-shell': 'root_shell',
  settingsGet: 'settings_get',
  'settings-get': 'settings_get',
  settingsPut: 'settings_put',
  'settings-put': 'settings_put',
  appManage: 'app_manage',
  'app-manage': 'app_manage',
  rootFile: 'root_file',
  'root-file': 'root_file',
  systemDiagnostics: 'system_diagnostics',
  'system-diagnostics': 'system_diagnostics',
  powerSaver: 'power_saver',
  'power-saver': 'power_saver'
};

export function canonicalAndroidShortName(name) {
  const clean = String(name || '').trim();
  return ANDROID_TOOL_ALIASES[clean] || clean;
}

export function normalizeToolName(tool) {
  const raw = String(tool || '');
  const m = raw.match(/^(?:mcp__android__|mcp_android_|android[./])(.+)$/);
  if (m) {
    return `mcp__android__${canonicalAndroidShortName(m[1])}`;
  }
  return ANDROID_TOOL_ALIASES[raw] || raw;
}
