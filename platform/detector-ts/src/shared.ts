/**
 * Reglas compartidas Kotlin/JS (mismos casos de seguridad en ambos lados):
 * HTTPS estricto, sin credenciales ni puerto, hosts CDN exactos/subdominios,
 * y rechazo de manifiestos/segmentos aunque la extensión vaya codificada.
 * La matriz vive en domain/.../MediaDownloadPolicyTest.kt y aquí
 * (test/shared.test.ts) con los mismos vectores.
 */

export const MAX_MEDIA_URL_LENGTH = 8192;

const CDN_HOSTS = ["cdninstagram.com", "fbcdn.net"];

/** Extensión de manifiesto/segmento seguida de separador real o codificado. */
const NON_PROGRESSIVE_RAW = /\.(?:mpd|m3u8|m4s)(?:\/|$|[?#;\\]|%2f|%3f|%5c|%2e)/i;
const NON_PROGRESSIVE_DECODED = /\.(?:mpd|m3u8|m4s)(?:\/|$|[?#;\\])/i;

export function isCdnHost(hostname: string): boolean {
  const host = hostname.toLowerCase();
  return CDN_HOSTS.some((domain) => host === domain || host.endsWith(`.${domain}`));
}

/**
 * Valida y normaliza una URL de medio. Si se pasa [base], resuelve relativas
 * contra ella (atributos src de la página). Devuelve null si no es CDN HTTPS.
 */
export function cdnUrl(value: unknown, base?: string): URL | null {
  if (typeof value !== "string" || !value || value.length > MAX_MEDIA_URL_LENGTH) return null;
  try {
    const url = base ? new URL(value, base) : new URL(value);
    if (
      url.protocol === "https:" &&
      !url.port &&
      !url.username &&
      !url.password &&
      isCdnHost(url.hostname)
    ) {
      return url;
    }
  } catch {
    return null;
  }
  return null;
}

/** Ruta sin manifiestos/segmentos, también con extensión codificada (%2e…). */
export function isProgressivePath(pathname: string): boolean {
  const raw = pathname.toLowerCase();
  if (NON_PROGRESSIVE_RAW.test(raw)) return false;
  let decoded = raw;
  try {
    decoded = decodeURIComponent(raw);
  } catch {
    decoded = raw;
  }
  if (NON_PROGRESSIVE_DECODED.test(decoded)) return false;
  // Punto codificado: %2e -> . y re-comprobar (file%2empd%3Ftok=1).
  const normalized = raw.replaceAll("%2e", ".");
  if (NON_PROGRESSIVE_RAW.test(normalized)) return false;
  if (decoded.includes("%")) return false;
  return true;
}

/** URL de medio apta como archivo progresivo (no manifiesto ni segmento). */
export function progressiveUrl(value: unknown, base?: string): string | null {
  const url = cdnUrl(value, base);
  return url && isProgressivePath(url.pathname) ? url.href : null;
}

/** Normaliza un media id: entero seguro o cadena de dígitos con sufijo _digitos. */
export function mediaId(value: unknown): string | null {
  if (typeof value === "number" && Number.isSafeInteger(value)) value = String(value);
  const match = typeof value === "string" ? value.match(/^(\d{1,30})(?:_\d{1,30})?$/) : null;
  return match ? match[1] : null;
}

/** Video metadata captured from the page. A null shortcode rules out permalink matching. */
export interface StoryEntry {
  progressive?: string;
  progressiveDimensions?: MediaDimensions;
  manifest?: string;
  posters: string[];
  shortcode?: string | null;
}

export interface MediaDimensions {
  width: number;
  height: number;
}

export function mediaDimensions(rawWidth: unknown, rawHeight: unknown): MediaDimensions | undefined {
  const width = typeof rawWidth === "number" || typeof rawWidth === "string" ? Number(rawWidth) : 0;
  const height = typeof rawHeight === "number" || typeof rawHeight === "string" ? Number(rawHeight) : 0;
  if (Number.isSafeInteger(width) && width > 0 && Number.isSafeInteger(height) && height > 0) {
    return { width, height };
  }
}

/** Resultado de resolver la story visible. */
export interface StorySource extends Partial<MediaDimensions> {
  url?: string;
  audioUrl?: string;
  unsupported?: boolean;
}

export interface HighlightDiagnostics {
  lookup?: "id" | "poster" | "position" | "player-ambiguous" | "collection-missing" |
    "progress-missing" | "position-unclear" | "list-mismatch" | "video-metadata-missing" | "identity-conflict";
  segments?: number;
  index?: number;
}
