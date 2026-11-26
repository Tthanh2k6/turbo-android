export const HARD_DENY_PACKAGE_SUBSTRINGS = [
  'bank', 'vcb', 'vietcombank', 'techcombank', 'mbbank', 'bidv', 'vietinbank',
  'momo', 'zalopay', 'vnpay', 'shopeepay', 'paypal'
];

export const PASSWORD_MANAGER_PACKAGE_SUBSTRINGS = [
  '1password', 'onepassword', 'bitwarden', 'keepass', 'keypass',
  'lastpass', 'dashlane', 'enpass', 'protonpass', 'nordpass',
  'keepersecurity', 'roboform', 'safeincloud'
];

export function resolveAndroidLang(explicitLang) {
  const raw = String(explicitLang ?? process.env.TURBO_ANDROID_LANG ?? 'en').trim().toLowerCase();
  return raw === 'vi' || raw.startsWith('vi-') || raw.startsWith('vi_') ? 'vi' : 'en';
}

export function isHardDeniedPackage(pkg) {
  if (typeof pkg !== 'string' || !pkg) return null;
  const lower = pkg.toLowerCase();
  return HARD_DENY_PACKAGE_SUBSTRINGS.find((pattern) => lower.includes(pattern)) || null;
}

export function isDenyZonePackage(pkg) {
  const lower = String(pkg || '').toLowerCase();
  if (!lower) return false;
  return Boolean(
    isHardDeniedPackage(lower) ||
    lower === 'com.vnid' ||
    lower.includes('vneid') ||
    lower === 'vn.gov.eid' ||
    lower === 'me.weishu.kernelsu' ||
    lower === 'com.rifsxd.ksunext' ||
    PASSWORD_MANAGER_PACKAGE_SUBSTRINGS.some((pattern) => lower.includes(pattern))
  );
}

export function policyDenied(message, extra = {}) {
  const error = new Error(message);
  error.code = 'POLICY_DENY';
  Object.assign(error, extra);
  return error;
}

export function assertOutsideDenyZone(pkg, lang) {
  if (isDenyZonePackage(pkg)) {
    const isVi = resolveAndroidLang(lang) === 'vi';
    const msg = isVi
      ? `Từ chối: ứng dụng ${pkg} đang ở vùng cấm (ngân hàng/ví điện tử, VNeID, quản lý mật khẩu hoặc KernelSU). Vui lòng tự thao tác và chuyển sang ứng dụng khác.`
      : `Denied: application ${pkg} is in a deny zone (banking/e-wallet, VNeID, password manager, or KernelSU; vùng cấm). Please handle it manually and switch to another app.`;
    throw policyDenied(msg, { denyZone: true, deniedPackage: pkg });
  }
}
