import { cdnUrl, mediaId, progressiveUrl, type StoryEntry, type StorySource } from "./shared.ts";
import { mp4Tracks } from "./manifest.ts";

/**
 * Passive registry for video metadata already loaded by the page. It observes
 * same-origin responses and existing JSON scripts. It makes no extra requests,
 * bounds each response to 3 MiB, and keeps at most 64 entries with HTTPS CDN URLs.
 */

const LIMIT_BYTES = 3 * 1024 * 1024;
const MAX_ENTRIES = 64;
const REGISTRY_KEY = "__instaRushStoryVideo";
const SHORTCODE = /^[A-Za-z0-9_-]{1,64}$/;
const REEL_PERMALINK = /^\/(?:[A-Za-z0-9_.]{1,30}\/)?reel\/([A-Za-z0-9_-]{1,64})\/?$/;

const entries = new Map<string, StoryEntry>();
const scriptsRead = new WeakSet<object>();

type JsonObject = Record<string, unknown>;

function asObject(value: unknown): JsonObject | null {
  return value !== null && typeof value === "object" && !Array.isArray(value)
    ? (value as JsonObject)
    : null;
}

function reelCode(item: JsonObject, previous: string | null | undefined): string | null | undefined {
  if (
    previous === null || item["media_type"] === 8 || item["media_type"] === "8" ||
    Array.isArray(item["carousel_media"]) || item["__typename"] === "GraphSidecar" ||
    item["edge_sidecar_to_children"] != null
  ) {
    return null;
  }
  const codes = [previous, item["code"], item["shortcode"]].filter(
    (value): value is string => typeof value === "string" && SHORTCODE.test(value),
  );
  return codes.every((code) => code === codes[0]) ? codes[0] : null;
}

function register(item: JsonObject): void {
  const id = mediaId(item["pk"]) ?? mediaId(item["id"]) ?? mediaId(item["media_id"]);
  const dashInfo = asObject(item["dash_info"]);
  const manifestRaw =
    item["video_dash_manifest"] ?? item["dash_manifest"] ?? dashInfo?.["video_dash_manifest"];
  if (
    !id ||
    !(Array.isArray(item["video_versions"]) || item["video_url"] || typeof manifestRaw === "string")
  ) {
    return;
  }

  const versions = (Array.isArray(item["video_versions"]) ? item["video_versions"] : [])
    .filter((v): v is JsonObject => asObject(v) !== null)
    .slice(0, 16)
    .sort((a, b) => (Number(b["width"]) || 0) - (Number(a["width"]) || 0));
  const progressive =
    versions.map((v) => progressiveUrl(v["url"])).find(Boolean) ??
    progressiveUrl(item["video_url"]) ??
    undefined;

  const imageVersions = asObject(item["image_versions2"]);
  const candidates = Array.isArray(imageVersions?.["candidates"])
    ? (imageVersions["candidates"] as unknown[])
    : [];
  const posters = candidates
    .slice(0, 16)
    .map((image) => {
      const obj = asObject(image);
      const poster = obj ? cdnUrl(obj["url"]) : null;
      return poster ? poster.pathname : null;
    })
    .filter((p): p is string => p !== null);

  const previous = entries.get(id);
  const entry: StoryEntry = {
    progressive: progressive ?? previous?.progressive,
    manifest:
      (typeof manifestRaw === "string" && manifestRaw.length < 262144 ? manifestRaw : undefined) ??
      previous?.manifest,
    posters: posters.length ? posters : (previous?.posters ?? []),
    shortcode: reelCode(item, previous?.shortcode),
  };
  if (!entry.progressive && !entry.manifest) return;
  entries.delete(id);
  entries.set(id, entry);
  if (entries.size > MAX_ENTRIES) {
    const oldest = entries.keys().next().value;
    if (oldest !== undefined) entries.delete(oldest);
  }
}

function scan(root: unknown): void {
  const pending: unknown[] = [root];
  let examined = 0;
  while (pending.length && examined++ < 30000) {
    const node = pending.pop();
    if (node === null || typeof node !== "object") continue;
    if (!Array.isArray(node)) {
      const obj = asObject(node);
      if (obj) register(obj);
    }
    for (const value of Object.values(node as JsonObject)) {
      if (value !== null && typeof value === "object" && pending.length < 30000) {
        pending.push(value);
      }
    }
  }
}

function scanText(text: string | null | undefined): void {
  if (!text || text.length > LIMIT_BYTES || !/(video_versions|video_url|dash_manifest)/.test(text)) return;
  const json = text.replace(/^\s*for\s*\(;;\);\s*/, "");
  try {
    scan(JSON.parse(json) as unknown);
  } catch {
    // Instagram puede entregar varios registros JSON separados por saltos de línea.
    for (const line of json.split("\n").slice(0, 100)) {
      if (!line.startsWith("{")) continue;
      try {
        scan(JSON.parse(line) as unknown);
      } catch {
        continue;
      }
    }
  }
}

function metadataResponse(value: string): boolean {
  try {
    const url = new URL(value);
    return (
      url.origin === location.origin &&
      /^\/(?:graphql\/query|api\/graphql|api\/v1\/feed\/reels_media)(?:\/|$)/.test(url.pathname)
    );
  } catch {
    return false;
  }
}

