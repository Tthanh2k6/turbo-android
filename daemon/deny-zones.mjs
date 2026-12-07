export const HARD_DENY_PACKAGE_SUBSTRINGS = [
  'bank', 'vcb', 'vietcombank', 'techcombank', 'mbbank', 'bidv', 'vietinbank',
  'momo', 'zalopay', 'vnpay', 'shopeepay', 'paypal'
];

export function isHardDeniedPackage(pkg) {
  if (typeof pkg !== 'string' || !pkg) return null;
  const lower = pkg.toLowerCase();
  return HARD_DENY_PACKAGE_SUBSTRINGS.find((pattern) => lower.includes(pattern)) || null;
}

export function isDenyZonePackage(pkg) {
  const lower = String(pkg || '').toLowerCase();
  return Boolean(isHardDeniedPackage(lower) || lower === 'com.vnid' ||
    lower.includes('vneid') || lower === 'vn.gov.eid' ||
    lower === 'me.weishu.kernelsu' || lower === 'com.rifsxd.ksunext');
}

export function policyDenied(message) {
  const error = new Error(message);
  error.code = 'POLICY_DENY';
  return error;
}

export function assertOutsideDenyZone(pkg) {
  if (isDenyZonePackage(pkg)) {
    throw policyDenied(`Từ chối: ứng dụng ${pkg} đang ở vùng cấm (ngân hàng/ví điện tử, VNeID hoặc quản lý KernelSU). Vui lòng tự thao tác và chuyển sang ứng dụng khác.`);
  }
}

// Short names only count as a whole host label ("momo.vn", not "momondo.com").
const WHOLE_LABEL_PATTERNS = new Set(['vcb', 'momo', 'bidv']);

/** True for web addresses of banks, wallets and payment pages; unreadable URLs are not judged here. */
export function isDenyZoneUrl(url) {
  let host;
  try {
    host = new URL(String(url || '')).hostname.toLowerCase();
  } catch {
    return false;
  }
  if (!host) return false;
  const labels = host.split(/[.-]/);
  return [...HARD_DENY_PACKAGE_SUBSTRINGS, 'vneid'].some((pattern) =>
    WHOLE_LABEL_PATTERNS.has(pattern) ? labels.includes(pattern) : host.includes(pattern));
}
