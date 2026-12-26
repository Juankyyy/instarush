import { cdnUrl, mediaDimensions, mediaId, progressiveUrl, type HighlightDiagnostics, type StoryEntry, type StorySource } from "./shared.ts";
import { mp4Tracks } from "./manifest.ts";
import { ShareMetadata } from "./share-metadata.ts";
import { highlightIdFromPath } from "./story-route.ts";

/**
 * Passive registry for video metadata already loaded by the page. It observes
 * same-origin responses and existing JSON scripts. It makes no extra requests,
 * bounds each response to 3 MiB, and keeps at most 64 video entries and 64 carousel lists.
 */

const LIMIT_BYTES = 3 * 1024 * 1024;
const MAX_ENTRIES = 64;
const REGISTRY_KEY = "__instaRushStoryVideo";
const SHORTCODE = /^[A-Za-z0-9_-]{1,64}$/;
const POST_PERMALINK = /^\/(?!stories\/)(?:[A-Za-z0-9_.]{1,30}\/)?(p|reel)\/([A-Za-z0-9_-]{1,64})\/?$/;
const FEED_ARTICLE = "article, [role=article]";
const STORY_ROUTE = /^\/stories\/(?!highlights(?:\/|$))([\w.]{1,30})(?:\/(\d+))?\/?$/;
const MAX_CAROUSEL_ITEMS = 20;
const MAX_STORY_ITEMS = 64;

const entries = new Map<string, StoryEntry>();
const carousels = new Map<string, { id: string; items: string[] } | null>();
const storyLists = new Map<string, string[][] | null>();
// Candidate item orders per highlight collection: anchored to the collection
// object (id match) or, only from observed network responses, any media list.
const highlightLists = new Map<string, string[][] | null>();
const highlightGeneric = new Map<string, string[][]>();
const MAX_COLLECTION_LISTS = 4;
const scriptsRead = new WeakSet<object>();
let shareMetadata: ShareMetadata | undefined;

type JsonObject = Record<string, unknown>;

function asObject(value: unknown): JsonObject | null {
  return value !== null && typeof value === "object" && !Array.isArray(value)
    ? (value as JsonObject)
    : null;
}

function matchingShortcode(item: JsonObject, previous?: string): string | null | undefined {
  const codes = [previous, item["code"], item["shortcode"]].filter(
    (value): value is string => typeof value === "string" && SHORTCODE.test(value),
  );
  return codes.every((code) => code === codes[0]) ? codes[0] : null;
}

function metadataShortcode(item: JsonObject, previous: string | null | undefined): string | null | undefined {
  if (
    previous === null || item["media_type"] === 8 || item["media_type"] === "8" ||
    Array.isArray(item["carousel_media"]) || item["__typename"] === "GraphSidecar" ||
    item["edge_sidecar_to_children"] != null
  ) {
    return null;
  }
  return matchingShortcode(item, previous);
}

function itemId(item: JsonObject): string | null {
  return mediaId(item["pk"]) ?? mediaId(item["id"]) ?? mediaId(item["media_id"]);
}

function rememberCarousel(item: JsonObject, id: string): void {
  const slides = item["carousel_media"];
  if (!Array.isArray(slides) || slides.length < 2 || slides.length > MAX_CAROUSEL_ITEMS) return;
  const shortcode = matchingShortcode(item);
  if (!shortcode) return;
  const items: string[] = [];
  for (const slide of slides) {
    const child = asObject(slide);
    const childId = child && itemId(child);
    if (!childId || childId === id || items.includes(childId)) return;
    items.push(childId);
  }
  const previous = carousels.get(shortcode);
  const inconsistent = previous === null || (previous !== undefined &&
    (previous.id !== id || previous.items.length !== items.length ||
      previous.items.some((childId, index) => childId !== items[index])));
  carousels.delete(shortcode);
  carousels.set(shortcode, inconsistent ? null : { id, items });
  if (carousels.size > MAX_ENTRIES) {
    const oldest = carousels.keys().next().value;
    if (oldest !== undefined) carousels.delete(oldest);
  }
}