async function scanResponse(response: Response): Promise<void> {
  if (
    !response.ok ||
    !metadataResponse(response.url) ||
    !response.body ||
    Number(response.headers.get("content-length")) > LIMIT_BYTES
  ) {
    return;
  }
  const reader = response.clone().body?.getReader();
  if (!reader) return;
  const decoder = new TextDecoder();
  let length = 0;
  let text = "";
  try {
    for (;;) {
      const { value, done } = await reader.read();
      if (done) break;
      length += value.byteLength;
      if (length > LIMIT_BYTES) return;
      text += decoder.decode(value, { stream: true });
    }
    scanText(text + decoder.decode());
  } finally {
    // Cancelar solo el clon, nunca la respuesta que usa el reproductor.
    void reader.cancel().catch(() => undefined);
  }
}

function reelEntryByPermalink(poster: string | undefined): StoryEntry | null {
  const shortcode = location.pathname.match(REEL_PERMALINK)?.[1];
  if (!shortcode) return null;
  const matches = Array.from(entries.values()).filter((entry) => entry.shortcode === shortcode);
  const entry = matches[0];
  if (matches.length !== 1 || (poster && entry.posters.length && !entry.posters.includes(poster))) {
    return null;
  }
  return entry;
}

function activeEntry(
  video: HTMLVideoElement,
  onlyVisibleVideo: boolean,
  allowReelPermalink: boolean,
): StoryEntry | null {
  const route = location.pathname.match(/^\/stories\/(?!highlights\/)[\w.]+\/(\d+)\/?$/);
  const routeId = route?.[1];
  const inStory = location.pathname.startsWith("/stories/");
  const target = video.closest(inStory ? "[data-media-id], [data-story-id]" : "[data-media-id]");
  const playerId = target
    ? mediaId(target.getAttribute("data-media-id") ?? target.getAttribute("data-story-id"))
    : null;
  if (playerId) return entries.get(playerId) ?? null;

  const posterUrl = cdnUrl(video.poster);
  const poster = posterUrl?.pathname;
  if (poster) {
    const matches = Array.from(entries.entries()).filter(([, entry]) => entry.posters.includes(poster));
    // Una coincidencia de fotograma es más fuerte que la URL, que el visor puede no cambiar.
    if (matches.length === 1) return matches[0][1];
    const matchedRoute = matches.find(([id]) => id === routeId);
    if (matches.length) return matchedRoute?.[1] ?? null;
    const routeEntry = routeId ? entries.get(routeId) : undefined;
    if (routeEntry && routeEntry.posters.length) return null;
  }
  // El ID de highlights identifica la colección, no la story que suena ahora.
  if (routeId && onlyVisibleVideo) return entries.get(routeId) ?? null;
  return allowReelPermalink && !inStory ? reelEntryByPermalink(poster) : null;
}

function resolve(
  video: HTMLVideoElement,
  onlyVisibleVideo: boolean,
  allowReelPermalink = false,
): StorySource | null {
  for (const script of Array.from(document.querySelectorAll('script[type="application/json"]'))) {
    if (scriptsRead.has(script)) continue;
    scriptsRead.add(script);
    scanText(script.textContent);
  }
  const entry = activeEntry(video, onlyVisibleVideo, allowReelPermalink);
  if (!entry) return null;
  if (entry.progressive) return { url: entry.progressive };
  return entry.manifest ? (mp4Tracks(entry.manifest) ?? { unsupported: true }) : null;
}

declare global {
  interface Window {
    __instaRushStoryVideo?: (
      video: HTMLVideoElement,
      onlyVisibleVideo: boolean,
      allowReelPermalink?: boolean,
    ) => StorySource | null;
  }
}

/**
 * Instala los observadores una sola vez, solo en el marco principal y en
 * orígenes exactos de Instagram. Ligero a propósito: no recorre el DOM.
 */
export function installStoryRegistry(): void {
  if (window !== window.top || window[REGISTRY_KEY]) return;
  if (!/^https:\/\/(?:www\.)?instagram\.com$/.test(location.origin)) return;

  const originalFetch = window.fetch;
  if (typeof originalFetch === "function") {
    window.fetch = function (...args: Parameters<typeof fetch>) {
      const request = originalFetch.apply(this, args);
      void request.then((response) => scanResponse(response)).catch(() => undefined);
      return request;
    };
  }

  const originalSend = XMLHttpRequest.prototype.send;
  const observedRequests = new WeakSet<object>();
  XMLHttpRequest.prototype.send = function (...args: Parameters<XMLHttpRequest["send"]>) {
    if (!observedRequests.has(this)) {
      observedRequests.add(this);
      this.addEventListener("load", () => {
        if (this.status < 200 || this.status >= 300 || !metadataResponse(this.responseURL)) return;
        if (!this.responseType || this.responseType === "text") scanText(this.responseText);
        else if (this.responseType === "json") scan(this.response as unknown);
      });
    }
    return originalSend.apply(this, args);
  };

  Object.defineProperty(window, REGISTRY_KEY, { value: resolve });
}
