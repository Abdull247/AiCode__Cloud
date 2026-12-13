import crypto from 'node:crypto';

/**
 * Short-lived signed link for one file preview. The phone shows an image or a PDF
 * with a plain URL, and that request cannot send the Bearer header. The token carries
 * the file path and an expiry, signed with the server password.
 */
export function signPreview(secret, filePath, ttlMs = 10 * 60 * 1000) {
  const expires = Date.now() + ttlMs;
  return { expires, token: digest(secret, filePath, expires) };
}

export function checkPreview(secret, filePath, expires, token) {
  const exp = Number(expires);
  if (!Number.isFinite(exp) || exp < Date.now()) return false;
  const expected = digest(secret, String(filePath ?? ''), exp);
  const a = Buffer.from(String(token ?? ''));
  const b = Buffer.from(expected);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

function digest(secret, filePath, expires) {
  return crypto
    .createHmac('sha256', secret)
    .update(`${filePath}:${expires}`)
    .digest('hex');
}