function currentHighlightId(): string | undefined {
  return highlightIdFromPath(location.pathname);
}

function videoManifest(item: JsonObject): unknown {
  const dashInfo = asObject(item["dash_info"]);
  return item["video_dash_manifest"] ?? item["dash_manifest"] ?? dashInfo?.["video_dash_manifest"];
}

function hasVideoMetadata(item: JsonObject, manifest = videoManifest(item)): boolean {
  return Array.isArray(item["video_versions"]) || typeof item["video_url"] === "string" ||
    typeof manifest === "string";
}

function register(item: JsonObject): void {
  const id = itemId(item);
  if (!id) return;
  if (Array.isArray(item["carousel_media"])) rememberCarousel(item, id);
  const manifestRaw = videoManifest(item);
  if (!hasVideoMetadata(item, manifestRaw)) return;

  const versions = (Array.isArray(item["video_versions"]) ? item["video_versions"] : [])
    .filter((v): v is JsonObject => asObject(v) !== null)
    .slice(0, 16)
    .sort((a, b) => (Number(b["width"]) || 0) - (Number(a["width"]) || 0));
  const variant = versions.find((v) => progressiveUrl(v["url"]));
  const progressive = progressiveUrl(variant?.["url"]) ??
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
    progressiveDimensions: mediaDimensions(variant?.["width"], variant?.["height"]) ??
      ((!progressive || progressive === previous?.progressive) ? previous?.progressiveDimensions : undefined),
    manifest:
      (typeof manifestRaw === "string" && manifestRaw.length < 262144 ? manifestRaw : undefined) ??
      previous?.manifest,
    posters: posters.length ? posters : (previous?.posters ?? []),
    shortcode: metadataShortcode(item, previous?.shortcode),
  };
  if (!entry.progressive && !entry.manifest) return;
  entries.delete(id);
  entries.set(id, entry);
  if (entries.size > MAX_ENTRIES) {
    const oldest = entries.keys().next().value;
    if (oldest !== undefined) entries.delete(oldest);
  }
}

function explicitHighlightId(value: unknown): string | undefined {
  return typeof value === "string" ? /^highlight:(\d{1,30})$/.exec(value)?.[1] : undefined;
}

function storyItemIds(value: unknown, minimum: number, requireVideo: boolean): string[] | null {
  if (!Array.isArray(value) || value.length < minimum || value.length > MAX_STORY_ITEMS) return null;
  const ids = new Set<string>();
  let hasVideo = false;
  for (const raw of value) {
    const item = asObject(raw);
    if (!item) return null;
    const id = itemId(item);
    if (!id || ids.has(id)) return null;
    ids.add(id);
    hasVideo ||= hasVideoMetadata(item);
  }
  return hasVideo || !requireVideo ? [...ids] : null;
}

function rememberStoryList(reel: JsonObject): void {
  const username = asObject(reel["user"])?.["username"];
  if (typeof username !== "string" || !/^[\w.]{1,30}$/.test(username)) return;
  const ids = storyItemIds(reel["items"], 1, false);
  if (ids) addCollectionCandidates(storyLists, username.toLowerCase(), [ids]);
}

function rememberHighlightList(collection: JsonObject, collectionId: string): void {
  const qualified: string[][] = [];
  for (const [key, value] of Object.entries(collection)) {
    const ids = storyItemIds(value, key === "items" ? 1 : 2, key !== "items");
    if (ids && !ids.includes(collectionId)) qualified.push(ids);
  }
  if (qualified.length > 0) addCollectionCandidates(highlightLists, collectionId, qualified);
}

