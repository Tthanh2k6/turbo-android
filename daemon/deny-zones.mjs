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

// Bank, wallet and payment sites whose host has none of the words above. Matched as the
// registrable domain or a subdomain of it, so "acb.com.vn" does not catch "tacb.com.vn".
// Kept out of HARD_DENY_PACKAGE_SUBSTRINGS on purpose: that list is also substring-matched
// against shell commands, where words like "stripe" or "wise" would block normal work.
export const DENY_ZONE_DOMAINS = [
  // Vietnamese banks without "bank" in the domain
  'acb.com.vn', 'vib.com.vn', 'shb.com.vn', 'msb.com.vn', 'ocb.com.vn', 'scb.com.vn',
  'tpb.vn', 'timo.vn', 'cake.vn',
  // Vietnamese wallets, gateways and interbank
  'viettelmoney.vn', 'viettelpay.vn', 'vnptmoney.vn', 'vnptpay.vn', 'moca.vn', 'payoo.vn',
  'onepay.vn', 'napas.com.vn', 'vietqr.io', 'vietqr.net', 'nganluong.vn', 'baokim.vn',
  'alepay.vn', 'appotapay.com', '9pay.vn',
  // International payments and exchanges
  'stripe.com', 'wise.com', 'revolut.com', 'venmo.com', 'cash.app', 'payoneer.com',
  'skrill.com', 'pay.google.com', 'wallet.google.com', 'binance.com', 'coinbase.com'
];

/** True for web addresses of banks, wallets and payment pages; unreadable URLs are not judged here. */
export function isDenyZoneUrl(url) {
  let host;
  try {
    host = new URL(String(url || '')).hostname.toLowerCase().replace(/\.$/, '');
  } catch {
    return false;
  }
  if (!host) return false;
  if (DENY_ZONE_DOMAINS.some((domain) => host === domain || host.endsWith(`.${domain}`))) return true;
  const labels = host.split(/[.-]/);
  return [...HARD_DENY_PACKAGE_SUBSTRINGS, 'vneid'].some((pattern) =>
    WHOLE_LABEL_PATTERNS.has(pattern) ? labels.includes(pattern) : host.includes(pattern));
}

function isLocalIpv4(host) {
  const m = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(host);
  if (!m) return false;
  const [a, b] = [Number(m[1]), Number(m[2])];
  return a === 127 || a === 0 || (a === 169 && b === 254);
}

/**
 * True for loopback, unspecified and link-local addresses (127.0.0.0/8, 0.0.0.0/8, localhost,
 * ::1, ::, fe80::/10, 169.254.0.0/16 and their IPv4-mapped IPv6 forms). The WHATWG parser has
 * already normalised decimal/hex/octal IPv4 spellings such as http://2130706433/ to dotted form.
 * Unreadable URLs return false; callers validate the scheme separately.
 */
export function isLocalNetworkUrl(url) {
  let host;
  try {
    host = new URL(String(url || '')).hostname.toLowerCase().replace(/\.$/, '');
  } catch {
    return false;
  }
  if (!host) return false;
  if (host === 'localhost' || host.endsWith('.localhost')) return true;
  if (isLocalIpv4(host)) return true;
  if (!host.startsWith('[')) return false;
  const v6 = host.slice(1, -1);
  if (v6 === '::1' || v6 === '::') return true;
  if (/^fe[89ab][0-9a-f]:/.test(v6)) return true;
  const mapped = /^::ffff:([0-9a-f]{1,4}):([0-9a-f]{1,4})$/.exec(v6);
  if (mapped) {
    const hi = parseInt(mapped[1], 16), lo = parseInt(mapped[2], 16);
    return isLocalIpv4(`${hi >> 8}.${hi & 255}.${lo >> 8}.${lo & 255}`);
  }
  return false;
}
