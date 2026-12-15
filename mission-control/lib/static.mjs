import path from 'node:path';

export function resolvePublicPath(publicDir, pathname) {
  const root = path.resolve(publicDir);
  let relative = pathname === '/' ? 'index.html' : String(pathname || '').replace(/^\/+/, '');
  try {
    relative = decodeURIComponent(relative);
  } catch {
    return null;
  }
  if (relative.includes('\0')) return null;
  const absolute = path.resolve(root, path.normalize(relative));
  if (absolute === root) return null;
  if (!absolute.startsWith(root + path.sep)) return null;
  return absolute;
}