function addCollectionCandidates(
  storeMap: Map<string, string[][] | null>,
  collectionId: string,
  lists: string[][],
): void {
  const existing = storeMap.get(collectionId);
  if (existing === null) return;
  const merged = [...(existing ?? [])];
  for (const list of lists) {
    if (!merged.some((candidate) => JSON.stringify(candidate) === JSON.stringify(list))) {
      merged.push(list);
    }
  }
  storeMap.delete(collectionId);
  if (merged.length > MAX_COLLECTION_LISTS) {
    // Overflow permanently blocks this collection: a fresh pool could
    // silently promote an unrelated list of the same length.
    storeMap.set(collectionId, null);
    return;
  }
  storeMap.set(collectionId, merged);
  if (storeMap.size > MAX_ENTRIES) {
    // Tombstones are exempt: evicting one would resurrect its pool.
    let victim: string | undefined;
    let oldest: string | undefined;
    for (const key of storeMap.keys()) {
      oldest ??= key;
      if (storeMap.get(key) !== null) { victim = key; break; }
    }
    const evict = victim ?? oldest;
    if (evict !== undefined) storeMap.delete(evict);
  }
}

function scan(root: unknown, fromNetwork = false, collectionId?: string | null): void {
  // Network requests started outside a highlight cannot contribute a generic
  // list to the route that happens to be open when the response arrives.
  const effectiveId = collectionId === undefined ? currentHighlightId() : collectionId;
  const pending: { node: unknown; generic: boolean }[] = [{ node: root, generic: fromNetwork }];
  let examined = 0;
  while (pending.length && examined++ < 30000) {
    const { node, generic } = pending.pop()!;
    if (node === null || typeof node !== "object") continue;
    let genericChildren = generic;
    if (Array.isArray(node)) {
      if (generic && effectiveId) {
        const ids = storyItemIds(node, 2, true);
        if (ids && !ids.includes(effectiveId)) addCollectionCandidates(highlightGeneric, effectiveId, [ids]);
      }
    } else {
      const item = node as JsonObject;
      const namedId = explicitHighlightId(item["id"]) ?? explicitHighlightId(item["pk"]);
      if (namedId) {
        rememberHighlightList(item, namedId);
        genericChildren = false;
      } else if (effectiveId && itemId(item) === effectiveId) {
        rememberHighlightList(item, effectiveId);
      }
      register(item);
      shareMetadata?.observe(item);
      if (item["reel_type"] === "user_reel") rememberStoryList(item);
      // A response can identify the highlight by its reel key even when it
      // was prefetched before Instagram updated the current route.
      for (const [key, value] of Object.entries(asObject(item["reels"]) ?? {})) {
        const reelId = explicitHighlightId(key);
        const reel = asObject(value);
        if (reelId && reel && (itemId(reel) ?? reelId) === reelId &&
          (explicitHighlightId(reel["id"]) ?? reelId) === reelId) {
          rememberHighlightList(reel, reelId);
        }
      }
    }
    for (const [key, value] of Object.entries(node)) {
      if (value !== null && typeof value === "object" && pending.length < 30000) {
        pending.push({ node: value, generic: genericChildren && !explicitHighlightId(key) });
      }
    }
  }
}

