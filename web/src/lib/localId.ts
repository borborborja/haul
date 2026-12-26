// randomUUID is unavailable on LAN HTTP origins often used with a local
// Docker server. getRandomValues works there too. These are client record
// identities only, never invitation codes or authentication credentials.
export function localId(): string {
    if (typeof crypto.randomUUID === 'function') return crypto.randomUUID();
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    return Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('');
}