function scanText(text: string | null | undefined, fromNetwork = false, collectionId?: string | null): void {
  if (!text || text.length > LIMIT_BYTES) return;
  if (!/(video_versions|video_url|dash_manifest)/.test(text) &&
    !(shareMetadata && /(image_versions2|display_url|display_src|carousel_media|sidecar|profile_pic|user_reel|highlight|GraphHighlightReel)/.test(text))) {
    return;
  }
  const json = text.replace(/^\s*for\s*\(;;\);\s*/, "");
  try {
    scan(JSON.parse(json) as unknown, fromNetwork, collectionId);
  } catch {
    // Instagram puede entregar varios registros JSON separados por saltos de línea.
    for (const line of json.split("\n").slice(0, 100)) {
      if (!line.startsWith("{")) continue;
      try {
        scan(JSON.parse(line) as unknown, fromNetwork, collectionId);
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
      (/^\/(?:graphql\/query|api\/graphql|api\/v1\/feed\/reels_media)(?:\/|$)/.test(url.pathname) ||
        (!!shareMetadata && (
          /^\/api\/v1\/(?:users\/web_profile_info|feed\/user)(?:\/|$)/.test(url.pathname) ||
          /^\/api\/v1\/highlights\/\d{1,30}\/highlights_tray\/?$/.test(url.pathname)
        )))
    );
  } catch {
    return false;
  }
}

async function scanResponse(response: Response, capturedId?: string | null): Promise<void> {
  // Capture the collection before reading the body: an SPA navigation
  // during the read must not reattribute this response to another highlight.
  const collectionId = capturedId === undefined ? (currentHighlightId() ?? null) : capturedId;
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
    scanText(text + decoder.decode(), true, collectionId);
  } finally {
    // Cancelar solo el clon, nunca la respuesta que usa el reproductor.
    void reader.cancel().catch(() => undefined);
  }
}

function entryByShortcode(shortcode: string, poster: string | undefined): StoryEntry | null {
  const matches = Array.from(entries.values()).filter((entry) => entry.shortcode === shortcode);
  const entry = matches[0];
  if (matches.length !== 1 || (poster && entry.posters.length && !entry.posters.includes(poster))) {
    return null;
  }
  return entry;
}

export function timestampShortcode(post: Element): string | undefined {
  // The timestamp belongs to this publication, unlike links in its caption.
  let shortcode: string | undefined;
  for (const timestamp of post.querySelectorAll("a[href] time")) {
    const anchor = timestamp.closest<HTMLAnchorElement>("a[href]");
    if (!anchor || timestamp.closest(FEED_ARTICLE) !== post || anchor.closest(FEED_ARTICLE) !== post) continue;
    let url: URL;
    try {
      url = new URL(anchor.href, location.href);
    } catch {
      continue;
    }
    if (url.origin !== location.origin || url.username || url.password) continue;
    const code = url.pathname.match(POST_PERMALINK)?.[2];
    if (!code) continue;
    if (shortcode && shortcode !== code) return undefined;
    shortcode = code;
  }
  return shortcode;
}

function feedSlideIndex(post: Element, video: HTMLVideoElement, count: number): number {
  const slide = video.closest("li");
  const list = slide?.parentElement;
  if (!slide || !list || list.tagName !== "UL" || list.closest(FEED_ARTICLE) !== post) return -1;
  const slides = Array.from(list.children);
  if (slides.length !== count || !slides.every((item) => item.tagName === "LI")) return -1;

  const markers = Array.from(post.querySelectorAll('button[aria-current="step"]')).filter(
    (marker) => marker.closest(FEED_ARTICLE) === post,
  );
  if (markers.length !== 1) return -1;
  const buttons = Array.from(markers[0].parentElement?.children ?? []);
  if (buttons.length !== count || !buttons.every((button) => button.matches("button[aria-label]"))) return -1;

  // Do not trust either source by itself while Instagram is switching slides.
  const index = slides.indexOf(slide);
  return index === buttons.indexOf(markers[0]) ? index : -1;
}

export function permalinkSlideIndex(post: Element, element: Element, count: number): number {
  const indices = new URLSearchParams(location.search).getAll("img_index");
  const position = indices[0] ?? "1";
  if (indices.length > 1 || !/^[1-9]\d?$/.test(position)) return -1;
  const index = Number(position) - 1;
  if (index >= count) return -1;

  // The mobile post viewer renders only nearby slides plus a spacer. Check
  // the slide's absolute offset and its alignment instead of its DOM order.
  const slide = element.closest<HTMLElement>("li");
  const list = slide?.parentElement;
  const viewer = list?.closest('[role="presentation"]');
  if (!slide || list?.tagName !== "UL" || !viewer || viewer.closest(FEED_ARTICLE) !== post ||
    getComputedStyle(viewer).overflowX === "visible" ||
    slide.hasAttribute("inert") ||
    (element.tagName === "VIDEO" && slide.querySelectorAll("video").length !== 1)) return -1;
  const translation = /^translateX\((\d+(?:\.\d+)?)px\)$/.exec(slide.style.transform);
  if (!translation) return -1;
  const frame = viewer.getBoundingClientRect();
  const bounds = slide.getBoundingClientRect();
  const tolerance = 2; // CSS-pixel rounding in subpixel slide widths and offsets.
  if (frame.width <= 0 || Math.abs(bounds.left - frame.left) > tolerance ||
    Math.abs(bounds.right - frame.right) > tolerance ||
    Math.abs(Number(translation[1]) - index * frame.width) > tolerance) return -1;
  return index;
}

function postEntry(video: HTMLVideoElement, poster: string | undefined, permalinkCode?: string): StoryEntry | null {
  if (video.closest('[role="dialog"], dialog[open]')) return null;
  const post = video.closest(FEED_ARTICLE);
  const shortcode = post && timestampShortcode(post);
  if (!post || !shortcode || (permalinkCode && permalinkCode !== shortcode)) return null;

  const carousel = carousels.get(shortcode);
  if (carousel === undefined) {
    return !permalinkCode && post.querySelectorAll("video").length === 1 ? entryByShortcode(shortcode, poster) : null;
  }
  if (!carousel || Array.from(entries.values()).some((entry) => entry.shortcode === shortcode)) return null;
  const index = permalinkCode
    ? permalinkSlideIndex(post, video, carousel.items.length)
    : feedSlideIndex(post, video, carousel.items.length);
  const entry = index < 0 ? undefined : entries.get(carousel.items[index]);
  if (!entry || (poster && entry.posters.length && !entry.posters.includes(poster))) return null;
  return entry;
}

function segmentRowsIn(root: Element, media: DOMRect, examined: Set<Element>, allowSingle: boolean): Element[][] {
  const rows: Element[][] = [];
  const all = root.querySelectorAll("*");
  const limit = Math.min(all.length, 6000);
  for (let i = 0; i < limit; i++) {
    const parent = all[i];
    if (examined.has(parent)) continue;
    examined.add(parent);
    const kids = Array.from(parent.children);
    if (kids.length < (allowSingle ? 1 : 2) || kids.length > MAX_STORY_ITEMS) continue;
    const rects = kids.map((kid) => kid.getBoundingClientRect());
    const first = rects[0];
    const isSegmentRow = rects.every((r) =>
      r.height >= 1 && r.height <= 6 && r.width >= 8 &&
      Math.abs(r.top - first.top) <= 2 && Math.abs(r.width - first.width) <= 2);
    if (!isSegmentRow) continue;
    if (first.top < media.top - 2 || first.top > media.top + 90) continue;
    if (kids.length === 1 && (!kids[0].firstElementChild || first.width < media.width * 0.75 ||
      first.left < media.left - 2 || first.right > media.right + 2)) continue;
    rows.push(kids);
  }
  return rows;
}

function hasSlidingFill(segment: Element): boolean {
  const fill = segment.firstElementChild as HTMLElement | null;
  if (!fill || segment.childElementCount !== 1) return false;
  const translation = fill.style?.transform.match(/^translateX\((-?\d+(?:\.\d+)?)%\)$/);
  if (!translation) return false;
  const fraction = Number(translation[1]) / 100;
  if (fraction < -1 || fraction > 0) return false;
  const overflow = getComputedStyle(segment).overflowX;
  if (overflow !== "hidden" && overflow !== "clip") return false;

  // Instagram slides a full-width fill inside the active track. Its measured
  // width stays constant even when it is partly or entirely clipped.
  const track = segment.getBoundingClientRect();
  const bar = fill.getBoundingClientRect();
  return Math.abs(bar.width - track.width) <= 2 &&
    Math.abs(bar.top - track.top) <= 2 && Math.abs(bar.bottom - track.bottom) <= 2 &&
    Math.abs(bar.left - track.left - fraction * track.width) <= 2;
}

export function activeSegmentInfo(
  element: Element,
  allowSingle: boolean,
): { count: number; index: number; marked: boolean } | null {
  const media = element.getBoundingClientRect();

  // Search from the selected video upwards: the progress row belongs to
  // this viewer, and nearby ancestors keep the scan small.
  let matchingGroup: Element[] | null = null;
  const examined = new Set<Element>();
  for (let ancestor: Element | null = element.parentElement, depth = 0;
    ancestor && depth++ < 30 && !matchingGroup;
    ancestor = ancestor.parentElement) {
    const rows = segmentRowsIn(ancestor, media, examined, allowSingle);
    if (rows.length > 1) return null; // Ambiguous rows: never guess the position.
    if (rows.length === 1) matchingGroup = rows[0];
  }
  if (!matchingGroup) return null;
  const count = matchingGroup.length;
  if (count === 1) return { count, index: 0, marked: false };

  const current = '[aria-current="step"], [aria-current="true"]';
  const markers = matchingGroup
    .map((segment, index) => segment.matches(current) || segment.querySelector(current) ? index : -1)
    .filter((index) => index >= 0);
  if (markers.length > 1) return { count, index: -1, marked: false };
  const marker = markers[0];

  const sliding = matchingGroup.map((segment, index) => hasSlidingFill(segment) ? index : -1)
    .filter((index) => index >= 0);
  if (sliding.length > 0) {
    const index = sliding[0];
    return { count, index: sliding.length === 1 && (marker === undefined || marker === index) ? index : -1, marked: false };
  }

  const fills = matchingGroup.map((segment) => {
    let fill = 0;
    for (const descendant of Array.from(segment.querySelectorAll("*"))) {
      fill = Math.max(fill, descendant.getBoundingClientRect().width);
    }
    return fill;
  });
  const segmentWidth = matchingGroup[0].getBoundingClientRect().width;
  // Completed segments define the full track width (which may be inset
  // from the segment box); the playing one is the only partial fill.
  const fullRef = Math.max(...fills, 0);
  const partials = fills
    .map((fill, i) => (fill > 1 && fill < fullRef - 1.5 ? i : -1))
    .filter((i) => i >= 0);
  if (partials.length > 1) return { count, index: -1, marked: false };
  // No completed segment yet (first item playing): the only non-empty
  // segment is partial by the segment box itself.
  const nonEmpty = fills.map((fill, i) => (fill > 1 ? i : -1)).filter((i) => i >= 0);
  const partial = partials[0] ??
    (nonEmpty.length === 1 && fills[nonEmpty[0]] < segmentWidth - 1.5 ? nonEmpty[0] : -1);
  if (marker === undefined) return { count, index: partial, marked: false };
  // An explicit marker can resolve an empty track, but two disagreeing
  // signals can indicate that the viewer is in the middle of changing items.
  return { count, index: partial < 0 || partial === marker ? marker : -1, marked: partial < 0 };
}

function highlightEntry(
  video: HTMLVideoElement,
  collectionId: string,
  playerId: string | null,
  poster: string | undefined,
  onlyVisibleVideo: boolean,
  diagnostics?: HighlightDiagnostics,
): StoryEntry | null {
  const reject = (reason: HighlightDiagnostics["lookup"]): null => {
    if (diagnostics) diagnostics.lookup = reason;
    return null;
  };
  if (!onlyVisibleVideo || video.ended) return reject("player-ambiguous");
  const anchored = highlightLists.get(collectionId);
  const pool = anchored !== undefined ? anchored : highlightGeneric.get(collectionId);
  if (pool === undefined) return reject("collection-missing");
  if (pool === null) return reject("list-mismatch");
  const allowSingle = Boolean(anchored?.length === 1 && anchored[0].length === 1);
  const segment = activeSegmentInfo(video, allowSingle);
  if (!segment) return reject("progress-missing");
  if (diagnostics) {
    diagnostics.segments = segment.count;
    diagnostics.index = segment.index;
  }
  if (segment.index < 0) return reject("position-unclear");
  const exact = pool.filter((list) => list.length === segment.count);
  // A zero-width track with an explicit marker needs an exact association
  // with this collection; a coincidentally same-sized response is not enough.
  if (segment.marked && !anchored) return reject("list-mismatch");
  const prefix = anchored && !segment.marked && anchored.length === 1 && anchored[0].length >= 2 &&
    anchored[0].length < segment.count && segment.index < anchored[0].length ? anchored[0] : undefined;
  const chosen = exact.length === 1 ? exact[0] : exact.length === 0 ? prefix : undefined;
  if (!chosen) return reject("list-mismatch");
  const id = chosen[segment.index];
  const entry = entries.get(id);
  if (!entry) return reject("video-metadata-missing");
  if ((playerId && playerId !== id) || (poster && entry.posters.length && !entry.posters.includes(poster))) {
    return reject("identity-conflict");
  }
  if (diagnostics) diagnostics.lookup = "position";
  return entry;
}

function ownerStoryEntry(video: HTMLVideoElement, owner: string, poster: string | undefined): StoryEntry | null {
  const pool = storyLists.get(owner.toLowerCase());
  if (!pool || video.ended) return null;
  const segment = activeSegmentInfo(video, pool.some((list) => list.length === 1));
  if (!segment || segment.index < 0) return null;
  const choices = pool.filter((list) => list.length === segment.count);
  if (choices.length !== 1) return null;
  const entry = entries.get(choices[0][segment.index]);
  if (!entry || (poster && entry.posters.length && !entry.posters.includes(poster))) return null;
  return entry;
}

function activeEntry(
  video: HTMLVideoElement,
  onlyVisibleVideo: boolean,
  allowReelPermalink: boolean,
  diagnostics?: HighlightDiagnostics,
): StoryEntry | null {
  const route = location.pathname.match(STORY_ROUTE);
  const routeId = route?.[2];
  const collectionId = currentHighlightId();
  const inStory = !!collectionId || location.pathname.startsWith("/stories/");
  const target = video.closest(inStory ? "[data-media-id], [data-story-id]" : "[data-media-id]");
  const elementId = target
    ? mediaId(target.getAttribute("data-media-id") ?? target.getAttribute("data-story-id"))
    : null;
  // The closest ancestor can identify the collection instead of the item.
  const playerId = elementId === collectionId ? null : elementId;
  if (playerId) {
    const byId = entries.get(playerId);
    if (byId) {
      if (diagnostics && collectionId) diagnostics.lookup = "id";
      return byId;
    }
    if (!collectionId) return null;
  }

  const posterUrl = cdnUrl(video.poster);
  const poster = posterUrl?.pathname;
  if (poster) {
    const matches = Array.from(entries.entries()).filter(([, entry]) => entry.posters.includes(poster));
    // Una coincidencia de fotograma es más fuerte que la URL, que el visor puede no cambiar.
    if (matches.length === 1 && (!playerId || playerId === matches[0][0])) {
      if (diagnostics && collectionId) diagnostics.lookup = "poster";
      return matches[0][1];
    }
    const matchedRoute = matches.find(([id]) => id === routeId);
    if (matches.length && !collectionId) return matchedRoute?.[1] ?? null;
    const routeEntry = routeId ? entries.get(routeId) : undefined;
    if (routeEntry && routeEntry.posters.length) return null;
  }
  if (collectionId) return highlightEntry(video, collectionId, playerId, poster, onlyVisibleVideo, diagnostics);
  if (route && onlyVisibleVideo) {
    return routeId ? entries.get(routeId) ?? null : ownerStoryEntry(video, route[1], poster);
  }
  if (location.pathname === "/") return postEntry(video, poster);
  if (inStory) return null;
  const permalink = location.pathname.match(POST_PERMALINK);
  if (permalink?.[1] === "p") return postEntry(video, poster, permalink[2]);
  return allowReelPermalink && permalink?.[1] === "reel" ? entryByShortcode(permalink[2], poster) : null;
}

function scanScripts(): void {
  for (const script of Array.from(document.querySelectorAll('script[type="application/json"]'))) {
    if (scriptsRead.has(script)) continue;
    scriptsRead.add(script);
    scanText(script.textContent);
  }
}

function videoSource(entry: StoryEntry | null | undefined): StorySource | null {
  if (!entry) return null;
  if (entry.progressive) return { url: entry.progressive, ...entry.progressiveDimensions };
  return entry.manifest ? (mp4Tracks(entry.manifest) ?? { unsupported: true }) : null;
}

function resolve(
  video: HTMLVideoElement,
  onlyVisibleVideo: boolean,
  allowReelPermalink = false,
  diagnostics?: HighlightDiagnostics,
): StorySource | null {
  scanScripts();
  return videoSource(activeEntry(video, onlyVisibleVideo, allowReelPermalink, diagnostics));
}

export interface QuickShareRegistry {
  metadata: ShareMetadata;
  storyLists: (owner: string) => string[][] | null | undefined;
  highlightLists: (collection: string) => string[][] | null | undefined;
  genericHighlightLists: (collection: string) => string[][] | undefined;
}

declare global {
  interface Window {
    __instaRushQuickShareEnabled?: boolean;
    __instaRushShareRegistry?: () => QuickShareRegistry;
    __instaRushStoryVideo?: (
      video: HTMLVideoElement,
      onlyVisibleVideo: boolean,
      allowReelPermalink?: boolean,
      diagnostics?: HighlightDiagnostics,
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
  if (window.__instaRushQuickShareEnabled === true) {
    const metadata = new ShareMetadata(id => videoSource(entries.get(id)));
    shareMetadata = metadata;
    Object.defineProperty(window, "__instaRushShareRegistry", {
      value: (): QuickShareRegistry => {
        scanScripts();
        return {
          metadata,
          storyLists: owner => storyLists.get(owner),
          highlightLists: collection => highlightLists.get(collection),
          genericHighlightLists: collection => highlightGeneric.get(collection),
        };
      },
    });
  }

  const originalFetch = window.fetch;
  if (typeof originalFetch === "function") {
    window.fetch = function (...args: Parameters<typeof fetch>) {
      const capturedId: string | null = currentHighlightId() ?? null;
      const request = originalFetch.apply(this, args);
      void request.then((response) => scanResponse(response, capturedId)).catch(() => undefined);
      return request;
    };
  }

  const originalSend = XMLHttpRequest.prototype.send;
  const observedRequests = new WeakSet<object>();
  const collectionByRequest = new WeakMap<object, string | null>();
  XMLHttpRequest.prototype.send = function (...args: Parameters<XMLHttpRequest["send"]>) {
    // Recapture on every send: the same XHR instance may be reused later.
    collectionByRequest.set(this, currentHighlightId() ?? null);
    if (!observedRequests.has(this)) {
      observedRequests.add(this);
      this.addEventListener("load", () => {
        if (this.status < 200 || this.status >= 300 || !metadataResponse(this.responseURL)) return;
        const captured = collectionByRequest.get(this);
        if (!this.responseType || this.responseType === "text") scanText(this.responseText, true, captured);
        else if (this.responseType === "json") scan(this.response as unknown, true, captured);
      });
    }
    return originalSend.apply(this, args);
  };

  Object.defineProperty(window, REGISTRY_KEY, { value: resolve });
}
